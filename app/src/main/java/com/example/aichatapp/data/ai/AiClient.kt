package com.example.aichatapp.data.ai

import com.example.aichatapp.data.chat.ChatMessage
import com.example.aichatapp.data.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AiClient(private val json: Json) {
    private val client = HttpClient(Android) {
        // Parse non-2xx responses ourselves so errors stay clean and readable.
        expectSuccess = false
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 30_000
            requestTimeoutMillis = 30_000
        }
    }

    suspend fun sendChat(
        history: List<ChatMessage>,
        settings: AppSettings,
        systemPrompt: String = DEFAULT_SYSTEM_PROMPT
    ): AiResult {
        val attempts = AiResponseParser.buildAttemptPlan(settings)
        if (attempts.isEmpty()) {
            throw AiException(
                userMessage = "Assistant is not configured in this build."
            )
        }

        val apiMessages = AiResponseParser.buildApiMessages(history, systemPrompt)
        var firstError: AiException? = null

        for ((index, attempt) in attempts.withIndex()) {
            try {
                val reply = executeRequest(
                    provider = attempt.provider,
                    apiKey = attempt.apiKey,
                    model = attempt.model,
                    messages = apiMessages,
                    maxCompletionTokens = DEFAULT_MAX_COMPLETION_TOKENS
                )
                return AiResult(
                    text = reply,
                    provider = attempt.provider,
                    model = attempt.model,
                    usedFallback = attempt.isFallback || index > 0,
                    fallbackReason = firstError?.userMessage
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                if (firstError == null) firstError = e
                val hasNext = index < attempts.lastIndex
                if (!hasNext || !e.canFallback) {
                    throw e
                }
            }
        }

        throw firstError ?: AiException(userMessage = "Assistant could not handle the request right now.")
    }

    suspend fun testConnection(
        provider: AiProvider,
        apiKey: String,
        model: String
    ): String {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            throw AiException(
                provider = provider,
                userMessage = "Assistant is not configured in this build."
            )
        }
        val cleanModel = model.trim().ifBlank { provider.defaultModel }
        executeRequest(
            provider = provider,
            apiKey = cleanKey,
            model = cleanModel,
            messages = listOf(
                ApiMessage(role = "user", content = "Reply with OK.")
            ),
            maxCompletionTokens = TEST_MAX_COMPLETION_TOKENS
        )
        return "Connection is working."
    }

    private suspend fun executeRequest(
        provider: AiProvider,
        apiKey: String,
        model: String,
        messages: List<ApiMessage>,
        maxCompletionTokens: Int
    ): String {
        return try {
            val response = client.post(provider.endpoint) {
                header(HttpHeaders.Authorization, "Bearer $apiKey")
                contentType(ContentType.Application.Json)
                setBody(
                    ChatCompletionRequest(
                        model = model,
                        messages = messages,
                        maxCompletionTokens = maxCompletionTokens
                    )
                )
            }
            val rawBody = response.bodyAsText()
            AiResponseParser.parseChatResponse(
                statusCode = response.status.value,
                rawBody = rawBody,
                provider = provider,
                json = json
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            throw e
        } catch (e: UnknownHostException) {
            throw AiException(
                provider = provider,
                userMessage = "No internet connection. Please check your connection and try again.",
                canFallback = true,
                cause = e
            )
        } catch (e: ConnectException) {
            throw AiException(
                provider = provider,
                userMessage = "Could not connect. Please check your internet connection.",
                canFallback = true,
                cause = e
            )
        } catch (e: SocketTimeoutException) {
            throw AiException(
                provider = provider,
                userMessage = "Request timed out. Please try again.",
                canFallback = true,
                cause = e
            )
        } catch (e: HttpRequestTimeoutException) {
            throw AiException(
                provider = provider,
                userMessage = "Request timed out. Please try again.",
                canFallback = true,
                cause = e
            )
        } catch (e: IOException) {
            throw AiException(
                provider = provider,
                userMessage = "Network error. Please try again.",
                canFallback = true,
                cause = e
            )
        } catch (e: Exception) {
            throw AiException(
                provider = provider,
                userMessage = "Something went wrong. Please try again.",
                canFallback = true,
                cause = e
            )
        }
    }

    fun close() {
        client.close()
    }

    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "You are Personal AI. Be concise, clear, and conversational. " +
                "Do not use long paragraphs unless requested."
    }
}
