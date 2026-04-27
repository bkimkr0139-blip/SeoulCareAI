package com.seoul.aiwelfare

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.seoul.aiwelfare.service.CallService
import com.seoul.aiwelfare.ui.call.CallScreen
import com.seoul.aiwelfare.ui.home.HomeScreen
import com.seoul.aiwelfare.ui.settings.SettingsScreen
import com.seoul.aiwelfare.ui.training.VoiceTrainingScreen
import com.seoul.aiwelfare.ui.theme.SeoulCareTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SeoulCareTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppRoot()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot() {
    val nav = rememberNavController()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* results handled passively — UI reacts on next attempt */ }

    LaunchedEffect(Unit) {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS
            )
        )
    }

    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onStartCall = { nav.navigate("call/demo-subject/어르신") },
                onEmergency = { /* TODO: emergency flow */ },
                onSettings = { nav.navigate("settings") }
            )
        }
        composable(
            "call/{subjectId}/{subjectName}",
            arguments = listOf(
                navArgument("subjectId") { type = NavType.StringType },
                navArgument("subjectName") { type = NavType.StringType }
            )
        ) { entry ->
            val context = androidx.compose.ui.platform.LocalContext.current
            val subjectId = entry.arguments?.getString("subjectId").orEmpty()
            val subjectName = entry.arguments?.getString("subjectName").orEmpty()

            // Use entry as the LaunchedEffect key — every fresh navigation creates a new
            // NavBackStackEntry, so this fires once per call. Without this, a same-route
            // re-navigation (after popBackStack) wouldn't re-trigger startForegroundService.
            LaunchedEffect(entry) {
                val svc = Intent(context, CallService::class.java).apply {
                    action = CallService.ACTION_START
                    putExtra(CallService.EXTRA_SUBJECT_ID, subjectId)
                    putExtra(CallService.EXTRA_SUBJECT_NAME, subjectName)
                }
                context.startForegroundService(svc)
            }

            CallScreen(
                subjectId = subjectId,
                subjectName = subjectName,
                onHangUp = {
                    context.startService(
                        Intent(context, CallService::class.java).apply {
                            action = CallService.ACTION_STOP
                        }
                    )
                },
                onEnded = { nav.popBackStack() }
            )
        }
        composable("settings") {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onOpenVoiceTraining = { nav.navigate("voiceTraining") }
            )
        }
        composable("voiceTraining") {
            VoiceTrainingScreen(onBack = { nav.popBackStack() })
        }
    }
}
