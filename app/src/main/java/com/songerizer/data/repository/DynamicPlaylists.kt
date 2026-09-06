package com.songerizer.data.repository

import android.content.Context
import com.songerizer.data.local.findGuitarAudioFile
import com.songerizer.data.model.Playlist
import com.songerizer.data.model.Song

/**
 * Playlists computed live from the song library / local filesystem instead of being stored in
 * the playlists table -- so they can never go stale. Add another Foo_guitar.mp3, or run
 * AdminScreen's tempo detection pass on a new song, and it's already in the right dynamic
 * playlist next time Kasem or Einstein loads the playlist list; nothing to rebuild by hand.
 *
 * Ids are negative so they can never collide with a real playlist's autoincrement (>=1) id.
 * Callers pass in the already-loaded song library ([allSongs]) rather than a repository, since
 * both Kasem and Einstein already load it once for their own purposes.
 */
object DynamicPlaylists {

    const val GUITAR_BACKING_TRACKS_ID = -1
    const val FAST_TEMPO_ID = -2
    const val SLOW_TEMPO_ID = -3

    // Rough genre-agnostic buckets (roughly Allegro-and-up / Andante-and-below); deliberately
    // leaves a "medium" gap in between rather than a hard split at one threshold.
    private const val FAST_TEMPO_MIN_BPM = 120.0
    private const val SLOW_TEMPO_MAX_BPM = 90.0

    private val idsInDisplayOrder = listOf(GUITAR_BACKING_TRACKS_ID, FAST_TEMPO_ID, SLOW_TEMPO_ID)

    fun isDynamic(playlistId: Int) = playlistId < 0

    private fun nameFor(playlistId: Int): String = when (playlistId) {
        GUITAR_BACKING_TRACKS_ID -> "Guitar Backing Tracks"
        FAST_TEMPO_ID -> "Fast Tempo"
        SLOW_TEMPO_ID -> "Slow Tempo"
        else -> "Dynamic Playlist"
    }

    /** All dynamic playlists with their current song counts, for mixing into a playlist list. */
    fun getAll(context: Context, allSongs: List<Song>): List<Playlist> =
        idsInDisplayOrder.map { id ->
            Playlist(id = id, name = nameFor(id), songCount = songsFor(id, context, allSongs).size, isDynamic = true)
        }

    fun songsFor(playlistId: Int, context: Context, allSongs: List<Song>): List<Song> = when (playlistId) {
        GUITAR_BACKING_TRACKS_ID -> allSongs.filter { findGuitarAudioFile(context, it.title) != null }
        FAST_TEMPO_ID -> allSongs.filter { song -> (song.tempoBpm ?: -1.0) >= FAST_TEMPO_MIN_BPM }
        SLOW_TEMPO_ID -> allSongs.filter { song -> song.tempoBpm != null && song.tempoBpm <= SLOW_TEMPO_MAX_BPM }
        else -> emptyList()
    }
}
