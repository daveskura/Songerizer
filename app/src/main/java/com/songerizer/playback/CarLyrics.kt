package com.songerizer.playback

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.songerizer.data.local.AppSettings

/**
 * Lyrics on the car's dash: while a Car Audio track plays, the line being sung goes out in the
 * Bluetooth "album" field (the head unit shows title / artist / album), switching line by line
 * from the song's word timings. Whether a given head unit redraws the album text mid-track is up
 * to the car -- some only re-read it on a track change.
 *
 * Some head units (the truck's, for one) read title/artist/album only when the track changes, so
 * each line also gets its own media ID ("<song id>#<line>"): Android's Bluetooth side then reports
 * a track change, and the car re-reads the metadata. The audio itself carries on untouched.
 *
 * CarAudioScreen works out each queued song's lines ([timedLines]) and stashes them, plus the
 * real album name and media ID, in the MediaItem's requestMetadata extras ([toExtras]);
 * [AlbumFieldTicker] in CarAudioService swaps the album text (and media ID) as the track plays,
 * and puts both back when the setting is off or the track changes.
 */
object CarLyrics {
    private const val EXTRA_TIMES = "carLyrics.times"
    private const val EXTRA_LINES = "carLyrics.lines"
    private const val EXTRA_ALBUM = "carLyrics.album"
    private const val EXTRA_MEDIA_ID = "carLyrics.mediaId"

    /** About what fits on one line of the truck's display; longer lines are split at a word. */
    private const val MAX_CHARS = 32

    /** Same bar as Karaoke (KARAOKE_MIN_COVERAGE): below it the timings are too guessy. */
    private const val MIN_COVERAGE = 0.4

    /** Sends each line this early, so it's on the dash (Bluetooth lag and all) as it's sung. */
    private const val LEAD_S = 0.5f

    /** A lyric line and when (seconds into the track) it starts being sung. */
    class Line(val start: Float, val text: String)

    /** A lyric word and, when it was heard in the audio, when it's sung (seconds). */
    private class TimedWord(val text: String, val t: Float?, val te: Float?)

    /**
     * The sung lines from [wordTimingsJson] (SongRepository.getWordTimings), in order: each
     * content line's words joined by spaces -- so no chords or section labels -- split into
     * pieces of at most MAX_CHARS at word breaks. Each piece starts at its first timed word (or,
     * with none, where the piece before it ended). Lines with no timed words are left out. Empty
     * when there are no usable timings.
     */
    fun timedLines(wordTimingsJson: String?): List<Line> {
        if (wordTimingsJson == null) return emptyList()
        val root = runCatching { org.json.JSONObject(wordTimingsJson) }.getOrNull() ?: return emptyList()
        if (root.optDouble("coverage", 0.0) < MIN_COVERAGE) return emptyList()
        val array = root.optJSONArray("words") ?: return emptyList()
        // Content line -> its words, in lyric order.
        val byLine = LinkedHashMap<Int, MutableList<TimedWord>>()
        for (i in 0 until array.length()) {
            val w = array.optJSONObject(i) ?: continue
            val line = w.optInt("line", -1).takeIf { it >= 0 } ?: continue
            val text = w.optString("w").ifEmpty { null } ?: continue
            val t = if (w.isNull("t")) null else w.getDouble("t").toFloat()
            val te = if (t == null) null else maxOf(t, w.optDouble("te", t.toDouble()).toFloat())
            byLine.getOrPut(line) { mutableListOf() } += TimedWord(text, t, te)
        }
        val out = mutableListOf<Line>()
        // Starts never go backwards (same rule as Karaoke's line spans).
        var lastStart = 0f
        for (words in byLine.values) {
            if (words.none { it.t != null }) continue
            var prevEnd: Float? = null
            for (piece in splitToFit(words)) {
                val start = piece.firstNotNullOfOrNull { it.t } ?: prevEnd ?: words.first { it.t != null }.t!!
                lastStart = maxOf(start, lastStart)
                out += Line(lastStart, piece.joinToString(" ") { it.text })
                prevEnd = piece.lastOrNull { it.te != null }?.te ?: prevEnd
            }
        }
        return out
    }

