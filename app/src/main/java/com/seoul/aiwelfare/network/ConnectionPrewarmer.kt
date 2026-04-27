package com.seoul.aiwelfare.network

import com.seoul.aiwelfare.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pre-warms the OkHttp connection pool to base44.app by issuing a cheap HEAD request on app start.
 *
 * Why: first HTTPS request incurs DNS (20-80 ms) + TCP handshake (30-60 ms) + TLS handshake
 * (100-250 ms). OkHttp's connection pool keeps this warm for 5 minutes after first use. By
 * warming at app launch, the first real API call (session create) saves ~300 ms.
 *
 * Non-blocking: runs on a fire-and-forget IO coroutine. If it fails, normal requests still work.
 */
@Singleton
class ConnectionPrewarmer @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun prewarm() {
        scope.launch {
            val start = System.currentTimeMillis()
            try {
                val req = Request.Builder()
                    .url("${BuildConfig.BASE44_SERVER_URL}/api/apps/${BuildConfig.BASE44_APP_ID}/entities/User/me")
                    .head()
                    .build()
                okHttpClient.newCall(req).execute().use { resp ->
                    val elapsed = System.currentTimeMillis() - start
                    Timber.i("Connection prewarmed in %d ms (HTTP %d)", elapsed, resp.code)
                }
            } catch (t: Throwable) {
                Timber.w(t, "Connection prewarm failed (benign)")
            }
        }
    }
}
