package com.seoul.aiwelfare.audio

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Hysteresis-based VAD with debounce.
 *   - To START a speech period: RMS must exceed [START_RMS_THRESHOLD] for [DEBOUNCE_CHUNKS]
 *     consecutive chunks. Filters out single-chunk noise spikes (door slams, coughs).
 *   - To CONTINUE a speech period: RMS only needs to exceed [CONTINUE_RMS_THRESHOLD] — keeps
 *     the speech period alive through quieter syllables and word-final consonants.
 *   - End-of-utterance after [SILENCE_END_MS] of sub-threshold input.
 *
 * Tuned for elderly Korean speech on Samsung Tab S9+ mic with VOICE_COMMUNICATION pre-processing.
 */
@Singleton
class VadDetector @Inject constructor() {

    companion object {
        private const val START_RMS_THRESHOLD = 500.0    // must exceed to BEGIN an utterance
        private const val CONTINUE_RMS_THRESHOLD = 250.0 // keeps utterance alive once started
        private const val DEBOUNCE_CHUNKS = 1            // 1-chunk trigger: catches "여보세요" etc.
        private const val SILENCE_END_MS = 1_000L        // 1.0s silence = end of utterance
    }

    data class VadState(
        val isSpeech: Boolean,
        val silenceMs: Long,
        val endOfUtterance: Boolean
    )

    private var lastSpeechTs: Long = 0L
    private var consecutiveTriggers: Int = 0
    private var inSpeechPeriod: Boolean = false

    fun reset() {
        lastSpeechTs = 0L
        consecutiveTriggers = 0
        inSpeechPeriod = false
    }

    fun analyze(pcm16: ByteArray, nowMs: Long = System.currentTimeMillis()): VadState {
        val rms = rms16bit(pcm16)
        val isSpeechChunk = if (inSpeechPeriod) {
            // Already in an utterance — use the lower (continuation) threshold
            rms > CONTINUE_RMS_THRESHOLD
        } else {
            // Not yet in an utterance — must clear the higher (start) threshold AND
            // achieve [DEBOUNCE_CHUNKS] consecutive triggers to overcome noise.
            if (rms > START_RMS_THRESHOLD) {
                consecutiveTriggers++
                if (consecutiveTriggers >= DEBOUNCE_CHUNKS) {
                    inSpeechPeriod = true
                    true
                } else false
            } else {
                consecutiveTriggers = 0
                false
            }
        }

        if (isSpeechChunk) {
            lastSpeechTs = nowMs
            return VadState(true, 0L, false)
        }
        if (lastSpeechTs == 0L) return VadState(false, 0L, false)
        val silence = nowMs - lastSpeechTs
        val ended = silence >= SILENCE_END_MS
        if (ended) {
            // Reset detection state at end of utterance
            inSpeechPeriod = false
            consecutiveTriggers = 0
        }
        return VadState(false, silence, ended)
    }

    private fun rms16bit(pcm: ByteArray): Double {
        if (pcm.size < 2) return 0.0
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val signed = if (sample > 32767) sample - 65536 else sample
            sumSq += (signed * signed).toDouble()
            samples++
            i += 2
        }
        if (samples == 0) return 0.0
        return sqrt(sumSq / samples)
    }
}
