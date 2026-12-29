package com.example.aichatapp.data.chat

import kotlinx.serialization.Serializable

enum class Role {
    USER,
    ASSISTANT,
    ERROR
}

@Serializable
data class ChatMessage(
    val id: Long,
    val text: String,
    val role: Role,
    val timestamp: String,
    val providerLabel: String? = null,
    val isTyping: Boolean = false
)
