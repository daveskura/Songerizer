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
 * CarAudioScreen works out each queued song's lines ([timedLines]) and stashes them, plus the
 * real album name, in the MediaItem's requestMetadata extras ([toExtras]); [AlbumFieldTicker]
 * in CarAudioService swaps the album text as the track plays, and puts the album back when the
 * setting is off or the track changes.
 */
object CarLyrics {
    private const val EXTRA_TIMES = "carLyrics.times"
    private const val EXTRA_LINES = "carLyrics.lines"
    private const val EXTRA_ALBUM = "carLyrics.album"

    /** Same bar as Karaoke (KARAOKE_MIN_COVERAGE): below it the timings are too guessy. */
    private const val MIN_COVERAGE = 0.4

    /** Sends each line this early, so it's on the dash (Bluetooth lag and all) as it's sung. */
    private const val LEAD_S = 0.5f

    /** A lyric line and when (seconds into the track) it starts being sung. */
    class Line(val start: Float, val text: String)

    /**
     * The sung lines from [wordTimingsJson] (SongRepository.getWordTimings), in order: each
     * content line's words joined by spaces -- so no chords or section labels -- starting at its
     * first timed word. Empty when there are no usable timings.
     */
    fun timedLines(wordTimingsJson: String?): List<Line> {
        if (wordTimingsJson == null) return emptyList()
        val root = runCatching { org.json.JSONObject(wordTimingsJson) }.getOrNull() ?: return emptyList()
        if (root.optDouble("coverage", 0.0) < MIN_COVERAGE) return emptyList()
        val array = root.optJSONArray("words") ?: return emptyList()
        // Content line -> (its words, first timed word's start), in lyric order.
        val words = LinkedHashMap<Int, MutableList<String>>()
        val starts = HashMap<Int, Float>()
        for (i in 0 until array.length()) {
            val w = array.optJSONObject(i) ?: continue
            val line = w.optInt("line", -1).takeIf { it >= 0 } ?: continue
            val text = w.optString("w").ifEmpty { null } ?: continue
            words.getOrPut(line) { mutableListOf() } += text
            if (!w.isNull("t") && line !in starts) starts[line] = w.getDouble("t").toFloat()
        }
        // Line starts never go backwards (same rule as Karaoke's line spans).
        var lastStart = 0f
        return words.mapNotNull { (line, lineWords) ->
            val start = starts[line] ?: return@mapNotNull null
            lastStart = maxOf(start, lastStart)
            Line(lastStart, lineWords.joinToString(" "))
        }
    }

    /** The requestMetadata extras carrying [lines] and the real [album] to CarAudioService. */
    fun toExtras(lines: List<Line>, album: String?): Bundle = Bundle().apply {
        putFloatArray(EXTRA_TIMES, FloatArray(lines.size) { lines[it].start })
        putStringArray(EXTRA_LINES, Array(lines.size) { lines[it].text })
        putString(EXTRA_ALBUM, album)
    }

    /**
     * Keeps the playing item's album field on the line being sung (while [AppSettings.carLyricsEnabled]),
     * checking a few times a second while playing. Before the first line it shows the real album;
     * between lines it holds the last one. Each change is a replaceMediaItem with the same file,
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
                setAlbumField(lastIndex) { it.getString(EXTRA_ALBUM) }
            }
            lastIndex = index
            val seconds = player.currentPosition / 1000f + LEAD_S
            setAlbumField(index) { extras ->
                val album = extras.getString(EXTRA_ALBUM)
                if (!AppSettings.carLyricsEnabled) return@setAlbumField album
                val times = extras.getFloatArray(EXTRA_TIMES) ?: return@setAlbumField album
                val lines = extras.getStringArray(EXTRA_LINES) ?: return@setAlbumField album
                val i = times.indexOfLast { it <= seconds }
                if (i < 0 || i >= lines.size) album else lines[i]
            }
        }

        private inline fun setAlbumField(index: Int, wanted: (Bundle) -> String?) {
            val item = player.getMediaItemAt(index)
            val extras = item.requestMetadata.extras ?: return
            if (!extras.containsKey(EXTRA_ALBUM)) return
            val text = wanted(extras)
            if (item.mediaMetadata.albumTitle?.toString() == text) return
            player.replaceMediaItem(
                index,
                item.buildUpon()
                    .setMediaMetadata(item.mediaMetadata.buildUpon().setAlbumTitle(text).build())
                    .build()
            )
        }

        private companion object {
            const val TICK_MS = 250L
        }
    }
}
