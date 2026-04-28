package com.seoul.aiwelfare.network

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores the Base44 bearer token securely and exposes the current auth state.
 * Token is persisted in EncryptedSharedPreferences (AES-256).
 */
@Singleton
class AuthManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            ENC_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val _authState = MutableStateFlow(loadToken() != null)
    val authState: StateFlow<Boolean> = _authState

    fun saveToken(token: String, subjectId: String? = null) {
        prefs.edit()
            .putString(KEY_TOKEN, token)
            .apply {
                subjectId?.let { putString(KEY_SUBJECT_ID, it) }
            }
            .apply()
        _authState.value = true
    }

    /**
     * Force-update the stored subject_id to match the current build's canonical ID, regardless
     * of any value already stored. Used at app boot so changing the build constant migrates
     * existing installs (otherwise an old "demo-subject" string from a prior debug seed would
     * stick around forever and the backend would reject every request).
     */
    fun setSubjectId(subjectId: String) {
        if (subjectId.isBlank()) return
        if (prefs.getString(KEY_SUBJECT_ID, null) == subjectId) return
        prefs.edit().putString(KEY_SUBJECT_ID, subjectId).apply()
    }

    fun loadToken(): String? = prefs.getString(KEY_TOKEN, null)

    fun loadSubjectId(): String? = prefs.getString(KEY_SUBJECT_ID, null)

    fun clear() {
        prefs.edit().clear().apply()
        _authState.value = false
    }

    companion object {
        private const val ENC_PREFS_NAME = "seoul_care_secure_prefs"
        private const val KEY_TOKEN = "base44_access_token"
        private const val KEY_SUBJECT_ID = "current_subject_id"
    }
}
