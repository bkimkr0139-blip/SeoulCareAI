package com.seoul.aiwelfare.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenVoiceTraining: () -> Unit,
    vm: SettingsViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val samples by vm.profileSamples.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("설정", style = MaterialTheme.typography.headlineMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            SectionCard("어르신 정보") {
                OutlinedTextField(
                    value = state.subjectName,
                    onValueChange = vm::setSubjectName,
                    label = { Text("이름") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            SectionCard("보호자 연락처") {
                OutlinedTextField(
                    value = state.guardianName,
                    onValueChange = vm::setGuardianName,
                    label = { Text("이름") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = state.guardianPhone,
                    onValueChange = vm::setGuardianPhone,
                    label = { Text("전화번호") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            SectionCard("음량 (1 ~ 15)") {
                Text("현재: ${state.voiceVolume} / 15", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = state.voiceVolume.toFloat(),
                    onValueChange = { vm.setVoiceVolume(it.toInt()) },
                    valueRange = 1f..15f,
                    steps = 13
                )
            }

            SectionCard("말하기 속도 (70% ~ 130%)") {
                Text("현재: ${state.speechRatePercent}%", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = state.speechRatePercent.toFloat(),
                    onValueChange = { vm.setSpeechRate(it.toInt()) },
                    valueRange = 70f..130f,
                    steps = 5
                )
            }

            SectionCard("개인 음성 학습") {
                val state = if (samples >= 5) "✅ 학습 완료 ($samples 회)"
                            else if (samples > 0) "📊 진행 중 ($samples / 5)"
                            else "❌ 학습 안 됨"
                Text(state, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onOpenVoiceTraining,
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Icon(Icons.Filled.GraphicEq, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (samples > 0) "다시 학습" else "음성 학습 시작",
                            style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(
                        onClick = { vm.resetVoiceProfile() },
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) { Text("초기화", style = MaterialTheme.typography.titleMedium) }
                }
            }

            SectionCard("대화 옵션") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("통화 종료 전 확인", modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    Switch(checked = state.confirmHangUp, onCheckedChange = vm::setConfirmHangUp)
                }
            }

            SectionCard("기록 관리") {
                OutlinedButton(
                    onClick = { vm.clearAllConversationHistory() },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) { Text("모든 대화 기록 삭제", style = MaterialTheme.typography.titleMedium) }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}
