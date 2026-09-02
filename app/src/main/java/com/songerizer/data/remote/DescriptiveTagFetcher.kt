package com.songerizer.data.remote

import org.json.JSONObject

data class DescriptiveTags(
    val album: String?,
    val trackNumber: Int?,
    val year: Int?,
    val genre: String?,
    val albumArtist: String?,
    val composer: String?,
    val discNumber: Int?
)

sealed class DescriptiveTagResult {
    data class Success(val tags: DescriptiveTags) : DescriptiveTagResult()

    /** Claude answered, but not with usable JSON for this song -- skip it, don't retry forever. */
    data class ParseFailed(val rawResponse: String, val error: Throwable) : DescriptiveTagResult()

    /** Network/HTTP/quota/key problem -- systemic, so the caller should stop the batch and retry later. */
    data class RequestFailed(val error: Throwable) : DescriptiveTagResult()
}

/**
 * Looks up album/track/year/genre/album-artist/composer/disc-number for a song via Claude --
 * these are YouTube-sourced mp3s with no real embedded tags to read locally (see
 * TechnicalMetadataExtractor for what *can* be read locally), so this is the only source for
 * them. Used in small rate-limited batches from AdminScreen's "Enrich song metadata" section.
 */
// Haiku, not the app's default Opus 5 -- this is a simple "what album/genre/year is this song"
// lookup, not reasoning-heavy work, and Haiku is ~5x cheaper for that.
private const val DESCRIPTIVE_TAGS_MODEL = "claude-haiku-4-5"

object DescriptiveTagFetcher {

    suspend fun fetch(title: String, artist: String): DescriptiveTagResult {
        val result = ClaudeClient.generateContent(buildPrompt(title, artist), model = DESCRIPTIVE_TAGS_MODEL)
        val raw = result.getOrElse { return DescriptiveTagResult.RequestFailed(it) }
        return try {
            DescriptiveTagResult.Success(parse(raw))
        } catch (e: Exception) {
            DescriptiveTagResult.ParseFailed(raw, e)
        }
    }

    private fun buildPrompt(title: String, artist: String): String = buildString {
        append("Give me metadata for the song \"")
        append(title)
        append("\"")
        if (artist.isNotBlank()) append(" by $artist")
        append(". Reply with ONLY a single JSON object, no commentary and no markdown fences, ")
        append("with exactly these keys: album, trackNumber, year, genre, albumArtist, composer, ")
        append("discNumber. trackNumber, year, and discNumber must be numbers or null. ")
        append("Use null for anything you don't know -- do not guess.")
    }

    // Claude sometimes wraps its reply in a ```json fence even when told not to -- stripped
    // defensively before parsing.
    private fun parse(raw: String): DescriptiveTags {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```")
            .trim()
        val json = JSONObject(cleaned)
        return DescriptiveTags(
            album = json.optStringOrNull("album"),
            trackNumber = json.optIntOrNull("trackNumber"),
            year = json.optIntOrNull("year"),
            genre = json.optStringOrNull("genre"),
            albumArtist = json.optStringOrNull("albumArtist"),
            composer = json.optStringOrNull("composer"),
            discNumber = json.optIntOrNull("discNumber")
        )
    }

    // A single oddly-typed field (e.g. Claude returning "1998" instead of 1998) shouldn't blow
    // up the whole song -- fall through to null rather than throwing out of parse().
    private fun JSONObject.optStringOrNull(key: String): String? {
        if (isNull(key) || !has(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    private fun JSONObject.optIntOrNull(key: String): Int? {
        if (isNull(key) || !has(key)) return null
        optInt(key, Int.MIN_VALUE).let { if (it != Int.MIN_VALUE) return it }
        return optString(key).toIntOrNull()
    }
}
