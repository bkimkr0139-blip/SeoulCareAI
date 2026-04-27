package com.seoul.aiwelfare.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.seoul.aiwelfare.audio.UserVoiceProfile
import com.seoul.aiwelfare.data.UserSettings
import com.seoul.aiwelfare.data.local.SessionLogDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: UserSettings,
    private val voiceProfile: UserVoiceProfile,
    private val sessionLogDao: SessionLogDao
) : ViewModel() {

    val state: StateFlow<UserSettings.Snapshot> = settings.state

    private val _profileSamples = MutableStateFlow(voiceProfile.sampleCount())
    val profileSamples: StateFlow<Int> = _profileSamples.asStateFlow()

    fun setSubjectName(v: String) = settings.setSubjectName(v)
    fun setGuardianName(v: String) = settings.setGuardianName(v)
    fun setGuardianPhone(v: String) = settings.setGuardianPhone(v)
    fun setVoiceVolume(v: Int) = settings.setVoiceVolume(v)
    fun setSpeechRate(v: Int) = settings.setSpeechRate(v)
    fun setConfirmHangUp(v: Boolean) = settings.setConfirmHangUp(v)

    fun resetVoiceProfile() {
        voiceProfile.reset()
        _profileSamples.value = 0
    }

    fun refreshProfileCount() {
        _profileSamples.value = voiceProfile.sampleCount()
    }

    fun clearAllConversationHistory(subjectId: String? = null) {
        viewModelScope.launch {
            if (subjectId != null) sessionLogDao.deleteForSubject(subjectId)
            else sessionLogDao.deleteAll()
        }
    }
}
