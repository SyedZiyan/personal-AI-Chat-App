package com.example.aichatapp.data.chat

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ChatRepository(context: Context, private val json: Json) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadMessages(): List<ChatMessage> {
        val saved = prefs.getString(KEY_SAVED_CHATS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<ChatMessage>>(saved)
                .filter { !it.isTyping && it.role != Role.ERROR }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveMessages(messages: List<ChatMessage>) {
        // Never persist in-flight typing placeholders or transient error bubbles.
        val persistable = messages.filter { !it.isTyping && it.role != Role.ERROR }
        val serialized = json.encodeToString(persistable)
        prefs.edit().putString(KEY_SAVED_CHATS, serialized).apply()
    }

    fun clearMessages() {
        prefs.edit().remove(KEY_SAVED_CHATS).apply()
    }

    companion object {
        private const val PREFS_NAME = "chat_prefs"
        private const val KEY_SAVED_CHATS = "saved_chats"
    }
}
