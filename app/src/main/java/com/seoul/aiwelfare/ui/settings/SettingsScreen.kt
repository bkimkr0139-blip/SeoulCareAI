package com.seoul.aiwelfare.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

            LocationConsentCard(
                consent = state.locationConsent,
                consentAtMs = state.locationConsentAtMs,
                intervalSec = state.locationIntervalSec,
                onConsentChange = vm::setLocationConsent,
                onIntervalChange = vm::setLocationIntervalSec
            )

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

/**
 * Two-step permission flow:
 *   1. User flips the consent switch on  → request FINE_LOCATION (foreground).
 *   2. Once granted (Android 10+), request BACKGROUND_LOCATION via a follow-up dialog so the
 *      monitor service can keep running when the screen is off / app is backgrounded.
 *
 * If the user denies foreground location, the consent flag is reverted and an explainer
 * appears. Background-only denial leaves consent ON but logs the limitation.
 */
@Composable
private fun LocationConsentCard(
    consent: Boolean,
    consentAtMs: Long,
    intervalSec: Int,
    onConsentChange: (Boolean) -> Unit,
    onIntervalChange: (Int) -> Unit
) {
    val ctx = LocalContext.current
    var showRationale by remember { mutableStateOf(false) }
    var showDeniedNotice by remember { mutableStateOf(false) }

    val backgroundLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> /* either way, foreground tracking is on already */ }

    val foregroundLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val fineGranted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            onConsentChange(true)
            // Step 2: ask for background location AFTER foreground granted (OS requirement).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        } else {
            showDeniedNotice = true
        }
    }

    SectionCard("위치 정보 수집") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.LocationOn,
                contentDescription = null,
                tint = if (consent) MaterialTheme.colorScheme.primary
                       else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (consent) "수집 동의함" else "수집 동의 안함",
                    style = MaterialTheme.typography.titleLarge
                )
                if (consent && consentAtMs > 0L) {
                    Text(
                        "동의일시: " + formatTimestamp(consentAtMs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Switch(
                checked = consent,
                onCheckedChange = { wantOn ->
                    if (wantOn) showRationale = true   // explain BEFORE the OS prompt
                    else onConsentChange(false)
                }
            )
        }

        if (consent) {
            Spacer(Modifier.height(16.dp))
            Text("위치 갱신 주기: ${intervalSec}초", style = MaterialTheme.typography.titleMedium)
            Slider(
                value = intervalSec.toFloat(),
                onValueChange = { onIntervalChange(it.toInt()) },
                valueRange = 30f..600f,
                steps = 18
            )
            Text(
                "짧게 설정하면 동선이 더 정확해지고, 길게 설정하면 배터리가 오래 갑니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showRationale) {
        AlertDialog(
            onDismissRequest = { showRationale = false },
            title = { Text("위치 정보 수집 안내") },
            text = {
                Text(
                    "안전 확인을 위해 어르신의 위치를 ${intervalSec}초마다 기록하고 보호자 화면에 " +
                    "현재 위치와 이동 동선으로 표시합니다. 동의하시면 다음 화면에서 위치 권한을 " +
                    "허용해 주세요. 언제든지 이 설정에서 동의를 취소할 수 있습니다."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRationale = false
                    foregroundLauncher.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ))
                }) { Text("동의하고 권한 허용") }
            },
            dismissButton = {
                TextButton(onClick = { showRationale = false }) { Text("취소") }
            }
        )
    }

    if (showDeniedNotice) {
        AlertDialog(
            onDismissRequest = { showDeniedNotice = false },
            title = { Text("위치 권한 필요") },
            text = { Text("위치 권한을 허용해 주셔야 위치 모니터링을 사용할 수 있습니다. " +
                "안드로이드 시스템 설정에서 권한을 허용해 주세요.") },
            confirmButton = {
                TextButton(onClick = { showDeniedNotice = false }) { Text("확인") }
            }
        )
    }
}

private fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return ""
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA)
    return fmt.format(Date(ms))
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
