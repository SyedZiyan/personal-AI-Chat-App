package com.example.aichatapp

import com.example.aichatapp.data.ai.AiException
import com.example.aichatapp.data.ai.AiProvider
import com.example.aichatapp.data.ai.AiResponseParser
import com.example.aichatapp.data.chat.ChatMessage
import com.example.aichatapp.data.chat.Role
import com.example.aichatapp.data.settings.AppSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatLogicTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun parseChatResponse_returnsContentForValid200() {
        val body = """
            {
              "id": "chatcmpl-123",
              "choices": [
                {
                  "index": 0,
                  "message": {
                    "role": "assistant",
                    "content": "  Hello!  ",
                    "reasoning": "internal reasoning ignored"
                  }
                }
              ],
              "usage": { "total_tokens": 12 }
            }
        """.trimIndent()

        val result = AiResponseParser.parseChatResponse(200, body, AiProvider.GROQ, json)
        assertEquals("Hello!", result)
    }

    @Test
    fun parseChatResponse_hidesProviderAndSerializationInternalsWhenChoicesMissing() {
        val body = """{"id":"bad","other":"value"}"""
        val error = runCatching {
            AiResponseParser.parseChatResponse(200, body, AiProvider.GEMINI, json)
        }.exceptionOrNull() as AiException

        assertFalse(error.userMessage.contains("missing at path"))
        assertFalse(error.userMessage.contains("Gemini", ignoreCase = true))
        assertTrue(error.userMessage.contains("empty response", ignoreCase = true))
        assertTrue(error.canFallback)
    }

    @Test
    fun parseChatResponse_throwsReadableErrorOnMalformed200Json() {
        val error = runCatching {
            AiResponseParser.parseChatResponse(200, "{not-json", AiProvider.GROQ, json)
        }.exceptionOrNull() as AiException

        assertTrue(error.userMessage.contains("unexpected response format", ignoreCase = true))
        assertFalse(error.userMessage.contains("Groq", ignoreCase = true))
        assertTrue(error.canFallback)
    }

    @Test
    fun parseChatResponse_hidesProviderNameOn401() {
        val body = """{"error":{"message":"Invalid API Key","type":"invalid_request_error"}}"""
        val error = runCatching {
            AiResponseParser.parseChatResponse(401, body, AiProvider.GROQ, json)
        }.exceptionOrNull() as AiException

        assertEquals(401, error.statusCode)
        assertTrue(error.userMessage.contains("Authentication failed", ignoreCase = true))
        assertFalse(error.userMessage.contains("Groq", ignoreCase = true))
        assertTrue(error.canFallback)
    }

    @Test
    fun parseChatResponse_handlesGeminiArrayErrorEnvelopeWithoutLeakingName() {
        val body = """[{"error":{"message":"API key not valid. Please pass a valid API key.","code":"invalid_api_key"}}]"""
        val error = runCatching {
            AiResponseParser.parseChatResponse(400, body, AiProvider.GEMINI, json)
        }.exceptionOrNull() as AiException

        assertEquals(400, error.statusCode)
        assertFalse(error.userMessage.contains("Gemini", ignoreCase = true))
        assertFalse(error.userMessage.contains("API key", ignoreCase = true))
    }

    @Test
    fun parseChatResponse_allowsFallbackAndHidesModelNameOnDecommissioned400() {
        val body = """{"error":{"message":"The model llama-3.3-70b-versatile has been decommissioned","code":"model_decommissioned"}}"""
        val error = runCatching {
            AiResponseParser.parseChatResponse(400, body, AiProvider.GROQ, json)
        }.exceptionOrNull() as AiException

        assertTrue(error.canFallback)
        assertFalse(error.userMessage.contains("llama", ignoreCase = true))
        assertFalse(error.userMessage.contains("Groq", ignoreCase = true))
    }

    @Test
    fun parseChatResponse_disablesFallbackOnGeneric400() {
        val body = """{"error":{"message":"messages must not be empty"}}"""
        val error = runCatching {
            AiResponseParser.parseChatResponse(400, body, AiProvider.GEMINI, json)
        }.exceptionOrNull() as AiException

        assertFalse(error.canFallback)
        assertFalse(error.userMessage.contains("Gemini", ignoreCase = true))
    }

    @Test
    fun parseChatResponse_handles429WithoutLeakingProviderName() {
        val error = runCatching {
            AiResponseParser.parseChatResponse(429, "Too many requests", AiProvider.GROQ, json)
        }.exceptionOrNull() as AiException

        assertTrue(error.canFallback)
        assertTrue(error.userMessage.contains("rate limit", ignoreCase = true))
        assertFalse(error.userMessage.contains("Groq", ignoreCase = true))
    }

    @Test
    fun buildApiMessages_filtersErrorsTypingAndAppliesWindow() {
        val history = listOf(
            ChatMessage(1, "first", Role.USER, "10:00 AM"),
            ChatMessage(2, "error boom", Role.ERROR, "10:00 AM"),
            ChatMessage(3, "answer", Role.ASSISTANT, "10:01 AM"),
            ChatMessage(4, "typing...", Role.ASSISTANT, "10:01 AM", isTyping = true),
            ChatMessage(5, "   ", Role.USER, "10:02 AM"),
            ChatMessage(6, "latest", Role.USER, "10:02 AM")
        )

        val apiMessages = AiResponseParser.buildApiMessages(
            history = history,
            systemPrompt = "sys",
            maxMessages = 2
        )

        assertEquals(3, apiMessages.size)
        assertEquals("system", apiMessages[0].role)
        assertEquals("assistant", apiMessages[1].role)
        assertEquals("answer", apiMessages[1].content)
        assertEquals("user", apiMessages[2].role)
        assertEquals("latest", apiMessages[2].content)
    }

    @Test
    fun buildAttemptPlan_ordersPrimaryAndFallbackCorrectly() {
        val both = AppSettings(
            primaryProvider = AiProvider.GROQ,
            groqApiKey = "gsk_test",
            geminiApiKey = "gem_test",
            enableFallback = true
        )
        val plan = AiResponseParser.buildAttemptPlan(both)
        assertEquals(2, plan.size)
        assertEquals(AiProvider.GROQ, plan[0].provider)
        assertFalse(plan[0].isFallback)
        assertEquals(AiProvider.GEMINI, plan[1].provider)
        assertTrue(plan[1].isFallback)

        val noFallback = both.copy(enableFallback = false)
        assertEquals(1, AiResponseParser.buildAttemptPlan(noFallback).size)

        val onlyFallbackKey = both.copy(groqApiKey = "")
        val fallbackOnlyPlan = AiResponseParser.buildAttemptPlan(onlyFallbackKey)
        assertEquals(1, fallbackOnlyPlan.size)
        assertEquals(AiProvider.GEMINI, fallbackOnlyPlan[0].provider)
        assertTrue(fallbackOnlyPlan[0].isFallback)

        val noKeys = both.copy(groqApiKey = "", geminiApiKey = "")
        assertTrue(AiResponseParser.buildAttemptPlan(noKeys).isEmpty())
    }

    @Test
    fun buildRevealChunks_endsWithFullTextAndCapsSteps() {
        assertTrue(AiResponseParser.buildRevealChunks("").isEmpty())
        assertEquals(listOf("Hi!"), AiResponseParser.buildRevealChunks("Hi!"))

        val longText = List(120) { "word$it" }.joinToString(" ")
        val chunks = AiResponseParser.buildRevealChunks(longText, maxSteps = 20)
        assertTrue(chunks.size <= 22)
        assertEquals(longText, chunks.last())
    }
}
