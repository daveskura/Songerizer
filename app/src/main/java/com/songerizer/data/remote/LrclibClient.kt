package com.songerizer.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val LRCLIB_SEARCH = "https://lrclib.net/api/search"

/**
 * LRCLIB (lrclib.net): a free, community-run lyrics database. No API key, no paid tiers.
 * Used to fill an empty editor with lyrics before asking Claude to place chords on them.
 */
object LrclibClient {

    /** Plain lyrics for the best match, or null if LRCLIB has none (or can't be reached). */
    suspend fun findPlainLyrics(title: String, artist: String): String? = withContext(Dispatchers.IO) {
        try {
            val query = buildString {
                append("track_name=").append(enc(title.trim()))
                if (artist.isNotBlank()) append("&artist_name=").append(enc(artist.trim()))
            }
            val results = search(query)
                // Artist field is often a YouTube uploader name rather than the real artist;
                // fall back to a free-text search if the strict one finds nothing.
                ?.takeIf { it.length() > 0 }
                ?: search("q=" + enc("$title $artist".trim()))
                ?: return@withContext null

            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                if (r.optBoolean("instrumental")) continue
                val lyrics = r.optString("plainLyrics").takeUnless { r.isNull("plainLyrics") }.orEmpty()
                if (lyrics.isNotBlank()) return@withContext lyrics.trim()
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun search(query: String): JSONArray? {
        val connection = (URL("$LRCLIB_SEARCH?$query").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            // LRCLIB asks clients to identify themselves.
            setRequestProperty("User-Agent", "Songerizer")
            connectTimeout = 15_000
            readTimeout = 20_000
        }
        if (connection.responseCode !in 200..299) return null
        return JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
