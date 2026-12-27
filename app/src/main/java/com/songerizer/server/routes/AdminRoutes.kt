package com.songerizer.server.routes

import android.content.Context
import android.database.Cursor
import com.songerizer.admin.EnrichmentJobs
import com.songerizer.admin.MetadataEnrichment
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.repository.SongRepository
import org.json.JSONArray
import org.json.JSONObject

/**
 * `/api/tables`, `/api/table`, `/api/query` (ported verbatim from the old AdminServer's SQL
 * console) plus the new `/api/admin/enrich/{type}/{start,status,cancel}` routes wrapping
 * [MetadataEnrichment] via [EnrichmentJobs] -- the same technical/tempo/descriptive-tag/
 * word-density passes the native Admin screen's "Enrich song metadata" section runs, now
 * reachable from the browser too. Each pass runs as a background job (see EnrichmentJobs) rather
 * than blocking the HTTP request, since word-density in particular can take many minutes --
 * status is polled, and a run can be cancelled, instead of the browser just staring at a single
 * open request with no progress and no way to stop it.
 */
class AdminRoutes(
    private val context: Context,
    private val localDatabase: LocalDatabase,
    private val songRepository: SongRepository
) {
    fun tables(): JSONObject {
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
                out.put(JSONObject().put("name", name).put("rows", rows).put("sql", c.getString(1) ?: ""))
            }
        }
        return JSONObject().put("tables", out)
    }

    fun tableRows(query: Map<String, String>): JSONObject {
        val name = query["name"] ?: throw IllegalArgumentException("name is required")
        require(name.matches(Regex("[A-Za-z0-9_]+"))) { "invalid table name" }
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 1000) ?: 100
        val offset = query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return runSelect("SELECT * FROM \"$name\" LIMIT $limit OFFSET $offset")
    }

    fun query(sql: String): JSONObject {
        val statement = sql.trim()
        if (statement.isEmpty()) return JSONObject().put("error", "empty query")
        return try {
            val head = statement.trimStart('(', ' ', '\n', '\r', '\t').takeWhile { !it.isWhitespace() }.lowercase()
            if (head in READ_ONLY_STATEMENTS) {
                runSelect(statement)
            } else {
                localDatabase.database.execSQL(statement)
                JSONObject().put("ok", true).put("message", "Statement executed.")
            }
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "query failed")
        }
    }

    /**
     * Starts [type] as a background job (see EnrichmentJobs) if it isn't already running.
     * `limit` in [query] caps how many songs word-density processes this run -- it's slow enough
     * (several SpeechRecognizer round-trips per song) that running the whole remaining library
     * in one go can take hours, so the admin page defaults this to a handful of songs at a time.
     * Ignored by the other, much faster passes.
     */
    fun enrichStart(type: String, query: Map<String, String> = emptyMap()): JSONObject {
        val limit = query["limit"]?.toIntOrNull()?.coerceAtLeast(1)
        when (type) {
            "technical" -> EnrichmentJobs.start(type) { onProgress, shouldStop ->
                MetadataEnrichment.runTechnical(context, songRepository, onProgress, shouldStop)
            }
            "tempo" -> EnrichmentJobs.start(type) { onProgress, shouldStop ->
                MetadataEnrichment.runTempo(context, songRepository, onProgress, shouldStop)
            }
            "descriptive-tags" -> EnrichmentJobs.start(type) { onProgress, shouldStop ->
                MetadataEnrichment.runDescriptiveTags(songRepository, onProgress, shouldStop)
            }
            "word-density" -> EnrichmentJobs.start(type) { onProgress, shouldStop ->
                MetadataEnrichment.runWordDensity(context, songRepository, onProgress, shouldStop, limit)
            }
            else -> return JSONObject().put("error", "unknown enrichment type: $type")
        }
        return JSONObject().put("ok", true)
    }

    fun enrichStatus(type: String): JSONObject {
        val status = EnrichmentJobs.status(type)
        return JSONObject()
            .put("running", status.running)
            .put("done", status.done)
            .put("total", status.total)
            .put("message", status.message)
    }

    fun enrichCancel(type: String): JSONObject {
        EnrichmentJobs.cancel(type)
        return JSONObject().put("ok", true)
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
        return JSONObject().put("columns", columns).put("rows", rows).put("truncated", truncated)
    }

    companion object {
        private val READ_ONLY_STATEMENTS = setOf("select", "with", "pragma", "explain")
    }
}
