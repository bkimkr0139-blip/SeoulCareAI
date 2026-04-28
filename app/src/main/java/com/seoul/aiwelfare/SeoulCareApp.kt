package com.seoul.aiwelfare

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.seoul.aiwelfare.network.AuthManager
import com.seoul.aiwelfare.network.ConnectionPrewarmer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import timber.log.Timber

@HiltAndroidApp
class SeoulCareApp : Application() {

    @Inject lateinit var authManager: AuthManager
    @Inject lateinit var connectionPrewarmer: ConnectionPrewarmer

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        createNotificationChannels()
        seedDebugTokenIfNeeded()
        // Reconcile stored subject_id with the build's canonical ID on EVERY launch, so a
        // build-constant change automatically migrates existing installs (the older "demo-
        // subject" value would otherwise persist in EncryptedSharedPreferences and the
        // backend would reject every request).
        authManager.setSubjectId(BuildConfig.SUBJECT_ID)
        // Warm HTTPS connection pool so the first session-create saves ~300 ms on TLS setup.
        connectionPrewarmer.prewarm()
    }

    private fun seedDebugTokenIfNeeded() {
        if (!BuildConfig.DEBUG) return
        if (BuildConfig.DEBUG_BEARER_TOKEN.isBlank()) return
        if (authManager.loadToken() != null) return
        authManager.saveToken(BuildConfig.DEBUG_BEARER_TOKEN, subjectId = BuildConfig.SUBJECT_ID)
        Timber.i("Debug bearer token seeded from BuildConfig with subjectId=%s", BuildConfig.SUBJECT_ID)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val callChannel = NotificationChannel(
            CHANNEL_CALL,
            getString(R.string.notif_channel_call),
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = getString(R.string.notif_channel_call_desc) }
        nm.createNotificationChannel(callChannel)

        // Quiet, persistent channel for the location-monitor foreground notification. Kept at
        // MIN importance so the elder doesn't see it as a normal heads-up notification — it's
        // there only to satisfy the OS foreground-service contract while location is collected.
        val locChannel = NotificationChannel(
            CHANNEL_LOCATION,
            "위치 모니터링",
            NotificationManager.IMPORTANCE_MIN
        ).apply { description = "위치 정보 수집 동의 시 백그라운드에서 위치를 갱신합니다" }
        nm.createNotificationChannel(locChannel)
    }

    companion object {
        const val CHANNEL_CALL = "ch_call"
        const val CHANNEL_LOCATION = "ch_location"
    }
}
