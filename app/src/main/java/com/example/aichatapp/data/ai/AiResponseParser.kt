package com.example.aichatapp.data.ai

import com.example.aichatapp.data.chat.ChatMessage
import com.example.aichatapp.data.chat.Role
import com.example.aichatapp.data.settings.AppSettings
import kotlinx.serialization.json.Json

/**
 * Pure Kotlin helpers for request building, fallback planning, and response/error parsing.
 * User-facing messages intentionally omit provider and model names.
 */
object AiResponseParser {

    fun buildApiMessages(
        history: List<ChatMessage>,
        systemPrompt: String,
        maxMessages: Int = DEFAULT_HISTORY_WINDOW
    ): List<ApiMessage> {
        val conversation = history
            .asSequence()
            .filter { it.role != Role.ERROR && !it.isTyping && it.text.isNotBlank() }
            .toList()
            .takeLast(maxMessages)
            .map { msg ->
                val apiRole = if (msg.role == Role.USER) "user" else "assistant"
                ApiMessage(role = apiRole, content = msg.text)
            }
        return listOf(ApiMessage(role = "system", content = systemPrompt)) + conversation
    }

    fun buildAttemptPlan(settings: AppSettings): List<ProviderAttempt> {
        val attempts = mutableListOf<ProviderAttempt>()
        val primary = settings.primaryProvider
        val primaryKey = settings.keyFor(primary)
        if (primaryKey.isNotBlank()) {
            attempts += ProviderAttempt(
                provider = primary,
                apiKey = primaryKey,
                model = settings.modelFor(primary),
                isFallback = false
            )
        }

        if (settings.enableFallback) {
            val fallback = settings.fallbackProvider()
            val fallbackKey = settings.keyFor(fallback)
            if (fallbackKey.isNotBlank()) {
                attempts += ProviderAttempt(
                    provider = fallback,
                    apiKey = fallbackKey,
                    model = settings.modelFor(fallback),
                    isFallback = true
                )
            }
        }
        return attempts
    }

    fun parseChatResponse(
        statusCode: Int,
        rawBody: String,
        provider: AiProvider,
        json: Json
    ): String {
        if (statusCode in 200..299) {
            val parsed = try {
                json.decodeFromString<ChatCompletionResponse>(rawBody)
            } catch (e: Exception) {
                throw AiException(
                    statusCode = statusCode,
                    provider = provider,
                    userMessage = "Received an unexpected response format. Please try again.",
                    canFallback = true,
                    cause = e
                )
            }

            val content = parsed.choices.firstOrNull()?.message?.content?.trim().orEmpty()
            if (content.isEmpty()) {
                throw AiException(
                    statusCode = statusCode,
                    provider = provider,
                    userMessage = "Received an empty response. Please try again.",
                    canFallback = true
                )
            }
            return content
        }

        val (detail, code) = extractErrorInfo(rawBody, json)
        val lowerCombined = "$code $detail".lowercase()
        val isModelIssue = "decommission" in lowerCombined ||
            "model_not_found" in lowerCombined ||
            "does not exist" in lowerCombined ||
            "retired" in lowerCombined ||
            "deprecated" in lowerCombined
        val isQuotaIssue = "quota" in lowerCombined || "rate_limit" in lowerCombined || "rate limit" in lowerCombined

        return when (statusCode) {
            401, 403 -> throw AiException(
                statusCode = statusCode,
                provider = provider,
                userMessage = "Authentication failed. Please check your configuration.",
                canFallback = true
            )
            404 -> throw AiException(
                statusCode = statusCode,
                provider = provider,
                userMessage = "Service endpoint is currently unavailable.",
                canFallback = true
            )
            429 -> throw AiException(
                statusCode = statusCode,
                provider = provider,
                userMessage = "Rate limit reached. Please wait a moment and try again.",
                canFallback = true
            )
            in 500..599 -> throw AiException(
                statusCode = statusCode,
                provider = provider,
                userMessage = "Service is temporarily unavailable (HTTP $statusCode).",
                canFallback = true
            )
            400 -> throw AiException(
                statusCode = statusCode,
                provider = provider,
                userMessage = if (isModelIssue) {
                    "Assistant service needs an update right now."
                } else {
                    "Request could not be processed (HTTP 400)."
                },
                canFallback = isModelIssue || isQuotaIssue
            )
            else -> throw AiException(
                statusCode = statusCode,
                provider = provider,
                userMessage = "Request failed (HTTP $statusCode).",
                canFallback = isModelIssue || isQuotaIssue
            )
        }
    }

    private fun extractErrorInfo(rawBody: String, json: Json): Pair<String, String> {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return "" to ""
        return try {
            val envelope = if (trimmed.startsWith("[")) {
                json.decodeFromString<List<ApiErrorEnvelope>>(trimmed).firstOrNull()
                    ?: return "" to ""
            } else {
                json.decodeFromString<ApiErrorEnvelope>(trimmed)
            }
            val message = envelope.error?.message
                ?.takeIf { it.isNotBlank() }
                ?: envelope.message?.takeIf { it.isNotBlank() }
                ?: envelope.detail?.takeIf { it.isNotBlank() }
                ?: ""
            val code = envelope.error?.code.orEmpty()
            message.trim().take(240) to code.trim()
        } catch (_: Exception) {
            trimmed.replace(Regex("\\s+"), " ").take(180) to ""
        }
    }

    /**
     * Splits a completed reply into smooth reveal chunks so fast providers feel instant
     * while preserving a pleasant typing effect (capped to finish within ~350-500ms).
     */
    fun buildRevealChunks(fullText: String, maxSteps: Int = 24): List<String> {
        if (fullText.isEmpty()) return emptyList()
        if (fullText.length <= 24) return listOf(fullText)

        val approxChunkSize = ((fullText.length + maxSteps - 1) / maxSteps).coerceAtLeast(12)
        val chunks = mutableListOf<String>()
        var index = 0
        while (index < fullText.length) {
            var end = (index + approxChunkSize).coerceAtMost(fullText.length)
            if (end < fullText.length) {
                val nextSpace = fullText.indexOf(' ', startIndex = end)
                if (nextSpace != -1 && nextSpace - end <= 10) {
                    end = nextSpace + 1
                }
            }
            chunks += fullText.substring(0, end)
            index = end
        }
        return chunks
    }
}
