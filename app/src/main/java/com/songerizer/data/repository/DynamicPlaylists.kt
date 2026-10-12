package com.songerizer.data.repository

import android.content.Context
import com.songerizer.data.local.AudioDirSnapshot
import com.songerizer.data.model.Playlist
import com.songerizer.data.model.Song
import java.util.concurrent.TimeUnit

/**
 * Playlists computed live from the song library / local filesystem instead of being stored in
 * the playlists table -- so they can never go stale. Add another Foo_guitar.mp3 and it's
 * already in the right dynamic playlist next time Kasem or Einstein loads the playlist list; nothing to rebuild by hand.
 *
 * Ids are negative so they can never collide with a real playlist's autoincrement (>=1) id.
 * Callers pass in the already-loaded song library ([allSongs]) rather than a repository, since
 * both Kasem and Einstein already load it once for their own purposes.
 */
object DynamicPlaylists {

    const val GUITAR_BACKING_TRACKS_ID = -1
    // -2/-3 were the retired Wordy / Less Wordy playlists; left unused rather than renumbering.
    const val ALL_SONGS_ID = -4
    const val NEW_SONGS_ID = -5
    const val NO_MP3_ID = -6

    // songs.db has no "date added" column, so a song's mp3 mtime (set once, at download/copy
    // time, and never touched again) stands in for it here.
    private val NEW_SONG_MAX_AGE_MILLIS = TimeUnit.DAYS.toMillis(7)

    private val idsInDisplayOrder =
        listOf(ALL_SONGS_ID, NEW_SONGS_ID, NO_MP3_ID, GUITAR_BACKING_TRACKS_ID)

    fun isDynamic(playlistId: Int) = playlistId < 0

    private fun nameFor(playlistId: Int): String = when (playlistId) {
        ALL_SONGS_ID -> "All Songs"
        NEW_SONGS_ID -> "New Songs"
        NO_MP3_ID -> "Songs With No MP3 File"
        GUITAR_BACKING_TRACKS_ID -> "Guitar Backing Tracks"
        else -> "Dynamic Playlist"
    }

    /** All dynamic playlists with their current song counts, for mixing into a playlist list. */
    // The audio/ directory is listed once per call (see AudioDirSnapshot) and shared across all
    // the playlists, rather than probing the filesystem per song per playlist.
    fun getAll(context: Context, allSongs: List<Song>): List<Playlist> {
        val audioDir = AudioDirSnapshot(context)
        return idsInDisplayOrder.map { id ->
            Playlist(id = id, name = nameFor(id), songCount = songsFor(id, audioDir, allSongs).size, isDynamic = true)
        }
    }

    fun songsFor(playlistId: Int, context: Context, allSongs: List<Song>): List<Song> =
        songsFor(playlistId, AudioDirSnapshot(context), allSongs)

    private fun songsFor(playlistId: Int, audioDir: AudioDirSnapshot, allSongs: List<Song>): List<Song> = when (playlistId) {
        ALL_SONGS_ID -> allSongs.filter { audioDir.findAudioFile(it.title, it.artist) != null }
        NO_MP3_ID -> allSongs.filter { audioDir.findAudioFile(it.title, it.artist) == null }
        NEW_SONGS_ID -> {
            val cutoff = System.currentTimeMillis() - NEW_SONG_MAX_AGE_MILLIS
            allSongs.filter { song ->
                val mp3 = audioDir.findAudioFile(song.title, song.artist) ?: return@filter false
                mp3.lastModified() >= cutoff
            }
        }
        GUITAR_BACKING_TRACKS_ID -> allSongs.filter { audioDir.findGuitarAudioFile(it.title, it.artist) != null }
        else -> emptyList()
    }
}
