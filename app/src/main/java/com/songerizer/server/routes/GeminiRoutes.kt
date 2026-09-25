package com.songerizer.server.routes

import com.songerizer.fetchLyricsAndChordsFromGemini
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * `/api/gemini/lyrics` -- the Gemini-backed alternative to [ClaudeRoutes.lyrics], for when Claude
 * declines a request (e.g. citing copyright) but Gemini will still answer it.
 */
class GeminiRoutes {
    fun lyrics(body: JSONObject): JSONObject = runBlocking {
        val title = body.optString("title").trim()
        require(title.isNotEmpty()) { "title is required" }
        val artist = body.optString("artist", "")
        val content = fetchLyricsAndChordsFromGemini(title, artist).getOrElse {
            return@runBlocking JSONObject().put("ok", false).put("message", it.message ?: "Gemini request failed")
        }
        JSONObject().put("ok", true).put("content", content)
    }
}
