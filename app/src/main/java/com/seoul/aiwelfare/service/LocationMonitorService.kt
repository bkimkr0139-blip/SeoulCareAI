package com.seoul.aiwelfare.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.seoul.aiwelfare.MainActivity
import com.seoul.aiwelfare.R
import com.seoul.aiwelfare.SeoulCareApp
import com.seoul.aiwelfare.data.UserSettings
import com.seoul.aiwelfare.network.AuthManager
import com.seoul.aiwelfare.network.Base44Repository
import com.seoul.aiwelfare.network.dto.LocationPingRequest
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Persistent foreground service that streams the elder's location to Base44 while the
 * [UserSettings.Snapshot.locationConsent] flag is true.
 *
 * Lifecycle:
 *   - Started by either the consent toggle in Settings or [MainActivity] at launch (when consent
 *     was already granted in a previous session).
 *   - Stops itself the moment the consent flag flips back to false (collected via the
 *     UserSettings StateFlow), or when the OS no longer grants FINE_LOCATION.
 *
 * Provider configuration is BALANCED_POWER_ACCURACY at the user-configured interval (default
 * 60s). Each callback fix is forwarded to [Base44Repository.recordLocation]; on network error
 * we drop the ping rather than queuing — for v1 the dashboard is willing to accept gaps. A
 * later iteration can add an offline outbox if guardians complain about missing trace points.
 */
@AndroidEntryPoint
class LocationMonitorService : LifecycleService() {

    @Inject lateinit var userSettings: UserSettings
    @Inject lateinit var repository: Base44Repository
    @Inject lateinit var authManager: AuthManager

    private lateinit var fused: FusedLocationProviderClient

    private var requestedIntervalMs: Long = -1
    private var registered = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            lifecycleScope.launch { uploadFix(loc) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(applicationContext)
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForegroundNotification()

        // Watch the consent + interval settings. If consent ever flips off, self-terminate so
        // we never quietly keep tracking after the elder revokes. If the interval changes
        // mid-session, re-register the LocationCallback at the new cadence.
        lifecycleScope.launch {
            userSettings.state.collectLatest { snap ->
                if (!snap.locationConsent) {
                    Timber.i("LocationMonitorService: consent revoked — stopping")
                    stopRequests()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collectLatest
                }
                val intervalMs = snap.locationIntervalSec.toLong() * 1000L
                if (intervalMs != requestedIntervalMs) {
                    Timber.i("LocationMonitorService: (re)registering at %d ms", intervalMs)
                    startRequests(intervalMs)
                }
            }
        }
        return START_STICKY
    }

    private fun startRequests(intervalMs: Long) {
        if (!hasFineLocation()) {
            Timber.w("LocationMonitorService: FINE_LOCATION missing — cannot start")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        stopRequests()
        val req = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs / 2)
            .setMaxUpdateDelayMillis(intervalMs * 2)
            .build()
        try {
            fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
            registered = true
            requestedIntervalMs = intervalMs
        } catch (sec: SecurityException) {
            Timber.e(sec, "requestLocationUpdates SecurityException")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopRequests() {
        if (registered) {
            runCatching { fused.removeLocationUpdates(callback) }
            registered = false
        }
    }

    private suspend fun uploadFix(loc: Location) {
        val subjectId = authManager.loadSubjectId() ?: run {
            Timber.w("LocationMonitorService: no subjectId — dropping fix")
            return
        }
        val snap = userSettings.state.value
        val req = LocationPingRequest(
            subjectId = subjectId,
            lat = loc.latitude,
            lng = loc.longitude,
            accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else -1f,
            recordedAtMs = System.currentTimeMillis(),
            consentAtMs = snap.locationConsentAtMs,
            source = if (loc.provider == "gps") "gps" else (loc.provider ?: "fused"),
            batteryPct = batteryPct(),
            speedMps = if (loc.hasSpeed()) loc.speed else null
        )
        runCatching { repository.recordLocation(req) }
            .onSuccess { Timber.i("recordLocation OK: %.5f,%.5f acc=%.0fm",
                loc.latitude, loc.longitude, if (loc.hasAccuracy()) loc.accuracy else -1f) }
            .onFailure { t ->
                // Surface the response body for HTTP errors — the default Retrofit message is
                // just "HTTP 500" with no detail, which makes backend debugging impossible.
                val body = (t as? retrofit2.HttpException)
                    ?.response()?.errorBody()?.string()
                if (body != null) {
                    Timber.w("recordLocation failed: HTTP %d body=%s",
                        t.code(), body.take(500))
                } else {
                    Timber.w(t, "recordLocation failed")
                }
            }
    }

    private fun batteryPct(): Int? {
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
        return runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
            .getOrNull()
            ?.takeIf { it in 0..100 }
    }

    private fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun startForegroundNotification() {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, SeoulCareApp.CHANNEL_LOCATION)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("위치 정보 수집 중")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentIntent)
            .build()
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID_LOCATION, notification, fgType)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRequests()
    }

    companion object {
        const val ACTION_START = "com.seoul.aiwelfare.action.START_LOCATION"
        const val ACTION_STOP = "com.seoul.aiwelfare.action.STOP_LOCATION"
        private const val NOTIF_ID_LOCATION = 0xCA12

        fun start(context: Context) {
            val i = Intent(context, LocationMonitorService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            val i = Intent(context, LocationMonitorService::class.java).setAction(ACTION_STOP)
            context.startService(i)
        }
    }
}
