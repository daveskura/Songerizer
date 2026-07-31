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

    /**
     * Inserts a new song, or if [originalTitle] (the title the song had when editing began,
     * null when creating fresh) already exists in the table, updates that row's title/capo/
     * content in place instead. [artist] is only written when non-null -- Dylan's editor
     * doesn't expose an artist field, so its calls leave artist/song_key/rank untouched on
     * an update; Rockyokie's editor does have one, so it passes it explicitly.
     */
    suspend fun upsertSong(originalTitle: String?, title: String, artist: String? = null, capo: String, content: String) =
        withContext(Dispatchers.IO) {
            val matchTitle = originalTitle ?: title
            val exists = localDatabase.database.rawQuery(
                "SELECT 1 FROM songs WHERE title = ? LIMIT 1",
                arrayOf(matchTitle)
            ).use { it.moveToFirst() }

            if (exists) {
                if (artist != null) {
                    localDatabase.database.execSQL(
                        "UPDATE songs SET title = ?, artist = ?, capo = ?, content = ?, " +
                            "updated_at = CURRENT_TIMESTAMP WHERE title = ?",
                        arrayOf(title, artist, capo, content, matchTitle)
                    )
                } else {
                    localDatabase.database.execSQL(
                        "UPDATE songs SET title = ?, capo = ?, content = ?, updated_at = CURRENT_TIMESTAMP " +
                            "WHERE title = ?",
                        arrayOf(title, capo, content, matchTitle)
                    )
                }
            } else {
                localDatabase.database.execSQL(
                    "INSERT INTO songs (title, artist, song_key, capo, content, created_at, updated_at) " +
                        "VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    arrayOf(title, artist ?: "", "", capo, content)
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
