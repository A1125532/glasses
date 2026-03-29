package com.pi.server.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AiRequest(
    val text: String,
    @SerialName("conversation_history") val conversationHistory: List<ChatMessage>? = null,
    @SerialName("current_destination") val currentDestination: String? = null,
    val origin: String? = null,
)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String,
)

@Serializable
data class AiResponse(
    val reply: String,
    val intent: String,
    @SerialName("origin_used") val originUsed: String? = null,
)

@Serializable
data class NavigateTickRequest(
    val origin: String,
    @SerialName("current_destination") val currentDestination: String,
    @SerialName("last_remaining_m") val lastRemainingM: Double? = null,
)

@Serializable
data class NavigateTickResponse(
    val instruction: String,
    @SerialName("first_step_key") val firstStepKey: String,
    @SerialName("remaining_m") val remainingM: Double,
    @SerialName("steps_count") val stepsCount: Int,
    @SerialName("warn_off_route") val warnOffRoute: Boolean,
    @SerialName("off_route_message") val offRouteMessage: String = "",
    val error: String? = null,
)

@Serializable
data class TranscribeResponse(
    val text: String = "",
    val error: String? = null,
)

@Serializable
data class StatusResponse(
    val status: String,
    val message: String,
)

@Serializable
data class SimpleError(val error: String)
