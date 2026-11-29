package com.infinitywebapps.edith.ai

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.infinitywebapps.edith.data.AiProviderType
import com.infinitywebapps.edith.data.SecretStore
import com.infinitywebapps.edith.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

sealed interface AiResult {
    data class Answer(val text: String, val provider: String) : AiResult
    data class NotConfigured(val reason: String) : AiResult
    data class Failed(val reason: String) : AiResult
}

/** Optional AI provider for open questions. Disabled unless the user configures one in Settings. */
interface AiProvider {
    val name: String
    suspend fun ask(question: String): AiResult
}

private const val SYSTEM_PROMPT =
    "You are EDITH, a voice assistant whose answers are shown on a tiny 128x64 monochrome display in smart " +
        "glasses (21 characters per line, 3 lines per page). Answer in plain text, no markdown, no lists, " +
        "at most 50 words. If you do not know or the question needs live data you do not have, say so briefly."

/** Claude via the official Anthropic Java SDK (non-beta Messages API). */
class ClaudeProvider(private val apiKey: String, private val model: String) : AiProvider {
    override val name = "Claude"

    override suspend fun ask(question: String): AiResult = withContext(Dispatchers.IO) {
        val client = AnthropicOkHttpClient.builder().apiKey(apiKey).build()
        try {
            val params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(4096L)
                .system(SYSTEM_PROMPT)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
                .addUserMessage(question)
                .build()
            val r = client.messages().create(params)
            if (r.stopReason().map { it.toString() }.orElse("") == "refusal") {
                return@withContext AiResult.Failed("The AI declined this request")
            }
            val text = r.content().flatMap { b -> b.text().map { listOf(it.text()) }.orElse(emptyList()) }.joinToString(" ").trim()
            if (text.isEmpty()) AiResult.Failed("Empty answer") else AiResult.Answer(text, name)
        } catch (e: UnauthorizedException) {
            AiResult.Failed("API key rejected")
        } catch (e: RateLimitException) {
            AiResult.Failed("Rate limited, try again shortly")
        } catch (e: AnthropicServiceException) {
            AiResult.Failed("AI service error ${e.statusCode()}")
        } catch (e: Exception) {
            AiResult.Failed("Network error: ${e.javaClass.simpleName}")
        } finally {
            client.close()
        }
    }
}

/**
 * Any OpenAI-compatible /v1/chat/completions server - intended for free local servers such as Ollama or
 * LM Studio on the same Wi-Fi. API key optional.
 */
class OpenAiCompatibleProvider(private val baseUrl: String, private val model: String, private val apiKey: String?) : AiProvider {
    override val name = "Local AI"

    override suspend fun ask(question: String): AiResult = withContext(Dispatchers.IO) {
        try {
            val url = URL(baseUrl.trimEnd('/') + "/chat/completions")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true; connectTimeout = 8000; readTimeout = 30000
                setRequestProperty("Content-Type", "application/json")
                if (!apiKey.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
            }
            val body = buildJsonObject {
                put("model", model)
                put("messages", buildJsonArray {
                    add(buildJsonObject { put("role", "system"); put("content", SYSTEM_PROMPT) })
                    add(buildJsonObject { put("role", "user"); put("content", question) })
                })
            }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) return@withContext AiResult.Failed("Server returned HTTP $code")
            val o = Json.parseToJsonElement(conn.inputStream.readBytes().toString(Charsets.UTF_8)).jsonObject
            val text = (o["choices"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")
                ?.let { (it as? JsonPrimitive)?.content }?.trim()
            if (text.isNullOrEmpty()) AiResult.Failed("Unexpected response") else AiResult.Answer(text, name)
        } catch (e: Exception) {
            AiResult.Failed("Cannot reach $baseUrl (${e.javaClass.simpleName})")
        }
    }
}

class AiClient(private val settings: SettingsStore, private val secrets: SecretStore) {
    fun provider(): AiProvider? {
        val s = settings.value
        return when (s.aiProvider) {
            AiProviderType.NONE -> null
            AiProviderType.CLAUDE -> secrets.get(SecretStore.AI_API_KEY)?.takeIf { it.isNotBlank() }?.let { ClaudeProvider(it, s.aiModel.ifBlank { "claude-opus-5-5" }) }
            AiProviderType.OPENAI_COMPATIBLE -> s.aiBaseUrl.takeIf { it.isNotBlank() }?.let { OpenAiCompatibleProvider(it, s.aiModel, secrets.get(SecretStore.AI_API_KEY)) }
        }
    }

    suspend fun ask(question: String): AiResult {
        val p = provider() ?: return AiResult.NotConfigured(
            if (settings.value.aiProvider == AiProviderType.NONE) "AI provider not configured" else "AI provider missing key or URL"
        )
        return withTimeoutOrNull(45000) { p.ask(question) } ?: AiResult.Failed("AI timed out")
    }
}
