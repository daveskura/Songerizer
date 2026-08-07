package com.songerizer.data.repository

import android.database.Cursor
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.model.Playlist
import com.songerizer.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CRUD over the playlists/playlist_songs tables (see LocalDatabase.ensurePlaylistSchema).
 * Unlike songs, playlists are entirely app-managed, so there's no sync/import path to worry
 * about here -- just plain reads and writes.
 */
class PlaylistRepository(private val localDatabase: LocalDatabase) {

    suspend fun getAllPlaylists(): List<Playlist> = withContext(Dispatchers.IO) {
        val playlists = mutableListOf<Playlist>()
        val sql = """
            SELECT playlists.id, playlists.name, COUNT(playlist_songs.song_id) AS song_count
            FROM playlists
            LEFT JOIN playlist_songs ON playlist_songs.playlist_id = playlists.id
            GROUP BY playlists.id
            ORDER BY playlists.name COLLATE NOCASE
        """.trimIndent()
        localDatabase.database.rawQuery(sql, null).use { cursor ->
            while (cursor.moveToNext()) {
                playlists.add(
                    Playlist(
                        id = cursor.getInt(cursor.getColumnIndexOrThrow("id")),
                        name = cursor.getString(cursor.getColumnIndexOrThrow("name")) ?: "",
                        songCount = cursor.getInt(cursor.getColumnIndexOrThrow("song_count"))
                    )
                )
            }
        }
        playlists
    }

    suspend fun getSongsForPlaylist(playlistId: Int): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        val sql = """
            SELECT songs.id, songs.title, songs.artist, songs.content, songs.song_key, songs.capo
            FROM playlist_songs
            JOIN songs ON songs.id = playlist_songs.song_id
            WHERE playlist_songs.playlist_id = ?
            ORDER BY playlist_songs.position
        """.trimIndent()
        localDatabase.database.rawQuery(sql, arrayOf(playlistId)).use { cursor ->
            while (cursor.moveToNext()) songs.add(cursor.toSong())
        }
        songs
    }

    /** Creates a new playlist named [name] containing [songIds], preserving their order. */
    suspend fun createPlaylist(name: String, songIds: List<Int>): Int = withContext(Dispatchers.IO) {
        val db = localDatabase.database
        db.execSQL(
            "INSERT INTO playlists (name, created_at, updated_at) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
            arrayOf(name)
        )
        val playlistId = db.rawQuery("SELECT last_insert_rowid()", null).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
        insertSongs(playlistId, songIds)
        playlistId
    }

    suspend fun renamePlaylist(playlistId: Int, name: String) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE playlists SET name = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
            arrayOf(name, playlistId)
        )
    }

    suspend fun deletePlaylist(playlistId: Int) = withContext(Dispatchers.IO) {
        val db = localDatabase.database
        db.execSQL("DELETE FROM playlist_songs WHERE playlist_id = ?", arrayOf(playlistId))
        db.execSQL("DELETE FROM playlists WHERE id = ?", arrayOf(playlistId))
    }

    /** Replaces playlist [playlistId]'s song membership with exactly [songIds], in order. */
    suspend fun setPlaylistSongs(playlistId: Int, songIds: List<Int>) = withContext(Dispatchers.IO) {
        val db = localDatabase.database
        db.execSQL("DELETE FROM playlist_songs WHERE playlist_id = ?", arrayOf(playlistId))
        insertSongs(playlistId, songIds)
        db.execSQL("UPDATE playlists SET updated_at = CURRENT_TIMESTAMP WHERE id = ?", arrayOf(playlistId))
    }

    private fun insertSongs(playlistId: Int, songIds: List<Int>) {
        val db = localDatabase.database
        songIds.forEachIndexed { index, songId ->
            db.execSQL(
                "INSERT OR IGNORE INTO playlist_songs (playlist_id, song_id, position) VALUES (?, ?, ?)",
                arrayOf(playlistId, songId, index)
            )
        }
    }

    private fun Cursor.toSong() = Song(
        id = getInt(getColumnIndexOrThrow("id")),
        title = getString(getColumnIndexOrThrow("title")) ?: "",
        artist = getString(getColumnIndexOrThrow("artist")) ?: "",
        content = getString(getColumnIndexOrThrow("content")) ?: "",
        songKey = getString(getColumnIndexOrThrow("song_key")) ?: "",
        capo = getString(getColumnIndexOrThrow("capo")) ?: ""
    )
}
