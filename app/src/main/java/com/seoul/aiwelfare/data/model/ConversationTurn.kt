package com.seoul.aiwelfare.data.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ConversationTurn(
    val id: String? = null,
    @Json(name = "session_id") val sessionId: String,
    @Json(name = "turn_index") val turnIndex: Int? = null,
    val role: String,
    val content: String,
    @Json(name = "partial_text") val partialText: String? = null,
    @Json(name = "is_barge_in") val isBargeIn: Boolean = false,
    @Json(name = "stt_latency_ms") val sttLatencyMs: Long? = null,
    @Json(name = "llm_latency_ms") val llmLatencyMs: Long? = null,
    @Json(name = "tts_latency_ms") val ttsLatencyMs: Long? = null,
    @Json(name = "emotion_detected") val emotionDetected: String = "neutral"
)
