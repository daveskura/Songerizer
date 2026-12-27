package com.songerizer.server

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.songerizer.BuildConfig
import com.songerizer.admin.BackupManager
import com.songerizer.data.local.AppSettings
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.data.repository.PlaylistRepository
import com.songerizer.data.repository.SavedFrequencyRepository
import com.songerizer.data.repository.SongRepository
import com.songerizer.ml.MiniLmEmbedder
import com.songerizer.server.routes.AdminRoutes
import com.songerizer.server.routes.ClaudeRoutes
import com.songerizer.server.routes.FrequencyRoutes
import com.songerizer.server.routes.PlaylistRoutes
import com.songerizer.server.routes.RecordingRoutes
import com.songerizer.server.routes.SearchRoutes
import com.songerizer.server.routes.SettingsRoutes
import com.songerizer.server.routes.SongRoutes
import com.songerizer.server.routes.YouTubeRoutes
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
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
 * The full Songerizer web app: everything the native Compose UI can do, reachable from a
 * browser -- on the same WiFi, or over Tailscale from anywhere. This absorbs the old
 * adb-forwarded AdminServer's routes (backup/restore/SQL console, see [AdminRoutes]) alongside
 * new song/playlist/search/frequency routes, so there's one server, not two.
 *
 * Binds every interface ([bindAddress] defaults to 0.0.0.0), not just loopback, so every route
 * is reachable from other devices on the network. There's no TLS or auth in this hand-rolled
 * server, so this is meant for a trusted network (home WiFi) or an already-encrypted overlay
 * (Tailscale), not the open internet.
 */
