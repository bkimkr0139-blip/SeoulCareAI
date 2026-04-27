package com.seoul.aiwelfare.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.seoul.aiwelfare.network.Base44Repository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pre-generates filler audio using the same backend TTS (Daglo) that produces AI responses.
 * Replaces the on-device Android TTS fillers — those used a different voice from the AI, which
 * felt jarring, and were not caught by echo suppression (separate playback path).
 *
 * Behavior:
 *   1. On call start, kick off parallel ttsGenerate requests for all filler phrases.
 *   2. Save each returned base64 WAV to `cacheDir/fillers/<hash>.wav`.
 *   3. playRandomFiller() reads a cached file path and enqueues via [TtsPlayer] — same voice,
 *      same AudioFocus, same echo suppression as AI response.
 *
 * Phrases deliberately drawn-out ("네에", "아, 네에") + backend engine's warm female tone =
 * natural elderly-care cadence, indistinguishable from AI's own speaking voice.
 */
@Singleton
class FillerAudioCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: Base44Repository,
    private val ttsPlayer: TtsPlayer
) {
    private val phrases = listOf(
        "네에",
        "아, 네에",
        "네, 그러세요",
        "네에, 그러세요",
        "아, 그러시군요",
        "네, 말씀하세요",
        "네, 그러셨군요",
        "아, 예에",
        "네에, 네에",
        "아, 그러세요",
        "네, 알겠습니다",
        "아이고, 그러세요",
        "네, 계속 말씀해 주세요",
        "네, 듣고 있습니다"
    )

    private val cacheDir: File by lazy {
        File(context.cacheDir, "fillers").apply { mkdirs() }
    }

    private val mutex = Mutex()
    private val cachedFiles = mutableListOf<File>()
    private val recentIdx = ArrayDeque<Int>()

    // Voice-consistency note: every phrase below is intentionally a SINGLE Korean sentence
    // with no terminating period. Empirically the backend dagloTTS endpoint returns HTTP 400
    // on multi-sentence input (period-separated), which then forces fallback to on-device
    // Android TTS — that uses a different voice from the AI counselor and sounds jarring.
    // Random ack fillers like "네에", "아, 네에" succeed because they're single short phrases
    // with at most a comma. Mirroring that pattern here keeps the AI's voice tone consistent
    // across greeting / search filler / wellness / goodbye / random ack.

    // Verbal acknowledgment played BEFORE the LLM is asked a weather question. Buys time while
    // wttr.in / processAudio resolve, and tells the elder the AI is checking real data instead
    // of guessing — the previous flow (random "네에" filler) sounded like the AI just made
    // weather facts up.
    private val searchPhrase = "네 잠깐만요, 검색해 볼게요"
    @Volatile private var searchFillerFile: File? = null

    // First-turn greeting played the moment the elder makes any utterance after picking up.
    // Buys 0 LLM round-trip latency on the very first turn.
    private val greetingPhrase = "안녕하세요, 저는 AI 사회복지사입니다"
    @Volatile private var greetingFile: File? = null

    // Idle-watchdog phrases. Played by CallService when no user voice has been detected for a
    // while after the first turn. Pre-baked so the watchdog doesn't pay TTS-generation latency
    // at the moment the elder is already non-responsive.
    private val wellnessPhrase = "어르신, 괜찮으세요"
    @Volatile private var wellnessFile: File? = null
    private val goodbyePhrase = "바쁘신가 봐요, 오늘은 여기까지 하겠습니다"
    @Volatile private var goodbyeFile: File? = null

    /**
     * Voice consistency is the dominant requirement here. The backend's `generateFillerTTS`
     * batch endpoint produces clips in the SAME voice as `processAudio`'s sentence audio — i.e.
     * the AI counselor voice — while `dagloTts` per-phrase fails (HTTP 400 on multi-sentence
     * input) and even when it works can use a different voice configuration. So we treat
     * `loadFillers` as the canonical source: each returned clip carries a `text` field, and we
     * categorize clips by their text to fill our greeting / search / wellness / goodbye slots
     * with same-voice audio. Whatever doesn't match falls into the random ack pool.
     *
     * Falls back to Daglo→AndroidTTS bake only if the backend has nothing remotely matching for
     * a category — at which point the caller has accepted that voice may differ for that one
     * clip, since silence on first turn / idle is worse than a slightly off voice.
     */
    suspend fun prepare() {
        val MAX_RANDOM_FILLER_BYTES = 95_000L   // ~3 sec at 16kHz mono 16-bit WAV — short ack only

        val resp = runCatching { repository.loadFillers() }.getOrElse {
            Timber.w(it, "generateFillerTTS failed")
            null
        }
        val randomPool = mutableListOf<File>()
        if (resp != null) {
            Timber.i("FillerAudioCache: loadFillers returned %d clips", resp.fillers.size)
            for ((key, clip) in resp.fillers) {
                val file = cacheAudio(hashOf("filler_${stableHash(key)}"), clip.audioUrl)
                if (file == null) {
                    Timber.w("FillerAudioCache: skip clip key='%s' (cache fail) text='%s'",
                        key, clip.text.take(30))
                    continue
                }
                Timber.i("FillerAudioCache: clip key='%s' bytes=%d text='%s'",
                    key, file.length(), clip.text)
                val claimed = classifyClipForSlot(clip.text, file)
                if (!claimed && file.length() <= MAX_RANDOM_FILLER_BYTES) {
                    randomPool += file
                }
            }
        }

        mutex.withLock {
            cachedFiles.clear()
            // If keyword categorization left random pool nearly empty, fall back to keeping
            // everything short under the size limit (incl. clips that may have been claimed —
            // they're still good as random fillers, just less specific).
            if (randomPool.size >= 3) cachedFiles.addAll(randomPool)
            else if (resp != null) {
                resp.fillers.values.forEach { clip ->
                    cacheAudio(hashOf("filler_${stableHash(clip.text)}"), clip.audioUrl)?.let {
                        if (it.length() <= MAX_RANDOM_FILLER_BYTES) cachedFiles.add(it)
                    }
                }
            }
        }
        Timber.i("FillerAudioCache: random ack pool = %d, slots: greeting=%s search=%s wellness=%s goodbye=%s",
            cachedFiles.size,
            greetingFile != null, searchFillerFile != null,
            wellnessFile != null, goodbyeFile != null)

        // Only the SEARCH filler still uses the local pre-bake fallback path. Greeting / wellness
        // / goodbye were intentionally migrated to LLM synthetic turns in CallService — anything
        // baked via Android TTS would be a different voice from the AI counselor, which is
        // exactly the bug the user reported. Leaving those slots null is fine: CallService no
        // longer calls playGreeting / playWellness / playGoodbye.
        if (searchFillerFile == null) {
            runCatching { ensureSearchFiller() }.onFailure {
                Timber.w(it, "ensureSearchFiller failed during prepare")
            }
        }
    }

    /**
     * Inspect a backend filler clip's text and, if it semantically matches one of our pre-baked
     * slots (greeting / search / wellness / goodbye), claim it for that slot. Returns true if
     * the clip was claimed — caller should then NOT add it to the random ack pool. First match
     * wins per slot; this means longer / more specific phrases get priority by virtue of their
     * keywords being more distinctive.
     *
     * Keyword choices are deliberately Korean-care-context vocabulary that the backend's
     * generateFillerTTS phrase set is likely to contain (based on the random fillers we've seen
     * like "네에", "그러세요", "아이고 그러셨구나").
     */
    private fun classifyClipForSlot(text: String, file: File): Boolean {
        val t = text.replace(" ", "")
        // Greeting — "안녕하세요" but NOT "안녕히" (that's goodbye).
        if (greetingFile == null && t.contains("안녕하") && !t.contains("안녕히")) {
            greetingFile = file
            Timber.i("FillerAudioCache: greeting slot ← '%s'", text)
            return true
        }
        // Goodbye — "안녕히 계세요" / "감사합니다" / "끊겠습니다" / "수고하세요".
        if (goodbyeFile == null && (t.contains("안녕히") || t.contains("끊겠") ||
                t.contains("수고하") || t.contains("감사합니"))) {
            goodbyeFile = file
            Timber.i("FillerAudioCache: goodbye slot ← '%s'", text)
            return true
        }
        // Wellness check — caring inquiry about the elder.
        if (wellnessFile == null && (t.contains("괜찮으") || t.contains("어떠세") ||
                t.contains("듣고계") || t.contains("계세요"))) {
            wellnessFile = file
            Timber.i("FillerAudioCache: wellness slot ← '%s'", text)
            return true
        }
        // Search filler — "잠깐 기다려" / "찾아볼" / "검색" / "알아볼".
        if (searchFillerFile == null && (t.contains("기다려") || t.contains("찾아") ||
                t.contains("검색") || t.contains("알아볼") || t.contains("잠깐만") ||
                t.contains("잠시만"))) {
            searchFillerFile = file
            Timber.i("FillerAudioCache: search slot ← '%s'", text)
            return true
        }
        return false
    }

    private fun stableHash(s: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(12)

    /** Lazily generate (or load from cache) the "잠깐 검색해 볼게요" clip. Idempotent. */
    private suspend fun ensureSearchFiller() {
        if (searchFillerFile != null) return
        // v3: phrase shortened to a single Daglo-friendly sentence (no terminating periods)
        // so the backend accepts it and we can keep the SAME voice as the AI counselor.
        // Older v2 caches may contain Android-TTS fallback audio which has a mismatched voice.
        val id = hashOf("search_filler_v3")
        val cached = File(cacheDir, "$id.wav")
        if (cached.exists() && cached.length() > 0) {
            searchFillerFile = cached
            Timber.i("FillerAudioCache: search filler reused from disk (%d bytes)", cached.length())
            return
        }
        val written = bakePhraseClip(id, searchPhrase) ?: run {
            Timber.w("FillerAudioCache: search filler bake failed (backend + Android TTS both failed)")
            return
        }
        searchFillerFile = written
        Timber.i("FillerAudioCache: search filler baked (%d bytes)", written.length())
    }

    /**
     * Enqueue the search-acknowledgment filler. Used by [com.seoul.aiwelfare.service.CallService]
     * when a user utterance asks about weather/conditions — gives the AI a verbal cover while
     * wttr.in + LLM resolve. Returns once the audio is queued; ExoPlayer plays it after any
     * earlier filler in the queue and before the AI's actual sentences.
     */
    suspend fun playSearchFiller() {
        if (searchFillerFile == null) ensureSearchFiller()
        val f = searchFillerFile ?: run {
            Timber.w("FillerAudioCache: search filler unavailable, skipping")
            return
        }
        Timber.i("FillerAudioCache: playing search filler %s", f.name)
        ttsPlayer.enqueueSentence(
            index = -2_000_000 - System.nanoTime().toInt(),
            audioUrl = "file://${f.absolutePath}"
        )
    }

    /** Lazily generate or load the first-turn greeting clip. Idempotent. */
    private suspend fun ensureGreeting() {
        if (greetingFile != null) return
        // v3 — see search_filler_v3 comment for rationale (Daglo-friendly single sentence).
        val id = hashOf("greeting_v3")
        val cached = File(cacheDir, "$id.wav")
        if (cached.exists() && cached.length() > 0) {
            greetingFile = cached
            Timber.i("FillerAudioCache: greeting reused from disk (%d bytes)", cached.length())
            return
        }
        val written = bakePhraseClip(id, greetingPhrase) ?: run {
            Timber.w("FillerAudioCache: greeting bake failed (backend + Android TTS both failed)")
            return
        }
        greetingFile = written
        Timber.i("FillerAudioCache: greeting baked (%d bytes)", written.length())
    }

    /**
     * Enqueue the first-turn greeting. CallService should call this on the FIRST user-detected
     * utterance of a call instead of the random ack + STT/LLM pipeline, so the elder hears an
     * instant "안녕하세요" without waiting on a network round-trip.
     *
     * @return true if audio was actually queued for playback. The caller should fall through to
     *         the normal STT/LLM flow if false — otherwise the user gets silence on the first turn.
     */
    suspend fun playGreeting(): Boolean {
        if (greetingFile == null) ensureGreeting()
        val f = greetingFile ?: run {
            Timber.w("FillerAudioCache: greeting unavailable, skipping")
            return false
        }
        Timber.i("FillerAudioCache: playing greeting %s", f.name)
        ttsPlayer.enqueueSentence(
            index = -3_000_000 - System.nanoTime().toInt(),
            audioUrl = "file://${f.absolutePath}"
        )
        return true
    }

    /** Lazily generate or load the idle-watchdog wellness clip. Idempotent. */
    private suspend fun ensureWellness() {
        if (wellnessFile != null) return
        // v2 — Daglo-friendly single sentence so it matches the AI counselor voice.
        val id = hashOf("wellness_v2")
        val cached = File(cacheDir, "$id.wav")
        if (cached.exists() && cached.length() > 0) {
            wellnessFile = cached
            Timber.i("FillerAudioCache: wellness reused from disk (%d bytes)", cached.length())
            return
        }
        val written = bakePhraseClip(id, wellnessPhrase) ?: run {
            Timber.w("FillerAudioCache: wellness bake failed")
            return
        }
        wellnessFile = written
        Timber.i("FillerAudioCache: wellness baked (%d bytes)", written.length())
    }

    /** Lazily generate or load the idle-watchdog goodbye clip. Idempotent. */
    private suspend fun ensureGoodbye() {
        if (goodbyeFile != null) return
        // v2 — Daglo-friendly single sentence so it matches the AI counselor voice.
        val id = hashOf("goodbye_v2")
        val cached = File(cacheDir, "$id.wav")
        if (cached.exists() && cached.length() > 0) {
            goodbyeFile = cached
            Timber.i("FillerAudioCache: goodbye reused from disk (%d bytes)", cached.length())
            return
        }
        val written = bakePhraseClip(id, goodbyePhrase) ?: run {
            Timber.w("FillerAudioCache: goodbye bake failed")
            return
        }
        goodbyeFile = written
        Timber.i("FillerAudioCache: goodbye baked (%d bytes)", written.length())
    }

    /**
     * Enqueue the wellness check clip. Called by the idle watchdog after ~10s of no user voice
     * once the conversation has started. Returns true if audio was queued.
     */
    suspend fun playWellness(): Boolean {
        if (wellnessFile == null) ensureWellness()
        val f = wellnessFile ?: run {
            Timber.w("FillerAudioCache: wellness unavailable, skipping")
            return false
        }
        Timber.i("FillerAudioCache: playing wellness %s", f.name)
        ttsPlayer.enqueueSentence(
            index = -4_000_000 - System.nanoTime().toInt(),
            audioUrl = "file://${f.absolutePath}"
        )
        return true
    }

    /**
     * Enqueue the goodbye clip. Called by the idle watchdog as the last message before the call
     * is auto-hung up. Returns true if audio was queued.
     */
    suspend fun playGoodbye(): Boolean {
        if (goodbyeFile == null) ensureGoodbye()
        val f = goodbyeFile ?: run {
            Timber.w("FillerAudioCache: goodbye unavailable, skipping")
            return false
        }
        Timber.i("FillerAudioCache: playing goodbye %s", f.name)
        ttsPlayer.enqueueSentence(
            index = -5_000_000 - System.nanoTime().toInt(),
            audioUrl = "file://${f.absolutePath}"
        )
        return true
    }

    /**
     * Get an audio clip for [text]. Tries the backend Daglo TTS first (matches AI voice). If that
     * fails — observed in practice with HTTP 400 on multi-sentence inputs that the backend
     * doesn't accept — falls back to Android's on-device TTS via [synthesizeWithAndroidTts].
     * The fallback voice differs from the AI's main voice, but a slightly different greeting is
     * far better than silence on the first turn.
     */
    private suspend fun bakePhraseClip(id: String, text: String): File? {
        val url = repository.generateTts(text)
        if (url != null) {
            cacheAudio(id, url)?.let { return it }
            Timber.w("FillerAudioCache: cacheAudio failed for backend URL, will fall back to Android TTS")
        } else {
            Timber.w("FillerAudioCache: backend TTS returned null, falling back to Android TTS for '%s'",
                text.take(20))
        }
        val out = File(cacheDir, "$id.wav")
        return if (synthesizeWithAndroidTts(text, out)) {
            Timber.i("FillerAudioCache: Android TTS fallback wrote %d bytes for '%s'",
                out.length(), text.take(20))
            out
        } else null
    }

    /** Lazy-init Android TextToSpeech engine (Korean). Suspends until ready or init failed. */
    private val androidTtsReady = CompletableDeferred<Boolean>()
    @Volatile private var androidTts: TextToSpeech? = null

    private suspend fun ensureAndroidTts(): TextToSpeech? {
        if (androidTts == null) {
            androidTts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val res = androidTts?.setLanguage(Locale.KOREAN)
                    androidTts?.setSpeechRate(0.95f)
                    Timber.i("FillerAudioCache: Android TTS init OK, langStatus=%s", res)
                    androidTtsReady.complete(true)
                } else {
                    Timber.w("FillerAudioCache: Android TTS init failed status=%d", status)
                    androidTtsReady.complete(false)
                }
            }
        }
        // Engines occasionally hang on init — bound the wait so prepare() never blocks the call.
        val ok = withTimeoutOrNull(5_000) { androidTtsReady.await() } ?: false
        return if (ok) androidTts else null
    }

    private suspend fun synthesizeWithAndroidTts(text: String, outFile: File): Boolean {
        val tts = ensureAndroidTts() ?: return false
        val done = CompletableDeferred<Boolean>()
        val utteranceId = "synth_${System.nanoTime()}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { done.complete(true) }
            @Deprecated("kept for older targets")
            override fun onError(id: String?) { done.complete(false) }
            override fun onError(id: String?, errorCode: Int) { done.complete(false) }
        })
        if (outFile.exists()) outFile.delete()
        val rc = tts.synthesizeToFile(text, null, outFile, utteranceId)
        if (rc != TextToSpeech.SUCCESS) {
            Timber.w("FillerAudioCache: synthesizeToFile rc=%d for '%s'", rc, text.take(20))
            return false
        }
        // Hard cap: synth shouldn't take more than 8 seconds for a one-sentence phrase.
        val ok = withTimeoutOrNull(8_000) { done.await() } ?: false
        return ok && outFile.exists() && outFile.length() > 0
    }

    private suspend fun generateOnePhrase(phrase: String): File? {
        val audioUrl = repository.generateTts(phrase) ?: return null
        return cacheAudio(hashOf(phrase), audioUrl)
    }

    private fun cacheAudio(id: String, audioUrl: String): File? {
        val file = File(cacheDir, "$id.wav")
        if (file.exists() && file.length() > 0) return file
        return runCatching {
            val bytes = when {
                audioUrl.startsWith("data:") -> Base64.getDecoder().decode(audioUrl.substringAfter(","))
                else -> null  // remote HTTPS URL not implemented — all paths we've seen are data URIs
            } ?: return null
            file.outputStream().use { it.write(bytes) }
            Timber.i("FillerAudioCache: cached → %s (%d bytes)", file.name, file.length())
            file
        }.getOrElse {
            Timber.w(it, "FillerAudioCache: cacheAudio failed for %s", id)
            null
        }
    }

    /** Play a random filler via the main TTS ExoPlayer — same voice, same echo tracking. */
    suspend fun playRandom() {
        val file = mutex.withLock {
            if (cachedFiles.isEmpty()) return
            val candidates = cachedFiles.indices.filter { it !in recentIdx }
            val idx = if (candidates.isNotEmpty()) candidates.random() else cachedFiles.indices.random()
            recentIdx.addLast(idx)
            while (recentIdx.size > 3) recentIdx.removeFirst()
            cachedFiles[idx]
        }
        Timber.i("FillerAudioCache: playing %s", file.name)
        // Use a unique negative index so it doesn't collide with real sentence indices.
        ttsPlayer.enqueueSentence(index = -1_000_000 - System.nanoTime().toInt(),
            audioUrl = "file://${file.absolutePath}")
    }

    private fun hashOf(s: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
    }

    private suspend fun <T> List<Deferred<T>>.awaitAll(): List<T> = map { it.await() }
}
