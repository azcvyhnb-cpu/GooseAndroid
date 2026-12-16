package com.goose.android.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class ChatMessage(
    val id: String,
    val role: String, // "user" | "assistant" | "tool"
    val content: String,
    val toolName: String? = null
)

class GooseApiClient(private val portProvider: () -> Int) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun baseUrl(): String = "http://127.0.0.1:${portProvider()}"

    suspend fun healthCheck(): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("${baseUrl()}/status").get().build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun sendPrompt(
        sessionId: String,
        prompt: String,
        onToken: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val bodyJson = buildJsonObject {
                put("session_id", sessionId)
                put("prompt", prompt)
            }.toString()

            val req = Request.Builder()
                .url("${baseUrl()}/reply")
                .post(bodyJson.toRequestBody(mediaType))
                .header("Accept", "text/event-stream")
                .build()

            val fullText = StringBuilder()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${resp.code}: ${resp.body?.string().orEmpty()}")
                    )
                }
                val source = resp.body?.source() ?: return@withContext Result.success("")
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val payload = line.removePrefix("data:").trim()
                        if (payload == "[DONE]" || payload.isEmpty()) continue
                        val chunk = extractTextChunk(payload)
                        if (chunk.isNotEmpty()) {
                            fullText.append(chunk)
                            onToken(chunk)
                        }
                    }
                }
            }
            Result.success(fullText.toString())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractTextChunk(payload: String): String {
        return try {
            val obj = json.decodeFromString<JsonObject>(payload)
            obj["text"]?.toString()?.trim('"')
                ?: obj["delta"]?.toString()?.trim('"')
                ?: obj["content"]?.toString()?.trim('"')
                ?: ""
        } catch (_: Exception) {
            payload
        }
    }
}
