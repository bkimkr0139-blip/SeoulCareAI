package com.seoul.aiwelfare.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import timber.log.Timber

/**
 * Placeholder FCM listener. In production, extend FirebaseMessagingService and
 * parse the IoT event payload to auto-start [CallService].
 *
 * Enabling Firebase requires:
 *   - adding google-services.json
 *   - uncommenting firebase deps in app/build.gradle.kts
 *   - extending FirebaseMessagingService instead of Service
 *
 * Expected FCM payload:
 *   { "event_type": "inactivity_alert", "subject_id": "...", "auto_start_call": true }
 */
class IoTListenerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Timber.d("IoTListenerService started (FCM integration pending)")
        return START_NOT_STICKY
    }
}
