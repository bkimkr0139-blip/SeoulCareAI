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
        // Warm HTTPS connection pool so the first session-create saves ~300 ms on TLS setup.
        connectionPrewarmer.prewarm()
    }

    private fun seedDebugTokenIfNeeded() {
        if (!BuildConfig.DEBUG) return
        if (BuildConfig.DEBUG_BEARER_TOKEN.isBlank()) return
        if (authManager.loadToken() != null) return
        authManager.saveToken(BuildConfig.DEBUG_BEARER_TOKEN, subjectId = "demo-subject")
        Timber.i("Debug bearer token seeded from BuildConfig")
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
    }

    companion object {
        const val CHANNEL_CALL = "ch_call"
    }
}
