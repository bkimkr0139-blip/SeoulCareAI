package com.seoul.aiwelfare.network.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * DTOs for Base44 function invocations. See spec §5 "Base44 연동 사양".
 * Function endpoint: POST /apps/{appId}/functions/{functionName}
 */

// ---------- processAudio (main orchestrator, returns full JSON) ----------

@JsonClass(generateAdapter = true)
data class ProcessAudioRequest(
    @Json(name = "session_id") val sessionId: String,
    @Json(name = "user_input") val userInput: String,
    val action: String? = null
)

@JsonClass(generateAdapter = true)
data class ProcessAudioResponse(
    @Json(name = "ai_response") val aiResponse: String,
    val sentences: List<AudioSentence> = emptyList(),
    @Json(name = "detected_topic") val detectedTopic: String? = null,
    @Json(name = "llm_latency_ms") val llmLatencyMs: Long? = null,
    @Json(name = "tts_latency_ms") val ttsLatencyMs: Long? = null,
    @Json(name = "memory_facts_used") val memoryFactsUsed: Int = 0,
    @Json(name = "is_risk") val isRisk: Boolean = false,
    val priority: String? = null,
    @Json(name = "should_end_call") val shouldEndCall: Boolean = false,
    @Json(name = "termination_detected") val terminationDetected: String? = null
)

@JsonClass(generateAdapter = true)
data class AudioSentence(
    val index: Int,
    val text: String,
    @Json(name = "audio_url") val audioUrl: String? = null,
    @Json(name = "tts_latency") val ttsLatency: Long? = null
)

// ---------- dagloStreamingSTT ----------

@JsonClass(generateAdapter = true)
data class DagloSttRequest(
    @Json(name = "audioBase64") val audioBase64: String,
    val mimeType: String = "audio/webm",
    val apiKey: String? = null
)

@JsonClass(generateAdapter = true)
data class DagloSttResponse(
    val transcript: String,
    @Json(name = "latency_ms") val latencyMs: Long? = null
)

// ---------- dagloTTS (fallback) ----------

@JsonClass(generateAdapter = true)
data class TtsGenerateRequest(
    val text: String,
    val provider: String? = null,
    val apiKey: String? = null
)

@JsonClass(generateAdapter = true)
data class TtsGenerateResponse(
    @Json(name = "audio_url") val audioUrl: String,
    @Json(name = "latency_ms") val latencyMs: Long? = null
)

// ---------- generateFillerTTS ----------

@JsonClass(generateAdapter = true)
data class FillerTtsResponse(
    val fillers: Map<String, FillerClip> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class FillerClip(
    val text: String,
    @Json(name = "audio_url") val audioUrl: String
)

// ---------- Location ping (recordLocation function + LocationPing entity) ----------

/**
 * Sent to the backend each time the [com.seoul.aiwelfare.service.LocationMonitorService] gets
 * a fresh GPS fix. The backend persists these as `LocationPing` entities so the guardian
 * dashboard can render the current pin and the polyline trace for the elder's day.
 *
 * `consentAtMs` is replayed with every ping so the audit trail proves consent was active at
 * the moment the position was captured — not just at the moment the consent toggle was last
 * touched. `source` distinguishes "gps" vs "network" provider for accuracy debugging.
 */
@JsonClass(generateAdapter = true)
data class LocationPingRequest(
    @Json(name = "subject_id") val subjectId: String,
    val lat: Double,
    val lng: Double,
    @Json(name = "accuracy_m") val accuracyMeters: Float,
    @Json(name = "recorded_at_ms") val recordedAtMs: Long,
    @Json(name = "consent_at_ms") val consentAtMs: Long,
    val source: String = "gps",
    @Json(name = "battery_pct") val batteryPct: Int? = null,
    @Json(name = "speed_mps") val speedMps: Float? = null
)

@JsonClass(generateAdapter = true)
data class LocationPingResponse(
    val ok: Boolean = true,
    val id: String? = null
)

// ---------- Base44 generic envelope for errors ----------

@JsonClass(generateAdapter = true)
data class Base44Error(
    val message: String? = null,
    val code: String? = null
)
