package com.seoul.aiwelfare.audio

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Detects whether user audio that arrives WHILE AI is speaking should cut in.
 * Port of the web app's VoiceCallInterface barge-in rules:
 *   - partial transcript ≥ 3 chars
 *   - Korean syllable present  (`[가-힣]`)
 *   - ≥ 500 ms since last TTS stop (echo/reverb guard)
 *   - Jaccard similarity with last AI utterance < 0.5
 */
@Singleton
class BargeInController @Inject constructor(
    private val ttsPlayer: TtsPlayer
) {
    private val hangulRegex = Regex("[가-힣]")
    private var lastAiUtterance: String = ""

    fun noteAiSpoke(text: String) {
        lastAiUtterance = text
    }

    fun shouldBargeIn(partialTranscript: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!ttsPlayer.isSpeaking.value) return false
        val clean = partialTranscript.trim()
        if (clean.length < 3) return false
        if (!hangulRegex.containsMatchIn(clean)) return false

        val stoppedMs = ttsPlayer.lastStoppedAt.value
        if (stoppedMs != 0L && nowMs - stoppedMs < 500) return false

        val sim = jaccard(clean, lastAiUtterance)
        if (sim >= 0.5) {
            Timber.d("Barge-in suppressed (echo similarity=%.2f)", sim)
            return false
        }
        return true
    }

    fun interrupt() {
        ttsPlayer.stop()
    }

    private fun jaccard(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val setA = a.replace(" ", "").toSet()
        val setB = b.replace(" ", "").toSet()
        val inter = setA.intersect(setB).size
        val union = setA.union(setB).size
        return if (union == 0) 0.0 else inter.toDouble() / union
    }
}
