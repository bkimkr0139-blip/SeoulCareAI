package com.seoul.aiwelfare.data.model

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class Subject(
    val id: String? = null,
    val name: String,
    val age: Int? = null,
    val gender: String? = null,
    val phone: String? = null,
    val address: String? = null,
    val district: String? = null,
    @Json(name = "welfare_center") val welfareCenter: String? = null,
    @Json(name = "assigned_staff_email") val assignedStaffEmail: String? = null,
    @Json(name = "assigned_social_worker_email") val assignedSocialWorkerEmail: String? = null,
    @Json(name = "risk_level") val riskLevel: String = "정상",
    @Json(name = "health_notes") val healthNotes: String? = null,
    @Json(name = "personality_notes") val personalityNotes: String? = null,
    @Json(name = "emergency_contact") val emergencyContact: String? = null,
    @Json(name = "last_call_date") val lastCallDate: String? = null,
    val status: String = "active"
)
