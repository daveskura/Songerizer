package com.songerizer.server.routes

import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.ml.MiniLmEmbedder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** `/api/search` -- Einstein's semantic search, embedding the query text on-device via ONNX. */
class SearchRoutes(
    private val einsteinRepository: EinsteinRepository,
    private val miniLmEmbedder: () -> MiniLmEmbedder
) {
    fun search(query: Map<String, String>): JSONObject = runBlocking {
        val q = query["q"]?.trim().orEmpty()
        if (q.isEmpty()) return@runBlocking JSONObject().put("results", JSONArray())
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 20
        val embedding = miniLmEmbedder().embed(q)
        val matches = einsteinRepository.search(embedding, limit)
        JSONObject().put(
            "results",
            JSONArray(matches.map { m -> JSONObject().put("song", m.song.toJson()).put("distance", m.distance) })
        )
    }
}
