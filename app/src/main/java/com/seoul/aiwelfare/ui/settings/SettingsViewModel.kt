package com.seoul.aiwelfare.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.seoul.aiwelfare.audio.UserVoiceProfile
import com.seoul.aiwelfare.data.UserSettings
import com.seoul.aiwelfare.data.local.SessionLogDao
import com.seoul.aiwelfare.service.LocationMonitorService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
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

    /**
     * Apply the consent toggle. Granting will both persist consent and start the foreground
     * service; revoking persists revocation and stops the service. The service ALSO observes
     * the StateFlow and self-stops on revoke — calling stop() here is belt-and-suspenders so
     * the notification disappears immediately rather than on the next StateFlow tick.
     */
    fun setLocationConsent(granted: Boolean) {
        settings.setLocationConsent(granted)
        if (granted) LocationMonitorService.start(appContext)
        else LocationMonitorService.stop(appContext)
    }

    fun setLocationIntervalSec(seconds: Int) = settings.setLocationIntervalSec(seconds)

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
