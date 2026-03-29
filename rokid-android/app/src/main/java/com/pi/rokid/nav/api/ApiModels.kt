package com.pi.rokid.nav.api

import com.google.gson.annotations.SerializedName

data class AiRequest(
    val text: String,
    @SerializedName("conversation_history") val conversationHistory: List<ChatMessage>? = null,
    @SerializedName("current_destination") val currentDestination: String? = null,
    val origin: String? = null,
)

data class ChatMessage(
    val role: String,
    val content: String,
)

data class AiResponse(
    val reply: String,
    val intent: String,
    @SerializedName("origin_used") val originUsed: String? = null,
)

data class TranscribeResponse(
    val text: String = "",
    val error: String? = null,
)
