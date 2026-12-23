package com.songerizer.server

import com.songerizer.data.local.AppSettings
import org.json.JSONObject

/**
 * Where the shared song (AppSettings.sharedSongId) is in its audio right now, so shared.html can
 * scroll and highlight in step with whoever is playing it -- the phone's Gig, Karaoke or song
 * view, or the web Gig / Karaoke pages. In memory only: whoever plays the song reports here about
 * twice a second (the native screens directly, the web pages via POST /api/shared-song/playback),
 * and a report that stops coming counts as the player having gone away.
 */
object SharedPlayback {
    /** A report older than this means the player was closed or the page went away. */
    private const val STALE_MS = 4_000L

    private class State(
        val source: String,
        val songId: Int,
        val positionMs: Long,
        val playing: Boolean,
        // False when the audio isn't the recording the word timings were made from (guitar track),
        // so viewers scroll by progress through the song instead of following the sung line.
        val timed: Boolean,
        val durationMs: Long,
        val updatedAt: Long
    )

    @Volatile
    private var state: State? = null

    /** [source] names the player ("android", or a web tab's id) so one player's stop never clears another's report. */
    fun report(source: String, songId: Int, positionMs: Long, playing: Boolean, timed: Boolean, durationMs: Long) {
        // Playing some other song doesn't count, and mustn't push aside whoever plays the shared one.
        if (songId != AppSettings.sharedSongId) {
            stop(source)
            return
        }
        state = State(source, songId, positionMs, playing, timed, durationMs, System.currentTimeMillis())
    }

    fun stop(source: String) {
        if (state?.source == source) state = null
    }

    /** The playback of the shared song as JSON, or null when nobody is playing it. */
    fun json(): JSONObject? {
        val s = state ?: return null
        val age = System.currentTimeMillis() - s.updatedAt
        if (age > STALE_MS || s.songId != AppSettings.sharedSongId) return null
        return JSONObject()
            .put("positionMs", s.positionMs)
            .put("playing", s.playing)
            .put("timed", s.timed)
            .put("durationMs", s.durationMs)
            // How long ago the position was taken, so viewers needn't share the phone's clock.
            .put("ageMs", age)
    }

    fun update(body: JSONObject) {
        val source = body.optString("source").ifBlank { throw IllegalArgumentException("source is required") }
        val songId = body.optInt("songId", -1)
        if (songId < 0) {
            stop(source)
            return
        }
        report(
            source = source,
            songId = songId,
            positionMs = body.optLong("positionMs", 0L),
            playing = body.optBoolean("playing", false),
            timed = body.optBoolean("timed", true),
            durationMs = body.optLong("durationMs", 0L)
        )
    }
}