    /** [words] in runs of at most MAX_CHARS (a single longer word gets a run of its own). */
    private fun splitToFit(words: List<TimedWord>): List<List<TimedWord>> {
        val pieces = mutableListOf<MutableList<TimedWord>>()
        var length = 0
        for (w in words) {
            val current = pieces.lastOrNull()
            if (current != null && length + 1 + w.text.length <= MAX_CHARS) {
                current += w
                length += 1 + w.text.length
            } else {
                pieces += mutableListOf(w)
                length = w.text.length
            }
        }
        return pieces
    }

    /** The requestMetadata extras carrying [lines], the real [album] and the item's [mediaId] to CarAudioService. */
    fun toExtras(lines: List<Line>, album: String?, mediaId: String): Bundle = Bundle().apply {
        putFloatArray(EXTRA_TIMES, FloatArray(lines.size) { lines[it].start })
        putStringArray(EXTRA_LINES, Array(lines.size) { lines[it].text })
        putString(EXTRA_ALBUM, album)
        putString(EXTRA_MEDIA_ID, mediaId)
    }

    /** What the album field and media ID should hold: a line and its own ID, or the originals. */
    private class AlbumField(val text: String?, val mediaId: String)

    /**
     * Keeps the playing item's album field on the line being sung (while [AppSettings.carLyricsEnabled]),
     * checking a few times a second while playing. Before the first line it shows the real album;
     * between lines it holds the last one. Each line gets its own media ID so the car sees a track
     * change and re-reads the text. Each change is a replaceMediaItem with the same file,
     * which ExoPlayer applies without interrupting the audio, and which keeps the session's queue
     * and metadata in step -- Android's Bluetooth side waits for those to agree before telling the car.
     */
    class AlbumFieldTicker(private val player: Player) : Player.Listener {
        private val handler = Handler(Looper.getMainLooper())
        private var lastIndex = C.INDEX_UNSET
        private val tick = object : Runnable {
            override fun run() {
                update()
                if (player.isPlaying) handler.postDelayed(this, TICK_MS)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            handler.removeCallbacks(tick)
            if (isPlaying) handler.post(tick) else update()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = update()

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) = update()

        fun release() = handler.removeCallbacks(tick)

        private fun update() {
            val index = player.currentMediaItemIndex
            if (index == C.INDEX_UNSET || index >= player.mediaItemCount) return
            // A track left behind gets its album back, so it doesn't sit there showing a lyric.
            if (lastIndex != index && lastIndex != C.INDEX_UNSET && lastIndex < player.mediaItemCount) {
                setAlbumField(lastIndex) { original(it) }
            }
            lastIndex = index
            val seconds = player.currentPosition / 1000f + LEAD_S
            setAlbumField(index) { extras ->
                if (!AppSettings.carLyricsEnabled) return@setAlbumField original(extras)
                val times = extras.getFloatArray(EXTRA_TIMES) ?: return@setAlbumField original(extras)
                val lines = extras.getStringArray(EXTRA_LINES) ?: return@setAlbumField original(extras)
                val i = times.indexOfLast { it <= seconds }
                if (i < 0 || i >= lines.size) original(extras)
                else AlbumField(lines[i], "${extras.getString(EXTRA_MEDIA_ID)}#$i")
            }
        }

        private fun original(extras: Bundle) =
            AlbumField(extras.getString(EXTRA_ALBUM), extras.getString(EXTRA_MEDIA_ID).orEmpty())

        private inline fun setAlbumField(index: Int, wanted: (Bundle) -> AlbumField) {
            val item = player.getMediaItemAt(index)
            val extras = item.requestMetadata.extras ?: return
            if (!extras.containsKey(EXTRA_MEDIA_ID)) return
            val field = wanted(extras)
            if (item.mediaMetadata.albumTitle?.toString() == field.text && item.mediaId == field.mediaId) return
            player.replaceMediaItem(
                index,
                item.buildUpon()
                    .setMediaId(field.mediaId)
                    .setMediaMetadata(item.mediaMetadata.buildUpon().setAlbumTitle(field.text).build())
                    .build()
            )
        }

        private companion object {
            const val TICK_MS = 250L
        }
    }
}
