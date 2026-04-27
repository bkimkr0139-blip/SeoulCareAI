package com.seoul.aiwelfare.network

import com.seoul.aiwelfare.BuildConfig
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SSE streaming client for processAudioStream.
 *
 * Event types:
 *   - "meta"     → { ai_response, termination_detected, is_risk, ... }
 *   - "sentence" → { index, text, audio_url (base64 data URI) }
 *   - "done"     → { total_duration_ms }
 *   - "error"    → { message }
 *
 * The current SeoulCare AI backend exposes the non-streaming `processAudio` — this client
 * targets `processAudioStream` if deployed. See Base44Repository for the auto-fallback.
 */
@Singleton
class SseStreamClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val authManager: AuthManager,
    moshi: Moshi
) {
    private val mapAdapter: JsonAdapter<Map<String, Any?>> =
        moshi.adapter(Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java))

    sealed class SseEvent {
        data class Meta(val data: Map<String, Any?>) : SseEvent()
        data class Sentence(val index: Int, val text: String, val audioUrl: String?) : SseEvent()
        data class Done(val payload: Map<String, Any?>) : SseEvent()
        data class Failure(val message: String) : SseEvent()
    }

    fun stream(sessionId: String, userInput: String): Flow<SseEvent> = callbackFlow {
        val token = authManager.loadToken()
        val url = "${BuildConfig.BASE44_SERVER_URL}/api/apps/${BuildConfig.BASE44_APP_ID}/functions/processAudioStream"
        val bodyJson = """{"session_id":"$sessionId","user_input":${escape(userInput)}}"""

        val request = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .apply { if (token != null) addHeader("Authorization", "Bearer $token") }
            .addHeader("X-App-Id", BuildConfig.BASE44_APP_ID)
            .addHeader("Accept", "text/event-stream")
            .build()

        val source: EventSource = EventSources.createFactory(okHttpClient).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    val parsed = runCatching { mapAdapter.fromJson(data) }.getOrNull().orEmpty()
                    when (type) {
                        "meta" -> trySend(SseEvent.Meta(parsed))
                        "sentence" -> trySend(
                            SseEvent.Sentence(
                                index = (parsed["index"] as? Number)?.toInt() ?: 0,
                                text = parsed["text"] as? String ?: "",
                                audioUrl = parsed["audio_url"] as? String
                            )
                        )
                        "done" -> {
                            trySend(SseEvent.Done(parsed))
                            close()
                        }
                        "error" -> {
                            trySend(SseEvent.Failure(parsed["message"] as? String ?: "unknown"))
                            close()
                        }
                        else -> Timber.w("Unknown SSE type=%s data=%s", type, data)
                    }
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
                    trySend(SseEvent.Failure(t?.message ?: "SSE failure (HTTP ${response?.code})"))
                    close(t)
                }

                override fun onClosed(eventSource: EventSource) {
                    close()
                }
            }
        )

        awaitClose { source.cancel() }
    }

    private fun escape(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
