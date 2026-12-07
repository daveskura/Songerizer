package com.songerizer.server.routes

import com.songerizer.fetchLyricsAndChordsFromClaude
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * `/api/claude/lyrics` -- the web equivalent of Dylan/Rockyokie's "Ask Claude for lyrics &
 * chords" button. Reuses [fetchLyricsAndChordsFromClaude] (MainActivity.kt) so the prompt and
 * the API key handling stay in exactly one place; the key itself never reaches the browser --
 * this route runs inside the same Android process the native screens already call it from.
 */
class ClaudeRoutes {
    fun lyrics(body: JSONObject): JSONObject = runBlocking {
        val title = body.optString("title").trim()
        require(title.isNotEmpty()) { "title is required" }
        val artist = body.optString("artist", "")
        // Lyrics already in the editor, if any: Claude then only adds/fixes chords on them.
        val existing = body.optString("content", "")
        val content = fetchLyricsAndChordsFromClaude(title, artist, existing).getOrElse {
            return@runBlocking JSONObject().put("ok", false).put("message", it.message ?: "Claude request failed")
        }
        JSONObject().put("ok", true).put("content", content)
    }
}
