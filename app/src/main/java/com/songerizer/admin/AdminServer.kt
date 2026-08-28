package com.songerizer.admin

import android.database.Cursor
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.songerizer.data.local.LocalDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * A tiny, dependency-free HTTP server for the Admin screen, bound to 127.0.0.1:8080 only.
 * It is reachable from a computer solely via `adb forward tcp:8080 tcp:8080` over USB --
 * nothing on the network can see it. It serves a single-page console (assets/admin.html)
 * plus these endpoints:
 *
 *   GET  /                  the console page
 *   GET  /api/backup-info   JSON: file counts + sizes that a backup would include
 *   GET  /backup            streams songerizer-backup-<ts>.zip (songs.db + audio/ + recordings/)
 *   POST /restore           body = a backup zip; snapshots current state, swaps files in,
 *                           then kills the process so the next launch reads fresh data
 *   GET  /api/tables        JSON: table names, row counts, and CREATE SQL
 *   GET  /api/table?name&limit&offset   JSON: a page of rows from one table
 *   POST /api/query         body = SQL; {columns,rows} for reads, {ok,message} for writes
 *
 * Connections are handled one request each (Connection: close) -- simple and plenty fast
 * over an adb-forwarded loopback socket.
 */
class AdminServer(
    private val context: android.content.Context,
    private val localDatabase: LocalDatabase
) {

    @Volatile
    var isAlive: Boolean = false
        private set

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var workers = Executors.newFixedThreadPool(4)
    private val backup = BackupManager(context, localDatabase)

    fun start() {
        if (isAlive) return
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT))
        } catch (e: IOException) {
            try {
                socket.close()
            } catch (_: IOException) {
            }
            throw e
        }
        serverSocket = socket
        if (workers.isShutdown) workers = Executors.newFixedThreadPool(4)
        isAlive = true
        thread(name = "AdminServer-accept", isDaemon = true) { acceptLoop(socket) }
        Log.i(TAG, "listening on 127.0.0.1:$PORT")
    }

    fun stop() {
        isAlive = false
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
        workers.shutdownNow()
        Log.i(TAG, "stopped")
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (isAlive) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                break // socket closed by stop()
            }
            if (!client.inetAddress.isLoopbackAddress) {
                client.closeQuietly()
                continue
            }
            try {
                workers.execute { handle(client) }
            } catch (_: Exception) {
                client.closeQuietly()
            }
        }
    }

    private fun handle(client: Socket) {
        client.use {
            client.soTimeout = 60_000
            val input = client.getInputStream().buffered()
            val output = BufferedOutputStream(client.getOutputStream())
            val request = try {
                parseRequest(input)
            } catch (e: Exception) {
                writeText(output, 400, "Bad request: ${e.message}")
                return
            }
            try {
                route(request, input, output)
            } catch (e: IllegalArgumentException) {
                writeJson(output, 400, JSONObject().put("error", e.message ?: "bad request"))
            } catch (e: Exception) {
                Log.e(TAG, "handler error for ${request.method} ${request.path}", e)
                writeJson(output, 500, JSONObject().put("error", e.message ?: "server error"))
            }
            output.flush()
        }
    }

    // --- routing -------------------------------------------------------------

    private fun route(req: Request, input: InputStream, output: OutputStream) {
        when {
            req.method == "GET" && req.path == "/" ->
                writeResponse(output, 200, "text/html; charset=utf-8", asset("admin.html"))

            req.method == "GET" && req.path == "/api/backup-info" ->
                writeJson(output, 200, backup.info())

            req.method == "GET" && req.path == "/backup" ->
                serveBackup(output)

            req.method == "POST" && req.path == "/restore" ->
                handleRestore(req, input, output)

            req.method == "GET" && req.path == "/api/tables" ->
                writeJson(output, 200, JSONObject().put("tables", listTables()))

            req.method == "GET" && req.path == "/api/table" ->
                writeJson(output, 200, tableRows(req.query))

            req.method == "POST" && req.path == "/api/query" ->
                handleQuery(req, input, output)

            else ->
                writeText(output, 404, "Not found")
        }
    }

    // --- backup / restore --------------------------------------------------

    private fun serveBackup(output: OutputStream) {
        val zip = backup.buildBackupZip()
        try {
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/zip\r\n")
                append("Content-Length: ${zip.length()}\r\n")
                append("Content-Disposition: attachment; filename=\"${zip.name}\"\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(Charsets.ISO_8859_1))
            zip.inputStream().use { it.copyTo(output, 64 * 1024) }
            output.flush()
        } finally {
            zip.delete()
        }
    }

    private fun handleRestore(req: Request, input: InputStream, output: OutputStream) {
        val upload = java.io.File(context.externalCacheDir ?: context.cacheDir, "restore-upload.zip")
        try {
            drainBodyToFile(req, input, output, upload)
            val message = backup.restoreFromZip(upload)
            writeJson(output, 200, JSONObject().put("ok", true).put("message", message))
            output.flush()
            // Let the response drain, then exit so the next launch opens the restored db.
            Handler(Looper.getMainLooper()).postDelayed({
                android.os.Process.killProcess(android.os.Process.myPid())
            }, 900)
        } catch (e: Exception) {
            writeJson(output, 400, JSONObject().put("ok", false).put("message", e.message ?: "restore failed"))
        } finally {
            upload.delete()
        }
    }

    // --- sqlite console --------------------------------------------------

    private fun listTables(): JSONArray {
        val db = localDatabase.database
        val out = JSONArray()
        db.rawQuery(
            "SELECT name, sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)
                val rows = try {
                    db.rawQuery("SELECT COUNT(*) FROM \"$name\"", null).use { cc ->
                        if (cc.moveToFirst()) cc.getLong(0) else -1L
                    }
                } catch (_: Exception) {
                    -1L
                }
                out.put(
                    JSONObject()
                        .put("name", name)
                        .put("rows", rows)
                        .put("sql", c.getString(1) ?: "")
                )
            }
        }
        return out
    }

    private fun tableRows(query: Map<String, String>): JSONObject {
        val name = query["name"] ?: throw IllegalArgumentException("name is required")
        require(name.matches(Regex("[A-Za-z0-9_]+"))) { "invalid table name" }
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 1000) ?: 100
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return runSelect("SELECT * FROM \"$name\" LIMIT $limit OFFSET $offset")
    }

    private fun handleQuery(req: Request, input: InputStream, output: OutputStream) {
        val sql = readBody(req, input, output).toString(Charsets.UTF_8).trim()
        if (sql.isEmpty()) {
            writeJson(output, 400, JSONObject().put("error", "empty query"))
            return
        }
        try {
            val head = sql.trimStart('(', ' ', '\n', '\r', '\t').substringBefore(' ').lowercase()
            if (head in READ_ONLY_STATEMENTS) {
                writeJson(output, 200, runSelect(sql))
            } else {
                localDatabase.database.execSQL(sql)
                writeJson(output, 200, JSONObject().put("ok", true).put("message", "Statement executed."))
            }
        } catch (e: Exception) {
            writeJson(output, 400, JSONObject().put("error", e.message ?: "query failed"))
        }
    }

    private fun runSelect(sql: String, maxRows: Int = 5000): JSONObject {
        val columns = JSONArray()
        val rows = JSONArray()
        var truncated = false
        localDatabase.database.rawQuery(sql, null).use { c ->
            for (i in 0 until c.columnCount) columns.put(c.getColumnName(i))
            while (c.moveToNext()) {
                if (rows.length() >= maxRows) {
                    truncated = true
                    break
                }
                val row = JSONArray()
                for (i in 0 until c.columnCount) {
                    row.put(
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            Cursor.FIELD_TYPE_BLOB -> "<blob ${c.getBlob(i).size} bytes>"
                            else -> c.getString(i)
                        }
                    )
                }
                rows.put(row)
            }
        }
        return JSONObject()
            .put("columns", columns)
            .put("rows", rows)
            .put("truncated", truncated)
    }

    // --- HTTP plumbing --------------------------------------------------

    private data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>
    )

    private fun parseRequest(input: InputStream): Request {
        val requestLine = readCrlfLine(input) ?: throw IOException("empty request")
        val parts = requestLine.split(' ')
        if (parts.size < 2) throw IOException("malformed request line: $requestLine")
        val method = parts[0].uppercase()
        val rawPath = parts[1]
        val q = rawPath.indexOf('?')
        val path = if (q >= 0) rawPath.substring(0, q) else rawPath
        val query = if (q >= 0) parseQuery(rawPath.substring(q + 1)) else emptyMap()

        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readCrlfLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }
        return Request(method, path, query, headers)
    }

    private fun readCrlfLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawAny) buf.toString("ISO-8859-1") else null
            sawAny = true
            if (b == '\n'.code) {
                var s = buf.toString("ISO-8859-1")
                if (s.endsWith("\r")) s = s.dropLast(1)
                return s
            }
            buf.write(b)
        }
    }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').filter { it.isNotEmpty() }.associate { pair ->
            val eq = pair.indexOf('=')
            if (eq < 0) urlDecode(pair) to ""
            else urlDecode(pair.substring(0, eq)) to urlDecode(pair.substring(eq + 1))
        }

    private fun urlDecode(s: String): String =
        try {
            java.net.URLDecoder.decode(s, "UTF-8")
        } catch (_: Exception) {
            s
        }

    private fun sendContinueIfExpected(req: Request, output: OutputStream) {
        if (req.headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
            output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            output.flush()
        }
    }

    private fun readBody(req: Request, input: InputStream, output: OutputStream): ByteArray {
        sendContinueIfExpected(req, output)
        val len = req.headers["content-length"]?.toIntOrNull() ?: return ByteArray(0)
        val data = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = input.read(data, read, len - read)
            if (n < 0) break
            read += n
        }
        return if (read == len) data else data.copyOf(read)
    }

    private fun drainBodyToFile(req: Request, input: InputStream, output: OutputStream, dest: java.io.File) {
        sendContinueIfExpected(req, output)
        val len = req.headers["content-length"]?.toLongOrNull() ?: 0L
        require(len > 0L) { "empty upload (no Content-Length)" }
        dest.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            var remaining = len
            while (remaining > 0) {
                val want = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, want)
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
    }

    private fun writeResponse(out: OutputStream, status: Int, contentType: String, body: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    private fun writeText(out: OutputStream, status: Int, text: String) =
        writeResponse(out, status, "text/plain; charset=utf-8", text.toByteArray())

    private fun writeJson(out: OutputStream, status: Int, json: Any) =
        writeResponse(out, status, "application/json; charset=utf-8", json.toString().toByteArray())

    private fun asset(name: String): ByteArray =
        context.assets.open(name).use { it.readBytes() }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        404 -> "Not Found"
        500 -> "Internal Server Error"
        else -> "OK"
    }

    private fun Socket.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
        }
    }

    companion object {
        const val PORT = 8080
        private const val TAG = "AdminServer"
        private val READ_ONLY_STATEMENTS = setOf("select", "with", "pragma", "explain")
    }
}
