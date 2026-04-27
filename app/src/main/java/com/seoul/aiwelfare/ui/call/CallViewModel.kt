package com.seoul.aiwelfare.ui.call

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.seoul.aiwelfare.data.CallSessionState
import com.seoul.aiwelfare.data.local.SessionLogDao
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Thin view-model that re-exposes the singleton [CallSessionState] written by the
 * foreground [com.seoul.aiwelfare.service.CallService].
 *
 * On creation, also hydrates the transcript with recent Room-persisted turns for the subject
 * so screen rotations / app restarts don't lose conversational context on screen.
 */
@HiltViewModel
class CallViewModel @Inject constructor(
    private val sessionState: CallSessionState,
    private val sessionLogDao: SessionLogDao
) : ViewModel() {
    val state: StateFlow<CallSessionState.UiState> = sessionState.state

    fun restoreRecentTranscript(subjectId: String, limit: Int = 20) {
        viewModelScope.launch {
            runCatching {
                val rows = sessionLogDao.recentForSubject(subjectId, limit).reversed()
                if (rows.isEmpty()) return@runCatching
                Timber.i("Restoring %d recent turns for subject=%s", rows.size, subjectId)
                rows.forEach { row ->
                    if (row.role == "user") sessionState.addUserTurn(row.content)
                    else sessionState.commitAiTurn(row.content, 0, null, false)
                }
            }.onFailure { Timber.w(it, "restoreRecentTranscript failed") }
        }
    }

    /** User-initiated: wipe local conversation history for this subject AND clear the UI. */
    fun clearTranscript(subjectId: String) {
        viewModelScope.launch {
            runCatching {
                sessionLogDao.deleteForSubject(subjectId)
                sessionState.clearTranscript()
                Timber.i("Transcript cleared for subject=%s", subjectId)
            }.onFailure { Timber.w(it, "clearTranscript failed") }
        }
    }
}
