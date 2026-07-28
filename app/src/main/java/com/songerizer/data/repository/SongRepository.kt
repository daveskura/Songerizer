package com.songerizer.data.repository

import com.songerizer.data.model.Song
import com.songerizer.data.remote.MySqlService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.ResultSet

class SongRepository(private val mySqlService: MySqlService) {

    suspend fun getAllSongs(szOrderBy:String): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        val connection = mySqlService.getConnection() ?: return@withContext emptyList()

        try {
            val statement = connection.createStatement()
            val resultSet: ResultSet = statement.executeQuery(
                "SELECT id, title, artist, content, song_key, capo FROM songs ORDER BY $szOrderBy"
            )
            while (resultSet.next()) {
                songs.add(resultSet.toSong())
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            try { connection.close() } catch (e: Throwable) { e.printStackTrace() }
        }

        songs
    }

    suspend fun getRankedSongs(szRank: String, szSortOrder: String): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        val connection = mySqlService.getConnection() ?: return@withContext emptyList()

        try {
            val statement = connection.createStatement()
            val resultSet: ResultSet = statement.executeQuery(
                "SELECT id, title, artist, content, song_key, capo FROM songs WHERE `rank` like '$szRank' ORDER BY $szSortOrder"
            )
            while (resultSet.next()) {
                songs.add(resultSet.toSong())
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            try { connection.close() } catch (e: Throwable) { e.printStackTrace() }
        }

        songs
    }

    suspend fun updateLastViewed(title: String) = withContext(Dispatchers.IO) {
        val connection = mySqlService.getConnection() ?: return@withContext
        try {
            val stmt = connection.prepareStatement(
                "UPDATE songs SET last_viewed=CURRENT_TIMESTAMP WHERE title = ?"
            )
            stmt.setString(1, title)
            stmt.executeUpdate()
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            try { connection.close() } catch (e: Throwable) { e.printStackTrace() }
        }
    }

    private fun ResultSet.toSong() = Song(
        id = getInt("id"),
        title = getString("title") ?: "",
        artist = getString("artist") ?: "",
        content = getString("content") ?: "",
        songKey = getString("song_key") ?: "",
        capo = getString("capo") ?: ""
    )
}
