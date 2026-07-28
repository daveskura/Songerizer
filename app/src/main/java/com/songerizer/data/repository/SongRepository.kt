package com.songerizer.data.repository

import android.database.Cursor
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SongRepository(private val localDatabase: LocalDatabase) {

    suspend fun getAllSongs(szOrderBy: String): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        localDatabase.database.rawQuery(
            "SELECT id, title, artist, content, song_key, capo FROM songs ORDER BY $szOrderBy",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    suspend fun getRankedSongs(szRank: String, szSortOrder: String): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        localDatabase.database.rawQuery(
            "SELECT id, title, artist, content, song_key, capo FROM songs WHERE `rank` like ? ORDER BY $szSortOrder",
            arrayOf(szRank)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    suspend fun updateLastViewed(title: String) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET last_viewed=CURRENT_TIMESTAMP WHERE title = ?",
            arrayOf(title)
        )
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
