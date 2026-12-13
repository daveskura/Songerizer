package com.songerizer.server.routes

import com.songerizer.fetchLyrics
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * `/api/claude/lyrics` -- the web equivalent of the editors' ✨ "Get lyrics" button: the song's
 * plain lyrics from LRCLIB (no chords). Reuses [fetchLyrics] (MainActivity.kt) so both stay in
 * step. (The path keeps its old name so existing callers don't break.)
 */
class ClaudeRoutes {
    fun lyrics(body: JSONObject): JSONObject = runBlocking {
        val title = body.optString("title").trim()
        require(title.isNotEmpty()) { "title is required" }
        val artist = body.optString("artist", "")
        val content = fetchLyrics(title, artist).getOrElse {
            return@runBlocking JSONObject().put("ok", false).put("message", it.message ?: "Lyrics lookup failed")
        }
        JSONObject().put("ok", true).put("content", content).put("message", "Lyrics from LRCLIB.")
    }
}
