package com.seoul.aiwelfare.network

import com.seoul.aiwelfare.BuildConfig
import com.seoul.aiwelfare.data.model.ConversationSession
import com.seoul.aiwelfare.data.model.ConversationTurn
import com.seoul.aiwelfare.network.dto.DagloSttRequest
import com.seoul.aiwelfare.network.dto.DagloSttResponse
import com.seoul.aiwelfare.network.dto.FillerTtsResponse
import com.seoul.aiwelfare.network.dto.LocationPingRequest
import com.seoul.aiwelfare.network.dto.LocationPingResponse
import com.seoul.aiwelfare.network.dto.ProcessAudioRequest
import com.seoul.aiwelfare.network.dto.ProcessAudioResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-level gateway wrapping [Base44Api] and [SseStreamClient]. Hides appId and
 * exposes app-friendly domain operations.
 */
@Singleton
class Base44Repository @Inject constructor(
    private val api: Base44Api,
    private val sseClient: SseStreamClient
) {
    private val appId = BuildConfig.BASE44_APP_ID

    suspend fun me(): Map<String, Any?> = api.me(appId)

    suspend fun startSession(subjectId: String, subjectName: String? = null): ConversationSession {
        val body = ConversationSession(
            subjectId = subjectId,
            subjectName = subjectName,
            sessionStatus = "active",
            channel = "mobile_web",
            startedAt = Instant.now().toString()
        )
        return api.createSession(appId, body)
    }

    suspend fun endSession(
        sessionId: String,
        subjectId: String,
        reason: String = "user_hangup"
    ): ConversationSession {
        val body = ConversationSession(
            id = sessionId,
            subjectId = subjectId,
            sessionStatus = "ended",
            endedAt = Instant.now().toString(),
            terminationReason = reason
        )
        return api.updateSession(appId, sessionId, body)
    }

    suspend fun logTurn(
        sessionId: String,
        role: String,
        content: String,
        sttLatencyMs: Long? = null,
        llmLatencyMs: Long? = null,
        ttsLatencyMs: Long? = null
    ): ConversationTurn {
        val body = ConversationTurn(
            sessionId = sessionId,
            role = role,
            content = content,
            sttLatencyMs = sttLatencyMs,
            llmLatencyMs = llmLatencyMs,
            ttsLatencyMs = ttsLatencyMs
        )
        return api.createTurn(appId, body)
    }

    suspend fun transcribeAudio(audioBase64: String, mimeType: String = "audio/webm"): DagloSttResponse =
        api.dagloStreamingStt(appId, DagloSttRequest(audioBase64, mimeType))

    suspend fun processAudio(sessionId: String, userInput: String): ProcessAudioResponse =
        api.processAudio(appId, ProcessAudioRequest(sessionId, userInput))

    suspend fun loadFillers(): FillerTtsResponse =
        api.generateFillerTts(appId)

    /** Forward a single GPS fix to the backend `recordLocation` function. The backend persists
     *  it as a LocationPing entity so the guardian dashboard map can render the elder's
     *  current position and movement trace. Failures are surfaced to the caller (the location
     *  service) which can choose to drop or retry — we don't shadow them here. */
    suspend fun recordLocation(req: LocationPingRequest): LocationPingResponse =
        api.recordLocation(appId, req)

    /** Generate a single TTS audio clip for the given text — used to pre-bake filler audio with
     *  the same voice as the AI response. Tries dagloTTS first (known working on this backend),
     *  falls back to ttsGenerate. */
    suspend fun generateTts(text: String): String? {
        // Try dagloTTS first — it's the engine used by processAudio's sentence audio, so the
        // voice matches perfectly.
        runCatching {
            val res = api.dagloTts(appId, com.seoul.aiwelfare.network.dto.TtsGenerateRequest(text))
            if (res.audioUrl.isNotBlank()) return res.audioUrl
        }.onFailure { Timber.w(it, "dagloTts failed for '%s'", text.take(20)) }

        // Fallback to ttsGenerate with map parsing (varying response field names)
        return runCatching {
            val res = api.ttsGenerate(appId, com.seoul.aiwelfare.network.dto.TtsGenerateRequest(text))
            val url = res["audio_url"] as? String
                ?: res["audioUrl"] as? String
                ?: res["audio"] as? String
                ?: res["audio_base64"] as? String
                ?: res["audioBase64"] as? String
            if (url == null) Timber.w("ttsGenerate '%s': keys=%s", text.take(20), res.keys)
            url
        }.getOrElse {
            Timber.w(it, "ttsGenerate failed for '%s'", text.take(20))
            null
        }
    }

    /**
     * Primary streaming call — emits [SseStreamClient.SseEvent]s as they arrive.
     * Falls back to [processAudio] (single-shot JSON) if the stream endpoint returns failure.
     */
    fun streamOrFallback(sessionId: String, userInput: String): Flow<SseStreamClient.SseEvent> = flow {
        val events = mutableListOf<SseStreamClient.SseEvent>()
        var sawFailure = false
        sseClient.stream(sessionId, userInput).collect { evt ->
            if (evt is SseStreamClient.SseEvent.Failure) sawFailure = true
            events += evt
        }
        if (sawFailure && events.none { it is SseStreamClient.SseEvent.Sentence }) {
            Timber.w("SSE failed, falling back to processAudio for session=%s", sessionId)
            val res = processAudio(sessionId, userInput)
            emit(
                SseStreamClient.SseEvent.Meta(
                    mapOf(
                        "ai_response" to res.aiResponse,
                        "termination_detected" to res.terminationDetected,
                        "is_risk" to res.isRisk,
                        "should_end_call" to res.shouldEndCall,
                        "memory_facts_used" to res.memoryFactsUsed,
                        "detected_topic" to res.detectedTopic,
                        "llm_latency_ms" to res.llmLatencyMs,
                        "tts_latency_ms" to res.ttsLatencyMs
                    )
                )
            )
            res.sentences.forEach { s ->
                emit(SseStreamClient.SseEvent.Sentence(s.index, s.text, s.audioUrl))
            }
            emit(SseStreamClient.SseEvent.Done(mapOf("fallback" to true)))
        } else {
            events.forEach { emit(it) }
        }
    }.flowOn(Dispatchers.IO)
}
