package com.seoul.aiwelfare.data.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class ConversationSession(
    val id: String? = null,
    @Json(name = "subject_id") val subjectId: String,
    @Json(name = "subject_name") val subjectName: String? = null,
    @Json(name = "iot_event_id") val iotEventId: String? = null,
    @Json(name = "experiment_profile_id") val experimentProfileId: String? = null,
    val channel: String = "mobile_web",
    @Json(name = "session_status") val sessionStatus: String = "active",
    @Json(name = "risk_level") val riskLevel: String = "정상",
    @Json(name = "started_at") val startedAt: String? = null,
    @Json(name = "ended_at") val endedAt: String? = null,
    @Json(name = "first_response_ms") val firstResponseMs: Long? = null,
    @Json(name = "total_duration_sec") val totalDurationSec: Double? = null,
    @Json(name = "was_escalated") val wasEscalated: Boolean = false,
    @Json(name = "termination_reason") val terminationReason: String? = null,
    @Json(name = "turn_count") val turnCount: Int = 0,
    @Json(name = "barge_in_count") val bargeInCount: Int = 0,
    @Json(name = "silence_count") val silenceCount: Int = 0,
    val summary: String? = null
)
