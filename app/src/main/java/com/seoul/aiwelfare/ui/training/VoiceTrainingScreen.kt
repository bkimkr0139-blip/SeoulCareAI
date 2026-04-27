package com.seoul.aiwelfare.ui.training

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NavigateNext
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun VoiceTrainingScreen(
    onBack: () -> Unit,
    vm: VoiceTrainingViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val total = vm.phrases.size
    val currentPhrase = vm.phrases.getOrNull(state.currentIndex.coerceAtMost(total - 1)) ?: ""

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("음성 학습", style = MaterialTheme.typography.headlineMedium) },
                navigationIcon = {
                    IconButton(onClick = { vm.stopRecording(); onBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "뒤로")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LinearProgressIndicator(
                progress = { (state.currentIndex.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(8.dp)
            )
            Text(
                "${state.currentIndex.coerceAtMost(total)} / $total 완료",
                style = MaterialTheme.typography.titleLarge
            )

            if (state.phase != VoiceTrainingViewModel.Phase.Done) {
                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("이 문장을 읽어주세요", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            currentPhrase,
                            style = MaterialTheme.typography.headlineMedium,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("🎉", style = MaterialTheme.typography.displayLarge)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "음성 학습 완료!",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "AI가 이제 어르신 목소리를 더 정확하게 알아들을 수 있어요.",
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            if (state.message.isNotBlank()) {
                Text(state.message, style = MaterialTheme.typography.titleMedium)
            }

            when (state.phase) {
                VoiceTrainingViewModel.Phase.Idle, VoiceTrainingViewModel.Phase.Captured, VoiceTrainingViewModel.Phase.Error -> {
                    Button(
                        onClick = vm::startRecording,
                        modifier = Modifier.fillMaxWidth().height(80.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (state.currentIndex == 0) "녹음 시작" else "다음 녹음",
                            style = MaterialTheme.typography.headlineMedium
                        )
                    }
                }
                VoiceTrainingViewModel.Phase.Listening -> {
                    Button(
                        onClick = vm::stopRecording,
                        modifier = Modifier.fillMaxWidth().height(80.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text("녹음 중단", style = MaterialTheme.typography.headlineMedium)
                    }
                }
                VoiceTrainingViewModel.Phase.Saving -> {
                    CircularProgressIndicator()
                }
                VoiceTrainingViewModel.Phase.Done -> {
                    Button(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth().height(80.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Filled.NavigateNext, contentDescription = null, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("완료", style = MaterialTheme.typography.headlineMedium)
                    }
                }
            }
        }
    }
}
