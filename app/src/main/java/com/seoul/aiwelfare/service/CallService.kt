package com.seoul.aiwelfare.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.seoul.aiwelfare.MainActivity
import com.seoul.aiwelfare.R
import com.seoul.aiwelfare.SeoulCareApp
import com.seoul.aiwelfare.audio.AudioRecorder
import com.seoul.aiwelfare.audio.BargeInController
import com.seoul.aiwelfare.audio.FillerAudioCache
import com.seoul.aiwelfare.audio.SttClient
import com.seoul.aiwelfare.audio.TtsPlayer
import com.seoul.aiwelfare.audio.UserVoiceProfile
import com.seoul.aiwelfare.audio.VadDetector
import com.seoul.aiwelfare.data.CallSessionState
import com.seoul.aiwelfare.data.UserSettings
import com.seoul.aiwelfare.data.local.SessionLogDao
import com.seoul.aiwelfare.data.local.SessionLogEntity
import com.seoul.aiwelfare.network.Base44Repository
import com.seoul.aiwelfare.network.SseStreamClient
import com.seoul.aiwelfare.network.WeatherContextService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Foreground service running the full voice conversation loop:
 *   1. Foreground notification + mic capture (16 kHz PCM)
 *   2. VAD → utterance detection
 *   3. STT (Daglo via Base44) → transcript
 *   4. Filler TTS played immediately (covers 3~5s LLM latency)
 *   5. processAudio → AI sentences + base64 audio
 *   6. TTS playback (ExoPlayer, main thread)
 *   7. Barge-in: new user speech during TTS stops playback and starts fresh utterance
 *   8. Termination: `should_end_call` flag triggers auto hang-up
 *
 * Writes to [CallSessionState] so the UI shows live transcript / AI text / phase labels.
 */
@AndroidEntryPoint
class CallService : LifecycleService() {

    @Inject lateinit var recorder: AudioRecorder
    @Inject lateinit var vad: VadDetector
    @Inject lateinit var stt: SttClient
    @Inject lateinit var tts: TtsPlayer
    @Inject lateinit var bargeIn: BargeInController
    @Inject lateinit var repository: Base44Repository
    @Inject lateinit var sessionState: CallSessionState
    @Inject lateinit var voiceProfile: UserVoiceProfile
    @Inject lateinit var fillerAudio: FillerAudioCache
    @Inject lateinit var sessionLogDao: SessionLogDao
    @Inject lateinit var userSettings: UserSettings
    @Inject lateinit var weatherContext: WeatherContextService

    private var sessionId: String? = null
    private var subjectId: String? = null
    private var subjectName: String? = null
    private var captureJob: Job? = null
    private var currentTurnJob: Job? = null
    private var idleWatchdogJob: Job? = null
    private var fillerCache: Map<String, String> = emptyMap()  // type -> audio_url
    // True when a filler is playing and no real AI sentence has been enqueued yet on this turn.
    // Barge-in is suppressed during this window so the user's trailing speech doesn't cancel
    // the coroutine that's still running STT / processAudio for their current utterance.
    @Volatile private var fillerPhaseActive = false
    // Per-call flag: false until the first user-detected utterance triggers the pre-baked
    // greeting. Subsequent utterances flow through the normal STT/LLM pipeline. Resets in
    // startCall() so each new call greets again.
    @Volatile private var firstGreetingFired = false

