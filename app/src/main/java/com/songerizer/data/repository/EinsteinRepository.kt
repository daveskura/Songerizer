package com.songerizer.data.repository

import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.model.Song
import com.songerizer.ml.VectorMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class SongMatch(val song: Song, val distance: Float)

/**
 * Nearest-neighbor and group search over the song embeddings.
 *
 * [search] is the fast path used by Simon and the playlist builder -- it queries the
 * song_vectors sqlite-vec vec0 virtual table directly (the sqlite-vec extension is loaded on
 * LocalDatabase's connection, see LocalDatabase.kt).
 *
 * The Explore screen's filtered / centroid / outlier queries ([searchFiltered],
 * [moreLikeThese], [rankByFit], [coherence]) instead work over an in-memory copy of every
 * embedding ([vectorCache]) and score with plain cosine in Kotlin -- the library is small
 * (hundreds to low thousands of songs) so this is a sub-millisecond scan, and it sidesteps
 * sqlite-vec's restrictions on combining a KNN MATCH with arbitrary metadata filters.
 */
class EinsteinRepository(private val localDatabase: LocalDatabase) {

    @Volatile
    private var vectorCache: Map<Int, FloatArray>? = null

    suspend fun search(queryEmbedding: FloatArray, limit: Int = 20): List<SongMatch> =
        withContext(Dispatchers.IO) {
            val sql = """
                SELECT ${songColumns()}, song_vectors.distance AS distance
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

    /**
     * Songs matching [filter], ranked by semantic distance to [query] when it's non-null,
     * otherwise by title. [query] can be a prompt embedding, a single song's stored vector,
     * or a centroid.
     */
    suspend fun searchFiltered(query: FloatArray?, filter: SongFilter, limit: Int = 50): List<SongMatch> =
        withContext(Dispatchers.IO) {
            val (where, args) = filter.toSqlWhere()
            val candidates = mutableListOf<Song>()
            localDatabase.database.rawQuery(
                "SELECT ${SONG_COLUMNS} FROM songs WHERE $where",
                args.toTypedArray()
            ).use { cursor ->
                while (cursor.moveToNext()) candidates.add(cursor.toSong())
            }

            if (query == null) {
                return@withContext candidates
                    .sortedBy { it.title.lowercase() }
                    .take(limit)
                    .map { SongMatch(it, 0f) }
            }

            val vectors = vectors()
            candidates.mapNotNull { song ->
                val v = vectors[song.id] ?: return@mapNotNull null
                SongMatch(song, 1f - VectorMath.cosine(query, v))
            }.sortedBy { it.distance }.take(limit)
        }

    /** Unit-length mean of the stored vectors for [songIds]; null if none are embedded. */
    suspend fun centroidOf(songIds: Collection<Int>): FloatArray? = withContext(Dispatchers.IO) {
        val vectors = vectors()
        VectorMath.centroid(songIds.mapNotNull { vectors[it] })
    }

    /**
     * Songs similar to the group [seedIds] as a whole (their centroid), honoring [filter], with
     * the seed songs themselves removed from the result.
     */
    suspend fun moreLikeThese(seedIds: Collection<Int>, filter: SongFilter, limit: Int = 50): List<SongMatch> {
        val centroid = centroidOf(seedIds) ?: return emptyList()
        val seed = seedIds.toSet()
        return searchFiltered(centroid, filter, limit + seed.size).filter { it.song.id !in seed }.take(limit)
    }

    /**
     * [songIds] ordered worst-fit-first: each song's distance from the group centroid, so the
     * songs least like the rest of the set come first ("which of these don't belong").
     */
    suspend fun rankByFit(songIds: Collection<Int>): List<SongMatch> = withContext(Dispatchers.IO) {
        val centroid = centroidOf(songIds) ?: return@withContext emptyList()
        val vectors = vectors()
        val songsById = songsByIds(songIds)
        songIds.mapNotNull { id ->
            val v = vectors[id] ?: return@mapNotNull null
            val song = songsById[id] ?: return@mapNotNull null
            SongMatch(song, 1f - VectorMath.cosine(centroid, v))
        }.sortedByDescending { it.distance }
    }

    /** Mean cosine similarity of [songIds] to their own centroid (0..1); null if <2 are embedded. */
    suspend fun coherence(songIds: Collection<Int>): Float? = withContext(Dispatchers.IO) {
        val vectors = vectors()
        val present = songIds.mapNotNull { vectors[it] }
        if (present.size < 2) return@withContext null
        val centroid = VectorMath.centroid(present) ?: return@withContext null
        present.map { VectorMath.cosine(centroid, it) }.average().toFloat()
    }

    /** The stored vector for one song, e.g. to seed a "more like this one" search. */
    suspend fun vectorFor(songId: Int): FloatArray? = withContext(Dispatchers.IO) { vectors()[songId] }

    /**
     * Writes/replaces this song's embedding so it becomes findable by [search] immediately --
     * called right after a song is created or edited (see SongRepository.upsertSong callers in
     * MainActivity), instead of only after the next offline batch-embedding run.
     */
    suspend fun upsertEmbedding(songId: Int, embedding: FloatArray) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL("DELETE FROM song_vectors WHERE song_id = ?", arrayOf(songId))
        localDatabase.database.execSQL(
            "INSERT INTO song_vectors (song_id, embedding) VALUES (?, ?)",
            arrayOf(songId, serializeEmbedding(embedding))
        )
        vectorCache = null
    }

    suspend fun deleteEmbedding(songId: Int) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL("DELETE FROM song_vectors WHERE song_id = ?", arrayOf(songId))
        vectorCache = null
    }

    // Every embedding, loaded once and reused until an upsert/delete invalidates it.
    private fun vectors(): Map<Int, FloatArray> {
        vectorCache?.let { return it }
        val loaded = HashMap<Int, FloatArray>()
        localDatabase.database.rawQuery("SELECT song_id, embedding FROM song_vectors", null).use { cursor ->
            while (cursor.moveToNext()) {
                loaded[cursor.getInt(0)] = deserializeEmbedding(cursor.getBlob(1))
            }
        }
        return loaded.also { vectorCache = it }
    }

    private fun songsByIds(ids: Collection<Int>): Map<Int, Song> {
        if (ids.isEmpty()) return emptyMap()
        val placeholders = ids.joinToString(",") { "?" }
        val byId = HashMap<Int, Song>()
        localDatabase.database.rawQuery(
            "SELECT $SONG_COLUMNS FROM songs WHERE id IN ($placeholders)",
            ids.map { it.toString() }.toTypedArray()
        ).use { cursor ->
            while (cursor.moveToNext()) cursor.toSong().let { byId[it.id] = it }
        }
        return byId
    }

    private fun songColumns() = SONG_COLUMNS.split(", ").joinToString(", ") { "songs.$it" }

    // sqlite-vec stores FLOAT[n] vectors as the raw little-endian float32 bytes, the same
    // layout Python's sqlite_vec.serialize_float32 produces.
    private fun serializeEmbedding(embedding: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(embedding.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        embedding.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    private fun deserializeEmbedding(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buffer.float }
    }
}
