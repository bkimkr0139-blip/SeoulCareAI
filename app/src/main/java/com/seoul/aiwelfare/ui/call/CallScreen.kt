package com.seoul.aiwelfare.ui.call

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.seoul.aiwelfare.data.CallSessionState

@Composable
fun CallScreen(
    subjectId: String,
    subjectName: String,
    onEnded: () -> Unit,
    onHangUp: () -> Unit,
    vm: CallViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(subjectId) {
        vm.restoreRecentTranscript(subjectId)
    }

    // Track whether *this* call session has actually started — so we don't react to a stale
    // Ended phase left over in the singleton CallSessionState from a previous call. Without
    // this guard, opening CallScreen would immediately popBackStack because phase==Ended,
    // forcing the user to tap "통화 시작" twice.
    var hasStarted by remember { mutableStateOf(false) }
    LaunchedEffect(state.phase) {
        if (state.phase == CallSessionState.Phase.Connecting ||
            state.phase == CallSessionState.Phase.Listening ||
            state.phase == CallSessionState.Phase.Recognizing ||
            state.phase == CallSessionState.Phase.Speaking) {
            hasStarted = true
        }
        if (hasStarted && state.phase == CallSessionState.Phase.Ended) onEnded()
    }

    LaunchedEffect(state.transcript.size) {
        if (state.transcript.isNotEmpty()) listState.animateScrollToItem(state.transcript.size - 1)
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusChip(state)
                if (state.transcript.isNotEmpty()) {
                    TextButton(onClick = { vm.clearTranscript(subjectId) }) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("기록 삭제", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Live transcript list (user + AI turns)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.transcript) { item -> TurnBubble(item) }
                if (state.partialTranscript.isNotBlank()) {
                    item { PartialBubble(state.partialTranscript) }
                }
                if (state.currentAiText.isNotBlank()) {
                    item { AiLiveBubble(state.currentAiText) }
                }
            }

            // Metadata row (memory + topic)
            MetaRow(state)

            state.error?.let { err ->
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = onHangUp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Filled.CallEnd, contentDescription = null, modifier = Modifier.size(40.dp))
                Spacer(Modifier.width(12.dp))
                Text("통화 종료", style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

@Composable
private fun StatusChip(state: CallSessionState.UiState) {
    val (label, emoji) = when (state.phase) {
        CallSessionState.Phase.Idle -> "" to ""
        CallSessionState.Phase.Connecting -> "연결 중" to "📞"
        CallSessionState.Phase.Listening -> "말씀해 주세요" to "🎤"
        CallSessionState.Phase.Recognizing -> "듣고 있어요" to "👂"
        CallSessionState.Phase.Thinking -> "생각 중" to "💭"
        CallSessionState.Phase.Speaking -> "답변 중" to "🔊"
        CallSessionState.Phase.Ended -> "통화 종료" to "👋"
        CallSessionState.Phase.Error -> "오류" to "⚠️"
    }
    if (label.isNotEmpty()) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.padding(vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("$emoji $label", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun TurnBubble(item: CallSessionState.TurnItem) {
    val isUser = item.role == "user"
    val align = if (isUser) Alignment.End else Alignment.Start
    val bg = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer
    val fg = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Surface(
            color = bg,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(fraction = 0.9f)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = if (isUser) "어르신" else "AI",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = fg.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(4.dp))
                Text(item.text, style = MaterialTheme.typography.bodyLarge, color = fg)
            }
        }
    }
}

@Composable
private fun PartialBubble(text: String) {
    // In-progress user utterance rendering (shown while VAD is accumulating speech)
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Surface(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(fraction = 0.9f)
        ) {
            Text(
                text = "… $text",
                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Composable
private fun AiLiveBubble(text: String) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(fraction = 0.9f)
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("AI (재생 중…)", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.height(4.dp))
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun MetaRow(state: CallSessionState.UiState) {
    if (state.memoryFactsUsed == 0 && state.detectedTopic.isNullOrBlank() && !state.isRisk) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (state.memoryFactsUsed > 0) AssistChip(onClick = {}, label = { Text("기억 ${state.memoryFactsUsed}") })
        state.detectedTopic?.takeIf { it.isNotBlank() }?.let {
            AssistChip(onClick = {}, label = { Text("주제: $it") })
        }
        if (state.isRisk) AssistChip(
            onClick = {},
            label = { Text("⚠️ 주의", color = MaterialTheme.colorScheme.error) }
        )
    }
}