    /** Idle-watchdog state machine. After [firstGreetingFired] becomes true, the watchdog
     *  measures the gap from the latest of (user speech, TTS end). 10s → wellness check;
     *  another 10s of silence after wellness → goodbye + auto hangup. */
    private enum class IdleStage { Active, AwaitingResponse, ShuttingDown }
    @Volatile private var idleStage = IdleStage.Active
    @Volatile private var lastUserActivityMs = 0L

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                subjectId = intent.getStringExtra(EXTRA_SUBJECT_ID)
                subjectName = intent.getStringExtra(EXTRA_SUBJECT_NAME)
                startForegroundNotification()
                startCall()
            }
            ACTION_STOP -> stopCall("user_hangup")
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, SeoulCareApp.CHANNEL_CALL)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_call_ongoing))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .build()
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID_CALL, notification, fgType)
    }

    private fun startCall() {
        val sid = subjectId ?: run {
            Timber.e("Cannot start call: subjectId missing")
            sessionState.setError("대상자 정보가 없습니다")
            stopSelf()
            return
        }
        // Defensive reset — handles re-entry from a previous call that's still winding down.
        // Without this, captureJob from prior call kept the mic, causing the second call to
        // never get past "연결 중...".
        captureJob?.cancel()
        captureJob = null
        currentTurnJob?.cancel()
        currentTurnJob = null
        idleWatchdogJob?.cancel()
        idleWatchdogJob = null
        sessionId = null
        fillerPhaseActive = false
        firstGreetingFired = false
        idleStage = IdleStage.Active
        lastUserActivityMs = System.currentTimeMillis()

        // Wipe Singleton TtsPlayer state from any previous call. Prior call's _lastStoppedAt
        // could still be < 2s old when the user's first new utterance arrives, which would
        // hit the echo-window voice-profile reject path and silently drop the first word.
        tts.resetState()
        sessionState.reset()
        sessionState.setPhase(CallSessionState.Phase.Connecting)

        // Audio routing FIRST — before any TTS / mic operations so the platform AEC pairs
        // mic input with TTS output from the very first frame. Previously this lived inside
        // TtsPlayer's lazy init, which fired only on the first enqueueSentence — causing the
        // FIRST utterance / FIRST AI response of a call to play silently or get echo-loop.
        val am = applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        am.isSpeakerphoneOn = true
        tts.applyVoiceCallVolume(userSettings.state.value.voiceVolume)
        Timber.i("Audio routing armed: IN_COMMUNICATION + speakerphone, vol=%d",
            userSettings.state.value.voiceVolume)
        captureJob = lifecycleScope.launch {
            try {
                // Pre-generate filler audio using the same backend TTS voice as the AI response.
                // Runs in parallel with session creation. After this, fillers play via the same
                // ExoPlayer path so echo suppression + voice tone are unified.
                launch { fillerAudio.prepare() }
                val session = repository.startSession(sid, subjectName)
                sessionId = session.id
                Timber.i("Session started: %s", sessionId)
                sessionState.setPhase(CallSessionState.Phase.Listening)
                startIdleWatchdog()
                captureLoop()
            } catch (t: Throwable) {
                Timber.e(t, "Failed to start session")
                sessionState.setError(t.message ?: "세션 시작 실패")
                stopSelf()
            }
        }
    }

    private suspend fun playFiller() {
        fillerPhaseActive = true
        fillerAudio.playRandom()
    }

    private suspend fun captureLoop() {
        val utteranceBuffer = ArrayDeque<ByteArray>()
        var speakingDetected = false
        var processing = false
        var chunkIndex = 0

        // No mid-TTS barge-in — that was causing false positives from echo. Instead, we BUFFER
        // mic chunks during TTS. When TTS ends, we analyze the buffer and if the user spoke,
        // dispatch it as the next turn. Result: AI never cuts off mid-sentence, and user's
        // speech during TTS is not lost — it becomes the next turn automatically.
        val bufferedDuringTts = ArrayDeque<ByteArray>()
        var wasTtsActive = false
        val CHUNK_MS = 500L

        recorder.record()
            .catch { Timber.e(it, "recording flow failed") }
            .collect { chunk ->
                chunkIndex++
                val state = vad.analyze(chunk)
                val rms = computeRms(chunk)

                if (chunkIndex % 10 == 0) {
                    Timber.d("audio chunk #%d rms=%.0f speech=%s silence=%dms processing=%s tts=%s buffered=%d",
                        chunkIndex, rms, state.isSpeech, state.silenceMs, processing,
                        tts.isSpeaking.value, bufferedDuringTts.size)
                }

                // ----------- TTS active: BUFFER mic audio, no barge-in -----------
                val ttsActive = tts.isSpeaking.value
                if (ttsActive && !wasTtsActive) {
                    bufferedDuringTts.clear()   // fresh buffer for this TTS episode
                }
                if (!ttsActive && wasTtsActive && bufferedDuringTts.isNotEmpty()) {
                    // TTS just ended — check if user spoke during it. If so, process as next turn.
                    val captured = bufferedDuringTts.fold(ByteArray(0)) { acc, c -> acc + c }
                    bufferedDuringTts.clear()
                    if (hasSpeechEnergy(captured) && !processing) {
                        Timber.i("User spoke during TTS: %d bytes — dispatching as next turn", captured.size)
                        processing = true
                        currentTurnJob = lifecycleScope.launch {
                            try {
                                playFiller()
                                handleUtterance(captured)
                            } catch (t: Throwable) {
                                Timber.e(t, "post-TTS turn failed")
                            } finally {
                                processing = false
                                currentTurnJob = null
                            }
                        }
                    }
                }
                wasTtsActive = ttsActive

                if (ttsActive) {
                    // Buffer audio chunks with RMS high enough to plausibly be user speech.
                    // With USAGE_VOICE_COMMUNICATION audio output + VOICE_COMMUNICATION mic input,
                    // Android's AEC aggressively cancels TTS echo — real speech survives above 1500.
                    if (rms >= 1500.0) {
                        bufferedDuringTts.addLast(chunk)
                        while (bufferedDuringTts.size > 40) bufferedDuringTts.removeFirst()  // cap ~20s
                    }
                    return@collect
                }

                // ----------- TTS idle: short 700ms cooldown for echo tail -----------
                if (tts.isActiveOrCoolingDown(cooldownMs = 700L)) {
                    utteranceBuffer.clear()
                    speakingDetected = false
                    vad.reset()
                    return@collect
                }

                if (processing) {
                    // While previous turn is still processing (slow network etc.), allow user
                    // to abort it by speaking strongly again — otherwise they're stuck waiting.
                    if (rms >= 1500.0) {
                        // User trying to talk again — preempt the stuck turn.
                        Timber.i("User started new utterance while prior turn stuck (rms=%.0f) — preempting", rms)
                        currentTurnJob?.cancel()
                        currentTurnJob = null
                        processing = false
                        utteranceBuffer.clear()
                        speakingDetected = true
                        utteranceBuffer.addLast(chunk)
                        vad.reset()
                    }
                    return@collect
                }

                if (state.isSpeech) {
                    if (!speakingDetected) {
                        sessionState.setPhase(CallSessionState.Phase.Recognizing)
                        // User just started talking — reset the idle watchdog so a wellness
                        // check / hangup doesn't fire while we're processing this utterance.
                        lastUserActivityMs = System.currentTimeMillis()
                        idleStage = IdleStage.Active
                    }
                    speakingDetected = true
                    utteranceBuffer.addLast(chunk)
                }

                if (state.endOfUtterance && speakingDetected) {
                    val fullPcm = utteranceBuffer.fold(ByteArray(0)) { acc, c -> acc + c }
                    utteranceBuffer.clear()
                    speakingDetected = false
                    vad.reset()

                    // Reject too-short captures (<500ms ≈ 16000 bytes). Anything shorter than
                    // a single chunk is essentially impossible for STT to transcribe. We allow
                    // 1-chunk captures since "여보세요" / "안녕" greetings are about 0.5-0.8s.
                    val MIN_UTTERANCE_BYTES = 16_000
                    if (fullPcm.size < MIN_UTTERANCE_BYTES) {
                        Timber.i("Utterance dropped: %d bytes (< %d, likely noise)",
                            fullPcm.size, MIN_UTTERANCE_BYTES)
                        return@collect
                    }

                    Timber.i("Utterance captured: %d bytes — dispatching", fullPcm.size)
                    processing = true
                    currentTurnJob = lifecycleScope.launch {
                        try {
                            // Mark "first turn happened" for the idle-watchdog gate. We no longer
                            // play a pre-baked greeting on the first turn — the user requires the
                            // greeting to come in the AI counselor's voice, which only the LLM's
                            // own response (via processAudio) provides. Pre-baked greetings via
                            // dagloTts/AndroidTTS sounded like a different speaker. Tradeoff: the
                            // first response now waits ~3-8s for STT+LLM, but voices are unified.
                            firstGreetingFired = true
                            delay(400)
                            playFiller()
                            handleUtterance(fullPcm)
                        } catch (t: kotlinx.coroutines.CancellationException) {
                            Timber.i("Turn cancelled (likely barge-in)")
                            throw t
                        } catch (t: Throwable) {
                            Timber.e(t, "handleUtterance failed")
                            sessionState.setError(t.message)
                        } finally {
                            processing = false
                            currentTurnJob = null
                        }
                    }
                }
            }
    }

    private fun computeRms(pcm: ByteArray): Double {
        if (pcm.size < 2) return 0.0
        var sumSq = 0.0; var n = 0; var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val signed = if (sample > 32767) sample - 65536 else sample
            sumSq += (signed * signed).toDouble(); n++; i += 2
        }
        return if (n == 0) 0.0 else kotlin.math.sqrt(sumSq / n)
    }

    /** Quick check: does this PCM chunk contain real user speech worth transcribing? */
    private fun hasSpeechEnergy(pcm: ByteArray): Boolean {
        if (pcm.size < 16_000) return false  // need at least 0.5s
        val rms = computeRms(pcm)
        return rms >= 500.0  // conservative floor for STT to have something to transcribe
    }

    /**
     * Build a context-enriched input by prepending real-world facts. Always includes current
     * Korean time/date. Adds weather only when the transcript mentions weather-related terms
     * (avoids unnecessary network calls every turn).
     */
    private suspend fun enrichWithContext(transcript: String): String {
        val timeKeywords = listOf("시간", "몇시", "지금", "오늘", "내일", "어제", "요일",
            "오전", "오후", "아침", "저녁", "밤")
        val mentionsWeather = WeatherContextService.mentionsWeather(transcript)
        val mentionsTime = timeKeywords.any { transcript.contains(it) }

        if (!mentionsWeather && !mentionsTime) return transcript  // pass through unchanged

        val parts = mutableListOf(weatherContext.localTimeContext())
        if (mentionsWeather) {
            weatherContext.currentWeather()?.let { parts += "서울 날씨: $it" }
        }
        val context = parts.joinToString(", ")
        val enriched = "[$context] $transcript"
        Timber.i("Enriched input: %s", enriched.take(120))
        return enriched
    }

    private suspend fun handleUtterance(pcm: ByteArray) {
        val sid = sessionId ?: return

        // Voice profile filter — applied to EVERY utterance once the profile is trained, so
        // ambient noise / TV / TTS echo tail / other speakers can't slip into STT and trigger
        // a bogus "엉뚱한 대답". Within the 2s post-TTS echo window, use the stricter sigma
        // since echo tail tends to barely cross the loose threshold.
        //
        // Untrained → matchesUser returns true and this is a no-op; user gets baseline behavior
        // until enough training samples accumulate from real STT-confirmed turns.
        val lastTtsStopped = tts.lastStoppedAt.value
        val withinEchoWindow = lastTtsStopped > 0L &&
            System.currentTimeMillis() - lastTtsStopped < 2_000
        if (voiceProfile.isTrained()) {
            val sigmas = if (withinEchoWindow)
                UserVoiceProfile.MATCH_SIGMAS_STRICT else UserVoiceProfile.MATCH_SIGMAS
            if (!voiceProfile.matchesUser(pcm, sigmas)) {
                Timber.w("Utterance rejected — voice profile mismatch (echoWindow=%s, σ=%.1f)",
                    withinEchoWindow, sigmas)
                sessionState.setPhase(CallSessionState.Phase.Listening)
                return
            }
        }

        sessionState.setPhase(CallSessionState.Phase.Recognizing)

        val sttResult = stt.transcribe(pcm)
        if (sttResult.transcript.isBlank()) {
            Timber.i("Empty transcript — ignoring utterance")
            sessionState.setPhase(CallSessionState.Phase.Listening)
            return
        }

        // Add to voice profile training once STT confirms this was real speech (transcript non-blank).
        voiceProfile.addTrainingSample(pcm)

        // Weather questions: queue a verbal "잠깐 검색해 볼게요" acknowledgment BEFORE the LLM call,
        // and pre-warm the wttr.in cache in parallel so enrichWithContext below is a cache hit.
        // Queueing the search filler synchronously (await) guarantees ExoPlayer ordering: random
        // ack filler → "검색해 볼게요" → AI response. With a fire-and-forget launch, the AI
        // sentences could race ahead and play before the search filler.
        val mentionsWeather = WeatherContextService.mentionsWeather(sttResult.transcript)
        if (mentionsWeather) {
            lifecycleScope.launch { weatherContext.currentWeather() }  // pre-warm cache
            runCatching { fillerAudio.playSearchFiller() }
                .onFailure { Timber.w(it, "playSearchFiller failed") }
        }

        sessionState.addUserTurn(sttResult.transcript)
        // Persist to Room for restore-on-reopen + local context window
        runCatching {
            sessionLogDao.insert(SessionLogEntity(
                sessionId = sid, subjectId = subjectId, role = "user", content = sttResult.transcript))
        }.onFailure { Timber.w(it, "Room insert user turn failed") }
        runCatching {
            repository.logTurn(sid, "user", sttResult.transcript, sttLatencyMs = sttResult.latencyMs)
        }.onFailure { Timber.w(it, "logTurn(user) failed") }

        // Inject ground-truth context (time + weather) so the LLM has factual data to ground
        // its response on, instead of guessing about weather/time and confusing the elder.
        val enrichedInput = enrichWithContext(sttResult.transcript)

        val aiSpeech = StringBuilder()
        var memoryFactsUsed = 0
        var detectedTopic: String? = null
        var isRisk = false
        var shouldEnd = false

        repository.streamOrFallback(sid, enrichedInput).collect { evt ->
            when (evt) {
                is SseStreamClient.SseEvent.Sentence -> {
                    // First real AI sentence arriving — end the filler-only phase so barge-in
                    // can engage for the actual response (user might want to interrupt *this*).
                    fillerPhaseActive = false
                    tts.enqueueSentence(evt.index, evt.audioUrl)
                    aiSpeech.append(evt.text).append(" ")
                    sessionState.appendAiText(evt.text)
                }
                is SseStreamClient.SseEvent.Meta -> {
                    val full = evt.data["ai_response"] as? String
                    if (!full.isNullOrBlank()) bargeIn.noteAiSpoke(full)
                    memoryFactsUsed = (evt.data["memory_facts_used"] as? Number)?.toInt() ?: 0
                    detectedTopic = evt.data["detected_topic"] as? String
                    isRisk = evt.data["is_risk"] as? Boolean ?: false
                    shouldEnd = evt.data["should_end_call"] as? Boolean ?: false
                }
                is SseStreamClient.SseEvent.Done -> {
                    val aiText = aiSpeech.toString().trim()
                    sessionState.commitAiTurn(aiText, memoryFactsUsed, detectedTopic, isRisk)
                    runCatching {
                        sessionLogDao.insert(SessionLogEntity(
                            sessionId = sid, subjectId = subjectId, role = "ai", content = aiText))
                    }.onFailure { Timber.w(it, "Room insert ai turn failed") }
                    runCatching { repository.logTurn(sid, "ai", aiText) }
                        .onFailure { Timber.w(it, "logTurn(ai) failed") }

                    if (shouldEnd) {
                        Timber.i("Termination detected — waiting for closing TTS to finish")
                        sessionState.setShouldEnd()
                        // Wait until ExoPlayer finishes the queued closing sentences, not a
                        // hardcoded delay — closing messages can be 5+ seconds of audio.
                        val maxWaitMs = 20_000L
                        val startWait = System.currentTimeMillis()
                        // short initial delay so the player has time to start buffering
                        delay(500)
                        while (tts.isActiveOrCoolingDown()
                            && System.currentTimeMillis() - startWait < maxWaitMs) {
                            delay(300)
                        }
                        Timber.i("Closing TTS finished — hanging up")
                        stopCall("normal_end")
                    }
                }
                is SseStreamClient.SseEvent.Failure -> {
                    Timber.w("SSE failure: %s", evt.message)
                }
            }
        }
    }

    /**
     * Watchdog that auto-hangs-up an unresponsive call.
     *
     * Stages:
     *   1. [IdleStage.Active] — measure idle from `max(lastUserActivity, tts.lastStoppedAt)`.
     *      After ~10s with no user voice (and no TTS playing, and no in-flight turn), play the
     *      pre-baked wellness check ("어르신, 듣고 계세요?") and move to AwaitingResponse.
     *   2. [IdleStage.AwaitingResponse] — wait another ~10s after the wellness clip ends. If
     *      the user still hasn't spoken, play the goodbye clip and stopCall("idle_timeout").
     *
     * The captureLoop resets idleStage→Active and bumps lastUserActivityMs the moment any new
     * user speech is detected, so a single word from the elder cancels the shutdown sequence.
     */
    private fun startIdleWatchdog() {
        idleWatchdogJob?.cancel()
        idleWatchdogJob = lifecycleScope.launch {
            // 10s grace before the watchdog starts measuring at all — gives session setup +
            // first-greeting + first turn time to land before we'd dare ask "are you there?".
            delay(10_000)
            while (true) {
                delay(1_000)
                handleIdleTick()
            }
        }
    }

    private suspend fun handleIdleTick() {
        if (!firstGreetingFired) return                      // wait until conversation has started
        if (currentTurnJob != null) return                   // user actively talking / processing
        if (tts.isActiveOrCoolingDown()) return              // AI is currently speaking
        if (idleStage == IdleStage.ShuttingDown) return

        val ttsStopped = tts.lastStoppedAt.value
        val refMs = maxOf(lastUserActivityMs, ttsStopped)
        if (refMs == 0L) return                              // nothing to compare against yet
        val idleMs = System.currentTimeMillis() - refMs

        when (idleStage) {
            IdleStage.Active -> {
                if (idleMs >= 10_000) {
                    idleStage = IdleStage.AwaitingResponse
                    Timber.i("Idle %d ms — requesting wellness check via LLM", idleMs)
                    sessionState.setPhase(CallSessionState.Phase.Thinking)
                    runSyntheticTurn(WELLNESS_SYSTEM_PROMPT)
                }
            }
            IdleStage.AwaitingResponse -> {
                // Wait for the wellness TTS to actually finish, THEN start the second 10s clock.
                // tts.lastStoppedAt updates on STATE_ENDED, so refMs above already accounts for it.
                if (idleMs >= 10_000) {
                    idleStage = IdleStage.ShuttingDown
                    Timber.i("Still idle %d ms after wellness — requesting goodbye via LLM and hanging up",
                        idleMs)
                    sessionState.setPhase(CallSessionState.Phase.Thinking)
                    runSyntheticTurn(GOODBYE_SYSTEM_PROMPT)
                    delay(500)
                    val maxWaitMs = 20_000L
                    val startWait = System.currentTimeMillis()
                    while (tts.isActiveOrCoolingDown()
                        && System.currentTimeMillis() - startWait < maxWaitMs) {
                        delay(300)
                    }
                    stopCall("idle_timeout")
                }
            }
            IdleStage.ShuttingDown -> {}
        }
    }

    /**
     * Invoke the LLM with an operator-style instruction to produce a particular kind of utterance
     * (e.g. wellness check, goodbye). The resulting sentence audio is fetched via the same
     * processAudio pipeline as ordinary AI turns, so the voice matches the AI counselor exactly.
     *
     * The prompt is enclosed in brackets and explicitly framed as a system note rather than user
     * speech — observed to make the model treat it as guidance and respond with a single short
     * Korean sentence in care-AI register, matching the elder-care prompt template.
     */
    private suspend fun runSyntheticTurn(prompt: String) {
        val sid = sessionId ?: return
        val aiSpeech = StringBuilder()
        try {
            repository.streamOrFallback(sid, prompt).collect { evt ->
                when (evt) {
                    is SseStreamClient.SseEvent.Sentence -> {
                        tts.enqueueSentence(evt.index, evt.audioUrl)
                        aiSpeech.append(evt.text).append(" ")
                        sessionState.appendAiText(evt.text)
                    }
                    is SseStreamClient.SseEvent.Done -> {
                        val aiText = aiSpeech.toString().trim()
                        if (aiText.isNotEmpty()) {
                            sessionState.commitAiTurn(aiText, 0, null, false)
                        }
                    }
                    else -> {}
                }
            }
        } catch (t: Throwable) {
            Timber.w(t, "runSyntheticTurn failed for prompt='%s'", prompt.take(40))
        }
    }

    private fun stopCall(reason: String) {
        captureJob?.cancel()
        idleWatchdogJob?.cancel()
        idleWatchdogJob = null
        tts.stop()
        val sid = sessionId
        val subj = subjectId
        if (sid != null && subj != null) {
            lifecycleScope.launch {
                runCatching { repository.endSession(sid, subj, reason) }
            }
        }
        sessionState.setPhase(CallSessionState.Phase.Ended)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Do NOT call tts.release() here. TtsPlayer is @Singleton (app-process-lifetime), and
        // its ExoPlayer is built via `by lazy {}`, so once released it is never re-initialized.
        // Releasing on per-call teardown was the root cause of "second call has no TTS audio":
        // the singleton survived but the released player silently failed every enqueue. Player
        // resources are reclaimed by the OS when the app process dies — let that be sufficient.
    }

    companion object {
        const val ACTION_START = "com.seoul.aiwelfare.action.START_CALL"
        const val ACTION_STOP = "com.seoul.aiwelfare.action.STOP_CALL"
        const val EXTRA_SUBJECT_ID = "extra_subject_id"
        const val EXTRA_SUBJECT_NAME = "extra_subject_name"
        private const val NOTIF_ID_CALL = 0xCA11

        // Synthetic-turn prompts handed to processAudio so the LLM generates wellness / goodbye
        // utterances that come back through the regular sentence-audio pipeline — same voice as
        // every other AI counselor reply. Bracketing + explicit "이건 시스템 안내" framing nudges
        // the model to treat it as an operator instruction rather than something the elder said.
        private const val WELLNESS_SYSTEM_PROMPT =
            "(시스템 안내: 어르신께서 10초 이상 말씀이 없으세요. " +
            "다른 질문은 하지 말고, 따뜻하게 안부만 한 문장으로 짧게 여쭤봐 주세요.)"
        private const val GOODBYE_SYSTEM_PROMPT =
            "(시스템 안내: 어르신께서 안부 확인 후에도 응답이 없으십니다. " +
            "바쁘신 듯하니 오늘은 통화를 마치겠다고 따뜻하게 한 문장으로 짧게 작별 인사만 해주세요.)"
    }
}
