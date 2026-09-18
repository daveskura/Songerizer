package com.songerizer.data.remote

import com.songerizer.data.local.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val CLAUDE_DEFAULT_MODEL = "claude-opus-5"
private const val CLAUDE_ENDPOINT = "https://api.anthropic.com/v1/messages"
private const val CLAUDE_MAX_TOKENS = 8_000

object ClaudeClient {

    // model is a parameter (not a fixed constant) so cheaper/simpler lookups -- e.g.
    // DescriptiveTagFetcher's metadata extraction -- can use a lighter model than the default,
    // without affecting callers like lyrics/chords fetch that want the stronger one.
    suspend fun generateContent(
        prompt: String,
        model: String = CLAUDE_DEFAULT_MODEL
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = AppSettings.effectiveAnthropicApiKey
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Set an Anthropic API key in Admin > Settings first")
            )
        }
        try {
            val connection = (URL(CLAUDE_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-api-key", apiKey)
                setRequestProperty("anthropic-version", "2023-06-01")
                connectTimeout = 30_000
                readTimeout = 30_000
            }

            val requestBody = JSONObject()
                .put("model", model)
                .put("max_tokens", CLAUDE_MAX_TOKENS)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                )
            connection.outputStream.use { it.write(requestBody.toString().toByteArray()) }

            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream.bufferedReader().use { it.readText() }

            if (responseCode !in 200..299) {
                return@withContext Result.failure(Exception("Claude request failed ($responseCode): $responseText"))
            }

            val text = JSONObject(responseText)
                .getJSONArray("content")
                .getJSONObject(0)
                .getString("text")

            Result.success(text)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