class SongerizerServer(
    private val context: Context,
    localDatabase: LocalDatabase,
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    einsteinRepository: EinsteinRepository,
    savedFrequencyRepository: SavedFrequencyRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    private val bindAddress: String = "0.0.0.0"
) {
    @Volatile
    var isAlive: Boolean = false
        private set

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var workers = Executors.newFixedThreadPool(6)

    private val backupManager = BackupManager(context, localDatabase)
    private val songRoutes = SongRoutes(context, songRepository, einsteinRepository, miniLmEmbedder)
    private val playlistRoutes = PlaylistRoutes(context, playlistRepository, songRepository)
    private val searchRoutes = SearchRoutes(songRepository, einsteinRepository, miniLmEmbedder)
    private val frequencyRoutes = FrequencyRoutes(savedFrequencyRepository)
    private val adminRoutes = AdminRoutes(context, localDatabase, songRepository)
    private val youTubeRoutes = YouTubeRoutes(context, songRepository, einsteinRepository, miniLmEmbedder)
    private val claudeRoutes = ClaudeRoutes()
    private val recordingRoutes = RecordingRoutes(context, songRepository)
    private val settingsRoutes = SettingsRoutes(context)
    private val iconOverrideDir = File(context.getExternalFilesDir(null), "custom_icons")

    fun start() {
        if (isAlive) return
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName(bindAddress), PORT))
        } catch (e: IOException) {
            try {
                socket.close()
            } catch (_: IOException) {
            }
            throw e
        }
        serverSocket = socket
        if (workers.isShutdown) workers = Executors.newFixedThreadPool(6)
        isAlive = true
        thread(name = "SongerizerServer-accept", isDaemon = true) { acceptLoop(socket) }
        Log.i(TAG, "listening on $bindAddress:$PORT")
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
                try {
                    writeText(output, 400, "Bad request: ${e.message}")
                    output.flush()
                } catch (_: Exception) {
                    // client already gone
                }
                return
            }
            // The client can vanish mid-response (aborted/retried download, closed tab), so any
            // write here -- including the error responses -- may throw. That must never escape
            // the worker thread: an uncaught exception kills the whole app process.
            try {
                try {
                    route(request, input, output)
                } catch (e: IllegalArgumentException) {
                    writeJson(output, 400, JSONObject().put("error", e.message ?: "bad request"))
                } catch (e: IOException) {
                    Log.w(TAG, "client connection lost for ${request.method} ${request.path}: ${e.message}")
                    return
                } catch (e: Exception) {
                    Log.e(TAG, "handler error for ${request.method} ${request.path}", e)
                    writeJson(output, 500, JSONObject().put("error", e.message ?: "server error"))
                }
                output.flush()
            } catch (e: Throwable) {
                Log.w(TAG, "failed to finish response for ${request.method} ${request.path}: ${e.message}")
            }
        }
    }

    // --- routing -----------------------------------------------------------

    private fun route(req: Request, input: InputStream, output: OutputStream) {
        val method = req.method
        val path = req.path

        // There's no login, so any web page open in a browser on this network could otherwise
        // post to the phone. Browsers name the page's site in Origin; scripts don't send it.
        val origin = req.headers["origin"]
        if (method != "GET" && origin != null && origin.substringAfter("://") != req.headers["host"]) {
            return writeText(output, 403, "Refused: this request came from another website")
        }

        if (method == "GET" && path == "/") return serveAsset(output, "web/index.html")
        if (method == "GET" && path == "/playlists.html") return serveAsset(output, "web/playlists.html")
        if (method == "GET" && path == "/fhz.html") return serveAsset(output, "web/fhz.html")
        if (method == "GET" && path == "/admin.html") return serveAsset(output, "web/admin.html")
        if (method == "GET" && path == "/about.html") return serveAsset(output, "web/about.html")
        if (method == "GET" && path == "/kasem.html") return serveAsset(output, "web/kasem.html")
        if (method == "GET" && path == "/gig.html") return serveAsset(output, "web/gig.html")
        if (method == "GET" && path == "/karaoke.html") return serveAsset(output, "web/karaoke.html")
        if (method == "GET" && path == "/rockyokie.html") return serveAsset(output, "web/rockyokie.html")
        if (method == "GET" && path == "/recording-studio.html") return serveAsset(output, "web/recording-studio.html")
        if (method == "GET" && path == "/shared.html") return serveAsset(output, "web/shared.html")
        if (method == "GET" && path == "/app.js") return serveAsset(output, "web/app.js", "application/javascript; charset=utf-8")
        if (method == "GET" && path == "/style.css") return serveAsset(output, "web/style.css", "text/css; charset=utf-8")
        HERO_IMAGE_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") return serveAsset(output, "web/images/${m.groupValues[1]}.jpg", "image/jpeg")
        }
        NAV_ICON_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") {
                val override = File(iconOverrideDir, "${m.groupValues[1]}.png")
                return if (override.isFile) serveFile(output, override, "image/png")
                else serveAsset(output, "web/images/icons/${m.groupValues[1]}.png", "image/png")
            }
        }

        // Songs
        SONG_AUDIO_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") {
                val id = m.groupValues[1].toInt()
                val file = songRoutes.resolveAudioFile(id, req.query["guitar"] == "1")
                if (file == null || !file.isFile) {
                    writeText(output, 404, "audio not found")
                } else {
                    serveFileWithRange(output, file, contentTypeFor(file.name), req.headers["range"])
                }
                return
            }
        }
        SONG_LAST_VIEWED_REGEX.matchEntire(path)?.let { m ->
            if (method == "POST") {
                readBody(req, input, output)
                return writeJson(output, 200, songRoutes.markLastViewed(m.groupValues[1].toInt()))
            }
        }
        SONG_ID_REGEX.matchEntire(path)?.let { m ->
            val id = m.groupValues[1].toInt()
            if (method == "GET") return writeJson(output, 200, songRoutes.get(id))
            if (method == "DELETE") return writeJson(output, 200, songRoutes.delete(id))
        }
        if (method == "GET" && path == "/api/songs") return writeJson(output, 200, songRoutes.list(req.query))
        if (method == "POST" && path == "/api/songs") return writeJson(output, 200, songRoutes.upsert(bodyJson(req, input, output)))
        REEMBED_ROUTE_REGEX.matchEntire(path)?.let { m ->
            when (m.groupValues[1]) {
                "start" -> if (method == "POST") return writeJson(output, 200, songRoutes.reembedAllStart())
                "status" -> if (method == "GET") return writeJson(output, 200, songRoutes.reembedAllStatus())
                "cancel" -> if (method == "POST") return writeJson(output, 200, songRoutes.reembedAllCancel())
            }
        }
        SONG_FETCH_AUDIO_REGEX.matchEntire(path)?.let { m ->
            if (method == "POST") return writeJson(output, 200, youTubeRoutes.fetchAudioForSong(m.groupValues[1].toInt()))
        }
        // Find a better mp3 (rockyokie.html?replace=<id>, from the web editor).
        SONG_AUDIO_INFO_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") return writeJson(output, 200, youTubeRoutes.audioInfo(m.groupValues[1].toInt()))
        }
        SONG_REPLACE_AUDIO_REGEX.matchEntire(path)?.let { m ->
            if (method == "POST") {
                return writeJson(output, 200, youTubeRoutes.replaceAudio(m.groupValues[1].toInt(), bodyJson(req, input, output)))
            }
        }
        SONG_WORD_TIMINGS_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") return writeJson(output, 200, songRoutes.wordTimings(m.groupValues[1].toInt()))
        }
        SONG_TRANSPOSE_REGEX.matchEntire(path)?.let { m ->
            if (method == "POST") {
                return writeJson(output, 200, songRoutes.saveTransposed(m.groupValues[1].toInt(), bodyJson(req, input, output)))
            }
        }
        SONG_LYRIC_SYNC_REGEX.matchEntire(path)?.let { m ->
            val id = m.groupValues[1].toInt()
            if (method == "GET") return writeJson(output, 200, songRoutes.lyricSync(id))
            if (method == "POST") return writeJson(output, 200, songRoutes.requestLyricResync(id))
        }

        // Recording Studio: take slots + guitar backing track
        RECORDING_SLOT_REGEX.matchEntire(path)?.let { m ->
            val id = m.groupValues[1].toInt()
            val slot = m.groupValues[2].toInt()
            if (method == "GET") {
                val file = recordingRoutes.slotFile(id, slot)
                return if (file == null) writeText(output, 404, "no recording in that slot")
                else serveFileWithRange(output, file, contentTypeFor(file.name), req.headers["range"])
            }
            if (method == "POST") {
                val upload = File(context.cacheDir, "recording-upload-$id-$slot.tmp")
                return try {
                    drainBodyToFile(req, input, output, upload)
                    writeJson(output, 200, recordingRoutes.saveSlot(id, slot, upload))
                } catch (e: Exception) {
                    upload.delete()
                    writeJson(output, 400, JSONObject().put("ok", false).put("message", e.message ?: "upload failed"))
                }
            }
        }
        RECORDINGS_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") return writeJson(output, 200, recordingRoutes.slotsStatus(m.groupValues[1].toInt()))
        }
        GUITAR_TRACK_UPLOAD_REGEX.matchEntire(path)?.let { m ->
            val id = m.groupValues[1].toInt()
            if (method == "POST") {
                val upload = File(context.cacheDir, "guitar-track-upload-$id.tmp")
                return try {
                    drainBodyToFile(req, input, output, upload)
                    writeJson(output, 200, recordingRoutes.saveGuitarTrack(id, upload))
                } catch (e: Exception) {
                    upload.delete()
                    writeJson(output, 400, JSONObject().put("ok", false).put("message", e.message ?: "upload failed"))
                }
            }
        }

        // Playlists
        PLAYLIST_SONGS_REGEX.matchEntire(path)?.let { m ->
            if (method == "GET") return writeJson(output, 200, playlistRoutes.songsFor(m.groupValues[1].toInt()))
        }
        PLAYLIST_ID_REGEX.matchEntire(path)?.let { m ->
            val id = m.groupValues[1].toInt()
            if (method == "PUT") return writeJson(output, 200, playlistRoutes.update(id, bodyJson(req, input, output)))
            if (method == "DELETE") return writeJson(output, 200, playlistRoutes.delete(id))
        }
        if (method == "GET" && path == "/api/playlists") return writeJson(output, 200, playlistRoutes.list())
        if (method == "POST" && path == "/api/playlists") return writeJson(output, 200, playlistRoutes.create(bodyJson(req, input, output)))

        // Search (Einstein Explore)
        if (method == "GET" && path == "/api/search") return writeJson(output, 200, searchRoutes.search(req.query))
        if (method == "GET" && path == "/api/facets") return writeJson(output, 200, searchRoutes.facets())
        if (method == "POST" && path == "/api/search/more") return writeJson(output, 200, searchRoutes.more(bodyJson(req, input, output)))
        if (method == "POST" && path == "/api/search/rank-by-fit") return writeJson(output, 200, searchRoutes.rankByFit(bodyJson(req, input, output)))

        // YouTube (Rockyokie search-and-save, Kasem's fallback download above)
        if (method == "GET" && path == "/api/youtube/search") return writeJson(output, 200, youTubeRoutes.search(req.query))
        if (method == "POST" && path == "/api/youtube/save") return writeJson(output, 200, youTubeRoutes.save(bodyJson(req, input, output)))

        // Lyrics lookup (the editors' ✨ "Get lyrics" button, via LRCLIB)
        if (method == "POST" && path == "/api/claude/lyrics") return writeJson(output, 200, claudeRoutes.lyrics(bodyJson(req, input, output)))


        // Shared song (native "Share to web" button -> shared.html)
        if (method == "GET" && path == "/api/shared-song") return writeJson(output, 200, sharedSongJson())
        if (method == "POST" && path == "/api/shared-song") {
            val id = bodyJson(req, input, output).optInt("songId", -1)
            if (id < 0) throw IllegalArgumentException("songId is required")
            AppSettings.sharedSongId = id
            return writeJson(output, 200, JSONObject().put("ok", true))
        }
        if (method == "DELETE" && path == "/api/shared-song") {
            AppSettings.sharedSongId = null
            return writeJson(output, 200, JSONObject().put("ok", true))
        }
        // The web Gig / Karaoke pages' playback position, for shared.html to follow (SharedPlayback).
        if (method == "POST" && path == "/api/shared-song/playback") {
            SharedPlayback.update(bodyJson(req, input, output))
            return writeJson(output, 200, JSONObject().put("ok", true))
        }

        // Settings (display name, API key overrides, custom icon upload/reset)
        if (method == "GET" && path == "/api/settings") return writeJson(output, 200, settingsRoutes.get())
        if (method == "POST" && path == "/api/settings") return writeJson(output, 200, settingsRoutes.update(bodyJson(req, input, output)))
        if (path == "/api/settings/icon") {
            val name = req.query["name"] ?: throw IllegalArgumentException("name is required")
            if (method == "POST") {
                val upload = File(context.cacheDir, "icon-upload-$name.tmp")
                return try {
                    drainBodyToFile(req, input, output, upload)
                    writeJson(output, 200, settingsRoutes.saveIcon(name, upload))
                } finally {
                    upload.delete()
                }
            }
            if (method == "DELETE") return writeJson(output, 200, settingsRoutes.resetIcon(name))
        }

        // Distribution APK (see the `distribution` build type) -- pushed onto the device by
        // push_distribution.ps1, offered as a download from about.html for sharing the app.
        if (method == "GET" && path == "/api/distribution") return writeJson(output, 200, settingsRoutes.distributionInfo())
        if (method == "GET" && path == "/distribution/download") {
            val file = settingsRoutes.distributionApkFile()
            return if (!file.isFile) writeText(output, 404, "no distribution APK uploaded yet")
            else serveDownload(output, file, "application/vnd.android.package-archive", "TheSongsILove.apk")
        }

        // About
        if (method == "GET" && path == "/api/about") {
            return writeJson(
                output, 200,
                JSONObject().put("versionName", BuildConfig.VERSION_NAME).put("buildDate", BuildConfig.BUILD_DATE)
            )
        }

        // Saved frequencies (FHz)
        FREQUENCY_ID_REGEX.matchEntire(path)?.let { m ->
            if (method == "DELETE") return writeJson(output, 200, frequencyRoutes.delete(m.groupValues[1].toInt()))
        }
        if (method == "GET" && path == "/api/frequencies") return writeJson(output, 200, frequencyRoutes.list())
        if (method == "POST" && path == "/api/frequencies") return writeJson(output, 200, frequencyRoutes.create(bodyJson(req, input, output)))

        // Admin: backup/restore/SQL console (absorbed from the old AdminServer, unchanged) +
        // metadata-enrichment triggers.
        if (method == "GET" && path == "/api/backup-info") return writeJson(output, 200, backupManager.info())
        if (method == "GET" && path == "/backup") return serveBackup(output)
        if (method == "GET" && path == "/api/backup-manifest") return writeJson(output, 200, backupManager.backupManifest())
        if (method == "GET" && path == "/backup/file") return serveBackupFile(req.query["path"], output)
        if (method == "POST" && path == "/restore") return handleRestore(req, input, output)
        if (method == "POST" && path == "/restore/begin") {
            backupManager.beginFolderRestore()
            return writeJson(output, 200, JSONObject().put("ok", true))
        }
        if (method == "POST" && path == "/restore/file") return handleRestoreFile(req, input, output)
        if (method == "POST" && path == "/restore/commit") return handleRestoreCommit(req, input, output)
        if (method == "GET" && path == "/api/tables") return writeJson(output, 200, adminRoutes.tables())
        if (method == "GET" && path == "/api/table") return writeJson(output, 200, adminRoutes.tableRows(req.query))
        if (method == "POST" && path == "/api/query") {
            return writeJson(output, 200, adminRoutes.query(readBody(req, input, output).toString(Charsets.UTF_8)))
        }
        ENRICH_ROUTE_REGEX.matchEntire(path)?.let { m ->
            val type = m.groupValues[1]
            when (m.groupValues[2]) {
                "start" -> if (method == "POST") return writeJson(output, 200, adminRoutes.enrichStart(type, req.query))
                "status" -> if (method == "GET") return writeJson(output, 200, adminRoutes.enrichStatus(type))
                "cancel" -> if (method == "POST") return writeJson(output, 200, adminRoutes.enrichCancel(type))
            }
        }

        writeText(output, 404, "Not found")
    }

    /** Looks up the currently shared song (if any), clearing the state if it was since deleted. */
    private fun sharedSongJson(): JSONObject {
        val id = AppSettings.sharedSongId ?: return JSONObject().put("song", JSONObject.NULL)
        val song = try {
            songRoutes.get(id)
        } catch (_: IllegalArgumentException) {
            AppSettings.sharedSongId = null
            return JSONObject().put("song", JSONObject.NULL)
        }
        return JSONObject()
            .put("song", song)
            .put("sharedAt", AppSettings.sharedSongAt)
            .put("displayName", AppSettings.displayName)
            .put("playback", SharedPlayback.json() ?: JSONObject.NULL)
            .put("view", SharedPlayback.viewJson() ?: JSONObject.NULL)
    }

    private fun bodyJson(req: Request, input: InputStream, output: OutputStream): JSONObject {
        val bytes = readBody(req, input, output)
        if (bytes.isEmpty()) return JSONObject()
        return JSONObject(String(bytes, Charsets.UTF_8))
    }

    // --- backup / restore (ported from AdminServer) -------------------------

    private fun serveBackup(output: OutputStream) {
        val zip = backupManager.buildBackupZip()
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

    private fun serveBackupFile(path: String?, output: OutputStream) {
        val file = path?.let { backupManager.backupFile(it) }
        if (file == null || !file.isFile) {
            writeText(output, 404, "no such backup file: $path")
            return
        }
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Content-Length: ${file.length()}\r\n")
            append("Content-Disposition: attachment; filename=\"${file.name}\"\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        file.inputStream().use { it.copyTo(output, 64 * 1024) }
        output.flush()
    }

    private fun serveDownload(output: OutputStream, file: File, contentType: String, filename: String) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ${file.length()}\r\n")
            append("Content-Disposition: attachment; filename=\"$filename\"\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        file.inputStream().use { it.copyTo(output, 64 * 1024) }
        output.flush()
    }

    private fun handleRestore(req: Request, input: InputStream, output: OutputStream) {
        val upload = File(context.externalCacheDir ?: context.cacheDir, "restore-upload.zip")
        try {
            drainBodyToFile(req, input, output, upload)
            val message = backupManager.restoreFromZip(upload)
            writeJson(output, 200, JSONObject().put("ok", true).put("message", message))
            output.flush()
            killProcessAfterRestore()
        } catch (e: Exception) {
            writeJson(output, 400, JSONObject().put("ok", false).put("message", e.message ?: "restore failed"))
        } finally {
            upload.delete()
        }
    }

    private fun handleRestoreFile(req: Request, input: InputStream, output: OutputStream) {
        val path = req.query["path"] ?: throw IllegalArgumentException("path is required")
        val target = backupManager.restoreStagingTarget(path)
        drainBodyToFile(req, input, output, target)
        writeJson(output, 200, JSONObject().put("ok", true).put("path", path).put("bytes", target.length()))
    }

    private fun handleRestoreCommit(req: Request, input: InputStream, output: OutputStream) {
        readBody(req, input, output)
        try {
            val message = backupManager.commitFolderRestore()
            writeJson(output, 200, JSONObject().put("ok", true).put("message", message))
            output.flush()
            killProcessAfterRestore()
        } catch (e: Exception) {
            writeJson(output, 400, JSONObject().put("ok", false).put("message", e.message ?: "restore failed"))
        }
    }

    // Let the response drain, then exit so the next launch opens the restored db -- same as the
    // old AdminServer. The foreground service dies with the process; the notification is torn
    // down with it, nothing extra to clean up here.
    private fun killProcessAfterRestore() {
        Handler(Looper.getMainLooper()).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 900)
    }

    // --- file streaming with HTTP Range support -----------------------------

    private fun contentTypeFor(name: String): String = when {
        name.endsWith(".mp3", ignoreCase = true) -> "audio/mpeg"
        name.endsWith(".m4a", ignoreCase = true) -> "audio/mp4"
        else -> "application/octet-stream"
    }

    /**
     * Serves [file] whole, or one byte range of it, for `<audio>` seeking. Downloaded tracks
     * aren't always real MP3s -- Rockyokie/Kasem save YouTube's native AAC/Opus stream under a
     * .mp3 extension with no re-encoding (Android has no on-device MP3 encoder) -- so a strict
     * browser could in principle balk at the declared audio/mpeg type for one of those; matches
     * the same tradeoff MediaPlayer already makes natively (see AudioFiles.kt / README.md).
     */
    private fun serveFileWithRange(output: OutputStream, file: File, contentType: String, rangeHeader: String?) {
        val length = file.length()
        val range = rangeHeader?.let { parseRange(it, length) }
        if (rangeHeader != null && range == null) {
            val header = buildString {
                append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                append("Content-Range: bytes */$length\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(Charsets.ISO_8859_1))
            return
        }
        val start = range?.first ?: 0L
        val end = range?.second ?: (length - 1)
        val contentLength = end - start + 1
        val header = buildString {
            if (range != null) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$length\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(contentLength).append("\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        file.inputStream().use { input ->
            input.skip(start)
            var remaining = contentLength
            val buf = ByteArray(64 * 1024)
            while (remaining > 0) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, toRead)
                if (n < 0) break
                output.write(buf, 0, n)
                remaining -= n
            }
        }
    }

    /** Parses a single-range `Range: bytes=start-end` header (including open `start-`/`-suffix` forms). */
    private fun parseRange(header: String, length: Long): Pair<Long, Long>? {
        val m = Regex("bytes=(\\d*)-(\\d*)").find(header) ?: return null
        val startStr = m.groupValues[1]
        val endStr = m.groupValues[2]
        if (startStr.isEmpty() && endStr.isEmpty()) return null
        val start: Long
        val end: Long
        if (startStr.isEmpty()) {
            val suffixLength = endStr.toLongOrNull() ?: return null
            start = (length - suffixLength).coerceAtLeast(0)
            end = length - 1
        } else {
            start = startStr.toLongOrNull() ?: return null
            end = if (endStr.isEmpty()) length - 1 else (endStr.toLongOrNull() ?: return null)
        }
        if (length <= 0 || start > end || start >= length) return null
        return start to end.coerceAtMost(length - 1)
    }

    private fun serveAsset(output: OutputStream, path: String, contentType: String = "text/html; charset=utf-8") {
        writeResponse(output, 200, contentType, asset(path))
    }

    private fun serveFile(output: OutputStream, file: File, contentType: String) {
        writeResponse(output, 200, contentType, file.readBytes())
    }

    private fun asset(name: String): ByteArray = context.assets.open(name).use { it.readBytes() }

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

    private fun drainBodyToFile(req: Request, input: InputStream, output: OutputStream, dest: File) {
        sendContinueIfExpected(req, output)
        val len = req.headers["content-length"]?.toLongOrNull() ?: 0L
        require(len > 0L) { "empty upload (no Content-Length)" }
        dest.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            var remaining = len
            while (remaining > 0) {
                val want = minOf(buf.size.toLong(), remaining).toInt()
                val n = input.read(buf, 0, want)
                if (n < 0) {
                    dest.delete() // or a later restore could pick up the partial file
                    throw IOException("upload cut off with $remaining of $len bytes missing")
                }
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

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        206 -> "Partial Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        416 -> "Range Not Satisfiable"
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
        private const val TAG = "SongerizerServer"

        private val SONG_ID_REGEX = Regex("^/api/songs/(\\d+)$")
        private val SONG_AUDIO_REGEX = Regex("^/api/songs/(\\d+)/audio$")
        private val SONG_LAST_VIEWED_REGEX = Regex("^/api/songs/(\\d+)/last-viewed$")
        private val PLAYLIST_ID_REGEX = Regex("^/api/playlists/(-?\\d+)$")
        private val PLAYLIST_SONGS_REGEX = Regex("^/api/playlists/(-?\\d+)/songs$")
        private val FREQUENCY_ID_REGEX = Regex("^/api/frequencies/(\\d+)$")
        private val HERO_IMAGE_REGEX = Regex("^/images/(songs|playlists|fhz|kasem|gig|karaoke|rockyokie|recording-studio)\\.jpg$")
        private val NAV_ICON_REGEX = Regex("^/images/icons/([a-z-]+)\\.png$")
        private val ENRICH_ROUTE_REGEX = Regex("^/api/admin/enrich/([a-z-]+)/(start|status|cancel)$")
        private val REEMBED_ROUTE_REGEX = Regex("^/api/songs/reembed/(start|status|cancel)$")
        private val SONG_FETCH_AUDIO_REGEX = Regex("^/api/songs/(\\d+)/fetch-audio$")
        private val SONG_AUDIO_INFO_REGEX = Regex("^/api/songs/(\\d+)/audio-info$")
        private val SONG_REPLACE_AUDIO_REGEX = Regex("^/api/songs/(\\d+)/replace-audio$")
        private val SONG_WORD_TIMINGS_REGEX = Regex("^/api/songs/(\\d+)/word-timings$")
        private val SONG_LYRIC_SYNC_REGEX = Regex("^/api/songs/(\\d+)/lyric-sync$")
        private val SONG_TRANSPOSE_REGEX = Regex("^/api/songs/(\\d+)/transpose$")
        private val RECORDINGS_REGEX = Regex("^/api/songs/(\\d+)/recordings$")
        private val RECORDING_SLOT_REGEX = Regex("^/api/songs/(\\d+)/recordings/(\\d+)$")
        private val GUITAR_TRACK_UPLOAD_REGEX = Regex("^/api/songs/(\\d+)/guitar-track$")
    }
}
