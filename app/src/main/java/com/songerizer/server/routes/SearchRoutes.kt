package com.songerizer.server.routes

import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.data.repository.SongFilter
import com.songerizer.data.repository.SongMatch
import com.songerizer.data.repository.SongRepository
import com.songerizer.ml.MiniLmEmbedder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * `/api/search*` -- Einstein's semantic search (embedding the query text on-device via ONNX),
 * plus the filtered/"more like these"/"rank by fit" queries behind the native Explore screen
 * (EinsteinExploreScreen in MainActivity).
 */
class SearchRoutes(
    private val songRepository: SongRepository,
    private val einsteinRepository: EinsteinRepository,
    private val miniLmEmbedder: () -> MiniLmEmbedder
) {
    /** Plain/semantic search, honoring the same filters as Explore's filter panel. */
    fun search(query: Map<String, String>): JSONObject = runBlocking {
        val q = query["q"]?.trim().orEmpty()
        val limit = query["limit"]?.toIntOrNull()?.coerceIn(1, 200) ?: 20
        val embedding = if (q.isEmpty()) null else miniLmEmbedder().embed(q)
        matchesJson(einsteinRepository.searchFiltered(embedding, filterFromQuery(query), limit))
    }

    fun facets(): JSONObject = runBlocking {
        JSONObject()
            .put("genres", JSONArray(songRepository.getDistinctGenres()))
            .put("keys", JSONArray(songRepository.getDistinctKeys()))
    }

    /** Songs similar to a seed group's centroid, honoring the filter panel, seeds excluded. */
    fun more(body: JSONObject): JSONObject = runBlocking {
        val seedIds = intArray(body, "songIds")
        val limit = body.optInt("limit", 50)
        matchesJson(einsteinRepository.moreLikeThese(seedIds, filterFromBody(body), limit))
    }

    /** Selected songs ordered worst-fit-first, plus the group's overall coherence. */
    fun rankByFit(body: JSONObject): JSONObject = runBlocking {
        val ids = intArray(body, "songIds")
        val matches = einsteinRepository.rankByFit(ids)
        val coherence = einsteinRepository.coherence(ids)
        val json = matchesJson(matches)
        if (coherence != null) json.put("coherence", coherence) else json
    }

    private fun matchesJson(matches: List<SongMatch>): JSONObject = JSONObject().put(
        "results",
        JSONArray(matches.map { m -> JSONObject().put("song", m.song.toJson()).put("distance", m.distance) })
    )

    private fun intArray(body: JSONObject, key: String): List<Int> =
        body.optJSONArray(key)?.let { arr -> (0 until arr.length()).map { arr.getInt(it) } }.orEmpty()

    private fun filterFromQuery(query: Map<String, String>): SongFilter = SongFilter(
        genres = splitSet(query["genre"]),
        keys = splitSet(query["key"]),
        yearMin = query["yearMin"]?.toIntOrNull(),
        yearMax = query["yearMax"]?.toIntOrNull(),
        durationMinMs = query["durationMinMs"]?.toLongOrNull(),
        durationMaxMs = query["durationMaxMs"]?.toLongOrNull(),
        rankMin = query["rankMin"]?.toIntOrNull(),
        rankMax = query["rankMax"]?.toIntOrNull(),
        artistContains = query["artist"]
    )

    private fun filterFromBody(body: JSONObject): SongFilter = SongFilter(
        genres = splitSet(body.optString("genre", "")),
        keys = splitSet(body.optString("key", "")),
        yearMin = body.optInt("yearMin", -1).takeIf { it >= 0 },
        yearMax = body.optInt("yearMax", -1).takeIf { it >= 0 },
        durationMinMs = body.optLong("durationMinMs", -1).takeIf { it >= 0 },
        durationMaxMs = body.optLong("durationMaxMs", -1).takeIf { it >= 0 },
        rankMin = body.optInt("rankMin", -1).takeIf { it >= 0 },
        rankMax = body.optInt("rankMax", -1).takeIf { it >= 0 },
        artistContains = body.optString("artist", "").ifBlank { null }
    )

    private fun splitSet(raw: String?): Set<String> =
        raw?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
}
