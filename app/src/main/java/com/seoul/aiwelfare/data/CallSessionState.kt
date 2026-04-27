package com.seoul.aiwelfare.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Singleton state holder bridging [com.seoul.aiwelfare.service.CallService] (writer) and
 * [com.seoul.aiwelfare.ui.call.CallViewModel] (reader). Lets the UI show live transcript,
 * AI text, and status transitions instead of a static "연결 중…".
 */
@Singleton
class CallSessionState @Inject constructor() {

    enum class Phase { Idle, Connecting, Listening, Recognizing, Thinking, Speaking, Ended, Error }

    data class TurnItem(val role: String, val text: String)

    data class UiState(
        val phase: Phase = Phase.Idle,
        val partialTranscript: String = "",
        val currentAiText: String = "",
        val transcript: List<TurnItem> = emptyList(),
        val error: String? = null,
        val memoryFactsUsed: Int = 0,
        val detectedTopic: String? = null,
        val isRisk: Boolean = false,
        val shouldEndCall: Boolean = false
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun setPhase(phase: Phase) = _state.update { it.copy(phase = phase) }

    fun setPartialTranscript(text: String) = _state.update { it.copy(partialTranscript = text) }

    fun addUserTurn(text: String) = _state.update {
        it.copy(
            phase = Phase.Thinking,
            partialTranscript = "",
            transcript = it.transcript + TurnItem("user", text)
        )
    }

    fun appendAiText(text: String) = _state.update {
        it.copy(
            phase = Phase.Speaking,
            currentAiText = (it.currentAiText + " " + text).trim()
        )
    }

    fun commitAiTurn(fullText: String, memoryFactsUsed: Int, detectedTopic: String?, isRisk: Boolean) =
        _state.update {
            it.copy(
                phase = Phase.Listening,
                currentAiText = "",
                transcript = it.transcript + TurnItem("ai", fullText),
                memoryFactsUsed = memoryFactsUsed,
                detectedTopic = detectedTopic,
                isRisk = isRisk
            )
        }

    fun setShouldEnd() = _state.update { it.copy(shouldEndCall = true, phase = Phase.Ended) }

    fun setError(msg: String?) = _state.update { it.copy(phase = Phase.Error, error = msg) }

    fun reset() = _state.update { UiState() }

    fun clearTranscript() = _state.update {
        it.copy(transcript = emptyList(), currentAiText = "", partialTranscript = "")
    }
}
