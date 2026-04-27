package com.seoul.aiwelfare.ui.training

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.seoul.aiwelfare.audio.AudioRecorder
import com.seoul.aiwelfare.audio.UserVoiceProfile
import com.seoul.aiwelfare.audio.VadDetector
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Drives the explicit voice-training flow:
 *   1. Show one of N predefined phrases.
 *   2. Record while user reads it.
 *   3. VAD-detected end-of-utterance → add as sample to [UserVoiceProfile].
 *   4. Advance to next phrase. After N completed, profile is fully trained.
 */
@HiltViewModel
class VoiceTrainingViewModel @Inject constructor(
    private val recorder: AudioRecorder,
    private val vad: VadDetector,
    private val voiceProfile: UserVoiceProfile
) : ViewModel() {

    val phrases = listOf(
        "안녕하세요. 오늘 날씨가 참 좋네요.",
        "어제 저녁에는 무엇을 드셨나요?",
        "주말에는 가족과 시간을 보냈어요.",
        "요즘은 산책을 자주 합니다.",
        "건강하게 잘 지내고 있습니다."
    )

    enum class Phase { Idle, Listening, Captured, Saving, Done, Error }

    data class UiState(
        val currentIndex: Int = 0,
        val phase: Phase = Phase.Idle,
        val message: String = "",
        val totalSamplesStored: Int = 0
    )

    private val _state = MutableStateFlow(UiState(totalSamplesStored = voiceProfile.sampleCount()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var recordJob: Job? = null

    fun startRecording() {
        if (_state.value.currentIndex >= phrases.size) return
        _state.value = _state.value.copy(phase = Phase.Listening, message = "녹음 중… 천천히 또박또박 읽어주세요")
        val buffer = ArrayDeque<ByteArray>()
        var spoken = false
        vad.reset()
        recordJob?.cancel()
        recordJob = viewModelScope.launch {
            recorder.record()
                .catch { Timber.e(it, "training record failed"); _state.value = _state.value.copy(phase = Phase.Error, message = it.message ?: "녹음 오류") }
                .collect { chunk ->
                    val s = vad.analyze(chunk)
                    if (s.isSpeech) {
                        spoken = true
                        buffer.addLast(chunk)
                    } else if (spoken) {
                        buffer.addLast(chunk)  // include trailing silence to capture full word tail
                    }
                    if (s.endOfUtterance && spoken) {
                        recordJob?.cancel()
                        val pcm = buffer.fold(ByteArray(0)) { acc, c -> acc + c }
                        if (pcm.size >= 16_000) {
                            voiceProfile.addTrainingSample(pcm)
                            val next = _state.value.currentIndex + 1
                            _state.value = UiState(
                                currentIndex = next,
                                phase = if (next >= phrases.size) Phase.Done else Phase.Captured,
                                message = if (next >= phrases.size) "✅ 학습이 완료되었습니다"
                                          else "잘 녹음되었습니다 — 다음 문장 준비",
                                totalSamplesStored = voiceProfile.sampleCount()
                            )
                        } else {
                            _state.value = _state.value.copy(phase = Phase.Error,
                                message = "녹음이 너무 짧습니다. 다시 시도해주세요.")
                        }
                    }
                }
        }
    }

    fun stopRecording() {
        recordJob?.cancel()
        recordJob = null
        if (_state.value.phase == Phase.Listening) {
            _state.value = _state.value.copy(phase = Phase.Idle, message = "녹음이 취소되었습니다")
        }
    }

    fun reset() {
        stopRecording()
        voiceProfile.reset()
        _state.value = UiState(totalSamplesStored = 0)
    }

    override fun onCleared() {
        super.onCleared()
        recordJob?.cancel()
    }
}
