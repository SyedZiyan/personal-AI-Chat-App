package com.example.aichatapp.ui.chat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.aichatapp.data.ai.AiClient
import com.example.aichatapp.data.ai.AiException
import com.example.aichatapp.data.ai.AiResponseParser
import com.example.aichatapp.data.chat.ChatMessage
import com.example.aichatapp.data.chat.ChatRepository
import com.example.aichatapp.data.chat.Role
import com.example.aichatapp.data.settings.AppSettings
import com.example.aichatapp.data.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Success(val message: String) : ConnectionTestState
    data class Failure(val message: String) : ConnectionTestState
}

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    // encodeDefaults = true ensures max_completion_tokens is always included in outgoing JSON.
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val settingsStore = SettingsStore(application)
    private val chatRepository = ChatRepository(application, json)
    private val aiClient = AiClient(json)

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _messages = MutableStateFlow(chatRepository.loadMessages())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _testState = MutableStateFlow<ConnectionTestState>(ConnectionTestState.Idle)
    val testState: StateFlow<ConnectionTestState> = _testState.asStateFlow()

    private var lastMessageId = _messages.value.maxOfOrNull { it.id } ?: 0L
    private var activeRequestJob: Job? = null

    private fun nextMessageId(): Long {
        val now = System.currentTimeMillis()
        lastMessageId = if (now > lastMessageId) now else lastMessageId + 1
        return lastMessageId
    }

    private fun getCurrentTime(): String {
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || _isLoading.value) return

        val userMsg = ChatMessage(
            id = nextMessageId(),
            text = text,
            role = Role.USER,
            timestamp = getCurrentTime()
        )
        val updatedHistory = _messages.value + userMsg
        _messages.value = updatedHistory
        chatRepository.saveMessages(updatedHistory)
        _isLoading.value = true

        val currentSettings = _settings.value
        activeRequestJob = viewModelScope.launch {
            try {
                val result = aiClient.sendChat(
                    history = updatedHistory,
                    settings = currentSettings
                )
                revealAssistantReply(result.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                appendError(e.userMessage)
            } catch (e: Exception) {
                appendError("Unexpected error: ${e.localizedMessage ?: "please try again."}")
            } finally {
                _isLoading.value = false
            }
        }
    }

    private suspend fun revealAssistantReply(fullText: String) {
        val chunks = AiResponseParser.buildRevealChunks(fullText)
        if (chunks.isEmpty()) return

        val botMsgId = nextMessageId()
        val timestamp = getCurrentTime()
        val placeholder = ChatMessage(
            id = botMsgId,
            text = chunks.first(),
            role = Role.ASSISTANT,
            timestamp = timestamp,
            providerLabel = null,
            isTyping = chunks.size > 1
        )
        _messages.update { it + placeholder }

        for (i in 1 until chunks.size) {
            delay(CHUNK_DELAY_MS)
            val chunk = chunks[i]
            val isLast = i == chunks.lastIndex
            _messages.update { list ->
                list.map { msg ->
                    if (msg.id == botMsgId) msg.copy(text = chunk, isTyping = !isLast) else msg
                }
            }
        }

        chatRepository.saveMessages(_messages.value)
    }

    private fun appendError(errorText: String) {
        val errorMsg = ChatMessage(
            id = nextMessageId(),
            text = errorText,
            role = Role.ERROR,
            timestamp = getCurrentTime()
        )
        _messages.update { it + errorMsg }
    }

    fun setFallbackEnabled(enabled: Boolean) {
        val current = _settings.value
        val updated = settingsStore.save(
            primaryProvider = current.primaryProvider,
            groqModel = current.groqModel,
            geminiModel = current.geminiModel,
            enableFallback = enabled
        )
        _settings.value = updated
    }

    fun testConnection() {
        val current = _settings.value
        val attempts = AiResponseParser.buildAttemptPlan(current)
        if (attempts.isEmpty()) {
            _testState.value = ConnectionTestState.Failure("Assistant is not configured in this build.")
            return
        }

        _testState.value = ConnectionTestState.Testing
        viewModelScope.launch {
            var lastError: String? = null
            for (attempt in attempts) {
                try {
                    aiClient.testConnection(attempt.provider, attempt.apiKey, attempt.model)
                    _testState.value = ConnectionTestState.Success("Connection is working.")
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AiException) {
                    lastError = e.userMessage
                } catch (_: Exception) {
                    lastError = "Connection test failed. Please try again."
                }
            }
            _testState.value = ConnectionTestState.Failure(
                lastError ?: "Connection test failed. Please try again."
            )
        }
    }

    fun clearTestState() {
        _testState.value = ConnectionTestState.Idle
    }

    fun clearChat() {
        activeRequestJob?.cancel()
        activeRequestJob = null
        _isLoading.value = false
        _messages.value = emptyList()
        chatRepository.clearMessages()
    }

    override fun onCleared() {
        super.onCleared()
        aiClient.close()
    }

    companion object {
        private const val CHUNK_DELAY_MS = 16L
    }
}
