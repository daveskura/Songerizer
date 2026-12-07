package com.songerizer.data.remote

import com.songerizer.data.local.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val CLAUDE_DEFAULT_MODEL = "claude-opus-5-5"
private const val CLAUDE_ENDPOINT = "https://api.anthropic.com/v1/messages"
private const val CLAUDE_MAX_TOKENS = 16_000

// Models that accept the server-side refusal fallback (`fallbacks: "default"`): when a safety
// classifier declines on the requested model, the API retries on a suitable fallback model in
// the same call instead of returning an empty refusal. Not sent for other models (e.g. the Haiku
// used by DescriptiveTagFetcher), which would reject it.
private val FALLBACK_MODELS = setOf("claude-opus-5-5", "claude-opus-5", "claude-fable-5-2", "claude-fable-5-1")
private const val FALLBACK_BETA = "server-side-fallback-2026-07-01"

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
            val useFallback = model in FALLBACK_MODELS
            val connection = (URL(CLAUDE_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-api-key", apiKey)
                setRequestProperty("anthropic-version", "2023-06-01")
                if (useFallback) setRequestProperty("anthropic-beta", FALLBACK_BETA)
                connectTimeout = 30_000
                // Current models think before answering, so a full set of lyrics + chords can take
                // well over 30s -- the old 30s read timeout cut those off.
                readTimeout = 180_000
            }

            val requestBody = JSONObject()
                .put("model", model)
                .put("max_tokens", CLAUDE_MAX_TOKENS)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                )
            if (useFallback) requestBody.put("fallbacks", "default")
            connection.outputStream.use { it.write(requestBody.toString().toByteArray()) }

            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream.bufferedReader().use { it.readText() }

            if (responseCode !in 200..299) {
                return@withContext Result.failure(Exception("Claude request failed ($responseCode): $responseText"))
            }

            val response = JSONObject(responseText)
            if (response.optString("stop_reason") == "refusal") {
                val explanation = response.optJSONObject("stop_details")?.optString("explanation").orEmpty()
                return@withContext Result.failure(
                    Exception("Claude declined this request" + if (explanation.isNotBlank()) ": $explanation" else "")
                )
            }

            // The reply can start with thinking (or fallback) blocks, so take the text blocks
            // rather than assuming content[0] is the answer.
            val content = response.getJSONArray("content")
            val text = buildString {
                for (i in 0 until content.length()) {
                    val block = content.getJSONObject(i)
                    if (block.optString("type") == "text") append(block.optString("text"))
                }
            }
            if (text.isBlank()) {
                return@withContext Result.failure(Exception("Claude returned no text (stop_reason: ${response.optString("stop_reason")})"))
            }
            Result.success(text)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
