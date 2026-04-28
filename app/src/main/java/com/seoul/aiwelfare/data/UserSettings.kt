package com.seoul.aiwelfare.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persisted user-facing settings.  Backed by SharedPreferences and exposed as a [StateFlow]
 * so the Settings screen sees live updates and CallService can pick up changes at session start.
 */
@Singleton
class UserSettings @Inject constructor(
    @ApplicationContext private val context: Context
) {
    data class Snapshot(
        val subjectName: String = "어르신",
        val guardianName: String = "",
        val guardianPhone: String = "",
        val voiceVolume: Int = 8,           // 1..15 STREAM_VOICE_CALL scale; 8 ≈ 50%
        val speechRatePercent: Int = 100,   // 70..130 (% of normal speed) — UI only for now
        val confirmHangUp: Boolean = true,
        // Location-tracking consent. The persistent foreground LocationMonitorService is only
        // started when this is true AND the OS-level FINE_LOCATION (and ideally BACKGROUND)
        // permissions are granted. consentAtMs is the wall-clock instant the elder accepted
        // the privacy notice — surfaced in the UI for audit and shipped along with each ping
        // so the backend can prove consent was active at recording time.
        val locationConsent: Boolean = false,
        val locationConsentAtMs: Long = 0L,
        val locationIntervalSec: Int = 60   // 30..600
    )

    private val prefs: SharedPreferences =
        context.getSharedPreferences("user_settings", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    private fun load(): Snapshot = Snapshot(
        subjectName = prefs.getString(K_SUBJECT_NAME, "어르신") ?: "어르신",
        guardianName = prefs.getString(K_GUARDIAN_NAME, "") ?: "",
        guardianPhone = prefs.getString(K_GUARDIAN_PHONE, "") ?: "",
        voiceVolume = prefs.getInt(K_VOLUME, 8),
        speechRatePercent = prefs.getInt(K_SPEECH_RATE, 100),
        confirmHangUp = prefs.getBoolean(K_CONFIRM_HANGUP, true),
        locationConsent = prefs.getBoolean(K_LOC_CONSENT, false),
        locationConsentAtMs = prefs.getLong(K_LOC_CONSENT_AT, 0L),
        locationIntervalSec = prefs.getInt(K_LOC_INTERVAL, 60)
    )

    fun setSubjectName(v: String) = update { putString(K_SUBJECT_NAME, v) }
    fun setGuardianName(v: String) = update { putString(K_GUARDIAN_NAME, v) }
    fun setGuardianPhone(v: String) = update { putString(K_GUARDIAN_PHONE, v) }
    fun setVoiceVolume(v: Int) = update { putInt(K_VOLUME, v.coerceIn(1, 15)) }
    fun setSpeechRate(percent: Int) = update { putInt(K_SPEECH_RATE, percent.coerceIn(70, 130)) }
    fun setConfirmHangUp(v: Boolean) = update { putBoolean(K_CONFIRM_HANGUP, v) }

    /** Toggle the location-tracking consent. When granted, [Snapshot.locationConsentAtMs] is
     *  stamped with the current wall-clock instant; revoking sets it back to 0 so the audit
     *  trail makes clear that consent isn't currently active. */
    fun setLocationConsent(granted: Boolean) = update {
        putBoolean(K_LOC_CONSENT, granted)
        putLong(K_LOC_CONSENT_AT, if (granted) System.currentTimeMillis() else 0L)
    }
    fun setLocationIntervalSec(seconds: Int) = update {
        putInt(K_LOC_INTERVAL, seconds.coerceIn(30, 600))
    }

    private inline fun update(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit { block() }
        _state.value = load()
    }

    companion object {
        private const val K_SUBJECT_NAME = "subject_name"
        private const val K_GUARDIAN_NAME = "guardian_name"
        private const val K_GUARDIAN_PHONE = "guardian_phone"
        private const val K_VOLUME = "voice_volume"
        private const val K_SPEECH_RATE = "speech_rate_pct"
        private const val K_CONFIRM_HANGUP = "confirm_hangup"
        private const val K_LOC_CONSENT = "loc_consent"
        private const val K_LOC_CONSENT_AT = "loc_consent_at"
        private const val K_LOC_INTERVAL = "loc_interval_sec"
    }
}
