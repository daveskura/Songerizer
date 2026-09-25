package com.songerizer.data.remote

import com.songerizer.data.local.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val GEMINI_DEFAULT_MODEL = "gemini-3.5-flash"
// Free-tier flash models routinely 503 ("high demand") for minutes at a time, while flash-lite
// stays up -- so a failed default-model attempt falls back to this rather than surfacing the
// error, trading a little quality for actually getting an answer.
private const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val GEMINI_ENDPOINT_BASE = "https://generativelanguage.googleapis.com/v1beta/models"

private const val OVERLOADED_RETRY_COUNT = 2
private const val OVERLOADED_RETRY_DELAY_MS = 2_000L

object GeminiClient {

    suspend fun generateContent(
        prompt: String,
        model: String = GEMINI_DEFAULT_MODEL
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = AppSettings.effectiveGeminiApiKey
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Set a Gemini API key in Admin > Settings first")
            )
        }

        val primary = requestWithRetries(prompt, model, apiKey)
        if (primary.isSuccess || model == GEMINI_FALLBACK_MODEL) return@withContext primary

        requestWithRetries(prompt, GEMINI_FALLBACK_MODEL, apiKey)
    }

    private suspend fun requestWithRetries(prompt: String, model: String, apiKey: String): Result<String> {
        var attempt = 0
        while (true) {
            val result = requestOnce(prompt, model, apiKey)
            val error = result.exceptionOrNull()
            if (error is OverloadedException && attempt < OVERLOADED_RETRY_COUNT) {
                attempt++
                delay(OVERLOADED_RETRY_DELAY_MS * attempt)
                continue
            }
            return result
        }
    }

    private fun requestOnce(prompt: String, model: String, apiKey: String): Result<String> {
        try {
            val connection = (URL("$GEMINI_ENDPOINT_BASE/$model:generateContent?key=$apiKey")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 30_000
                readTimeout = 30_000
            }

            val requestBody = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
            )
            connection.outputStream.use { it.write(requestBody.toString().toByteArray()) }

            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream.bufferedReader().use { it.readText() }

            if (responseCode !in 200..299) {
                val message = "Gemini request failed ($responseCode): $responseText"
                return Result.failure(if (responseCode == 503) OverloadedException(message) else Exception(message))
            }

            val text = JSONObject(responseText)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")

            return Result.success(text)
        } catch (e: Exception) {
            return Result.failure(e)
        }
    }

    private class OverloadedException(message: String) : Exception(message)
}
