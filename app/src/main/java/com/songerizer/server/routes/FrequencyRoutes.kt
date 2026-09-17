package com.songerizer.server.routes

import com.songerizer.data.repository.SavedFrequencyRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * `/api/frequencies*` -- FHz's saved-tone CRUD. The tone itself is generated client-side with
 * the Web Audio API (an OscillatorNode), so the server never touches audio synthesis here.
 */
class FrequencyRoutes(private val repository: SavedFrequencyRepository) {

    fun list(): JSONObject = runBlocking {
        JSONObject().put("frequencies", JSONArray(repository.getAll().map { it.toJson() }))
    }

    fun create(body: JSONObject): JSONObject = runBlocking {
        val freq = body.optDouble("frequencyHz")
        require(!freq.isNaN() && freq > 0) { "frequencyHz must be a positive number" }
        repository.save(freq, body.optString("comment", ""))
        JSONObject().put("ok", true)
    }

    fun delete(id: Int): JSONObject = runBlocking {
        repository.delete(id)
        JSONObject().put("ok", true)
    }
}
