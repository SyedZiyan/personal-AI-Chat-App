package com.example.aichatapp.data.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class AiProvider(
    val displayName: String,
    val endpoint: String,
    val defaultModel: String,
    val suggestedModels: List<String>
) {
    GROQ(
        displayName = "Groq",
        endpoint = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "openai/gpt-oss-120b",
        suggestedModels = listOf(
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b",
            "qwen/qwen3.8-27b"
        )
    ),
    GEMINI(
        displayName = "Gemini",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-3.1-flash-lite",
        suggestedModels = listOf(
            "gemini-3.1-flash-lite",
            "gemini-2.5-flash-lite"
        )
    )
}

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ApiMessage>,
    // Caps combined reasoning + output tokens while staying compatible with both Groq and Gemini.
    @SerialName("max_completion_tokens")
    val maxCompletionTokens: Int = DEFAULT_MAX_COMPLETION_TOKENS
)

@Serializable
data class ApiMessage(
    val role: String,
    val content: String
)

@Serializable
data class ChatCompletionResponse(
    val choices: List<ChatChoice> = emptyList()
)

@Serializable
data class ChatChoice(
    val message: ApiMessage? = null
)

@Serializable
data class ApiErrorEnvelope(
    val error: ApiErrorDetail? = null,
    val message: String? = null,
    val detail: String? = null
)

@Serializable
data class ApiErrorDetail(
    val message: String? = null,
    val type: String? = null,
    val code: String? = null
)

data class ProviderAttempt(
    val provider: AiProvider,
    val apiKey: String,
    val model: String,
    val isFallback: Boolean
)

data class AiResult(
    val text: String,
    val provider: AiProvider,
    val model: String,
    val usedFallback: Boolean,
    val fallbackReason: String? = null
)

class AiException(
    val statusCode: Int? = null,
    val provider: AiProvider? = null,
    val userMessage: String,
    val canFallback: Boolean = false,
    cause: Throwable? = null
) : Exception(userMessage, cause)

const val DEFAULT_MAX_COMPLETION_TOKENS = 2048
const val TEST_MAX_COMPLETION_TOKENS = 256
const val DEFAULT_HISTORY_WINDOW = 24
