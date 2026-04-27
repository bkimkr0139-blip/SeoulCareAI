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
        val confirmHangUp: Boolean = true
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
        confirmHangUp = prefs.getBoolean(K_CONFIRM_HANGUP, true)
    )

    fun setSubjectName(v: String) = update { putString(K_SUBJECT_NAME, v) }
    fun setGuardianName(v: String) = update { putString(K_GUARDIAN_NAME, v) }
    fun setGuardianPhone(v: String) = update { putString(K_GUARDIAN_PHONE, v) }
    fun setVoiceVolume(v: Int) = update { putInt(K_VOLUME, v.coerceIn(1, 15)) }
    fun setSpeechRate(percent: Int) = update { putInt(K_SPEECH_RATE, percent.coerceIn(70, 130)) }
    fun setConfirmHangUp(v: Boolean) = update { putBoolean(K_CONFIRM_HANGUP, v) }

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
    }
}
