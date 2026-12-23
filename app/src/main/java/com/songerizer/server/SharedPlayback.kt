package com.songerizer.server

import com.songerizer.data.local.AppSettings
import org.json.JSONObject

/**
 * What the sharer is doing with the shared song (AppSettings.sharedSongId), so shared.html stays in
 * step with them. Two independent reports, in memory only, each dropped when it stops coming:
 *  - playback: where the song's audio is -- from the phone's Gig, Karaoke or song view, or the web
 *    Gig / Karaoke pages (POST /api/shared-song/playback). Lets viewers move smoothly with the
 *    music and highlight the line being sung.
 *  - view: which lyric line sits on the phone's reading line right now, however it got there
 *    (following the music, the phone's own auto-scroll, or a finger). Viewers mirror it, so their
 *    lyrics move only when the phone's do.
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

    private class View(
        val songId: Int,
        // Content line (0-based, fractional) on the phone's reading line.
        val anchor: Float,
        // True while the phone is following the music by its word timings, when viewers can follow
        // the playback position themselves (smoother than mirroring twice-a-second reports).
        val timed: Boolean,
        val updatedAt: Long
    )

    @Volatile
    private var state: State? = null

    @Volatile
    private var view: View? = null

    /** The phone's song screen: [anchor] is the content line (fractional) on its reading line. */
    fun reportView(songId: Int, anchor: Float, timed: Boolean) {
        view = if (songId == AppSettings.sharedSongId) View(songId, anchor, timed, System.currentTimeMillis()) else null
    }

    fun stopView(songId: Int) {
        if (view?.songId == songId) view = null
    }

    /** The phone's screen position for the shared song as JSON, or null when it isn't showing it. */
    fun viewJson(): JSONObject? {
        val v = view ?: return null
        val age = System.currentTimeMillis() - v.updatedAt
        if (age > STALE_MS || v.songId != AppSettings.sharedSongId) return null
        return JSONObject().put("anchor", v.anchor.toDouble()).put("timed", v.timed).put("ageMs", age)
    }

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
