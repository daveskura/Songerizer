package com.songerizer.data.repository

import android.database.Cursor
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SongMatch(val song: Song, val distance: Float)

/**
 * Runs nearest-neighbor search over the song_vectors table (a sqlite-vec vec0 virtual table,
 * see batch_processing/pop_embeddings_all-MiniLM-L6-v2.py) for Einstein's free-form prompt
 * search. The sqlite-vec extension is loaded on LocalDatabase's connection (see
 * LocalDatabase.kt) so this just queries it directly.
 */
class EinsteinRepository(private val localDatabase: LocalDatabase) {

    suspend fun search(queryEmbedding: FloatArray, limit: Int = 20): List<SongMatch> =
        withContext(Dispatchers.IO) {
            val sql = """
                SELECT songs.id, songs.title, songs.artist, songs.content, songs.song_key, songs.capo,
                       song_vectors.distance AS distance
                FROM song_vectors
                JOIN songs ON songs.id = song_vectors.song_id
                WHERE embedding MATCH ? AND k = ?
                ORDER BY distance
            """.trimIndent()

            val matches = mutableListOf<SongMatch>()
            localDatabase.database.rawQuery(sql, arrayOf(serializeEmbedding(queryEmbedding), limit)).use { cursor ->
                while (cursor.moveToNext()) {
                    matches.add(
                        SongMatch(
                            song = cursor.toSong(),
                            distance = cursor.getFloat(cursor.getColumnIndexOrThrow("distance"))
                        )
                    )
                }
            }
            matches
        }

    // sqlite-vec stores FLOAT[n] vectors as the raw little-endian float32 bytes, the same
    // layout Python's sqlite_vec.serialize_float32 produces.
    private fun serializeEmbedding(embedding: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(embedding.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        embedding.forEach { buffer.putFloat(it) }
        return buffer.array()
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
