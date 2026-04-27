package com.seoul.aiwelfare.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Short, context-neutral fillers spoken via Android's built-in TextToSpeech — NOT the backend's
 * generateFillerTTS which produces full sentences ("아이고 그러셨구나") that sound awkward when
 * repeated regardless of context.
 *
 * These are acknowledgments designed purely to buy time while the LLM thinks:
 *   - "음~", "아 네~", "네~네~", "그러세요~"
 *
 * On-device TTS starts in <100 ms (no network), which is perfect for the 3–5 second LLM gap.
 */
@Singleton
class LocalFillerSpeaker @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private var tts: TextToSpeech? = null
    private var ready = false

    // Polite elderly-care acknowledgments. Vowel doubling elongates naturally at rate=0.7.
    // Excluded: plain "음" / "응" / "어" — sound too casual/rude for care context.
    // Included: formal acknowledgments, "-요/-세요/-시군요" polite endings.
    private val fillers = listOf(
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

    fun init(onReady: (() -> Unit)? = null) {
        if (tts != null) { onReady?.invoke(); return }
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.KOREAN
                // Slow rate (0.7x) is the classic elderly-care cadence: drawn-out "아 네"
                // that feels polite and buys ~1 extra second while LLM is processing.
                tts?.setSpeechRate(0.7f)
                tts?.setPitch(1.0f)
                ready = true
                Timber.i("LocalFillerSpeaker: Android TTS ready (ko-KR, rate=0.7)")
                onReady?.invoke()
            } else {
                Timber.w("LocalFillerSpeaker: TTS init failed status=%d", status)
            }
        }
    }

    // Track recently-used indices to avoid repeating within a small window (3 last ones).
    private val recentIdx = ArrayDeque<Int>()

    fun speakFiller() {
        val t = tts ?: return
        if (!ready) return
        // Pick a random index that was NOT used in the last 3 fillers — feels natural,
        // avoids obvious round-robin pattern elders pick up on.
        val candidates = (fillers.indices).filter { it !in recentIdx }
        val idx = candidates.random()
        recentIdx.addLast(idx)
        while (recentIdx.size > 3) recentIdx.removeFirst()

        val phrase = fillers[idx]
        val params = Bundle().apply {
            // 0.6 = ~60% volume. AI main TTS plays at 1.0 (ExoPlayer volume=1.0) so filler
            // ducks naturally underneath, feels like a supportive backchannel rather than
            // competing speech.
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.6f)
        }
        t.speak(phrase, TextToSpeech.QUEUE_FLUSH, params, "filler_${System.nanoTime()}")
        Timber.i("Filler spoken: %s (idx=%d, pool=%d, vol=0.6)", phrase, idx, fillers.size)
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
