package com.seoul.aiwelfare.audio

import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lightweight "voice learning" — NOT a full speaker-verification model, but enough statistical
 * profiling to reject obvious non-user audio (e.g. our own TTS echoed back through the speaker
 * after AEC couldn't fully suppress it).
 *
 * Collects per-utterance:
 *   - RMS energy (volume profile)
 *   - Zero-crossing rate (ZCR — rough pitch proxy)
 *   - Dynamic range (max-min sample)
 *
 * After N training utterances the profile is "trained". Afterwards, [matchesUser] returns
 * false for audio that deviates wildly from the user's typical range — protects TTS playback
 * against being cut by echoed-back AI voice since AI audio has a very different ZCR/dynamic
 * signature (TTS output is usually more uniform than natural speech).
 *
 * This is deliberately simple: on-device speaker-verification neural nets (ECAPA-TDNN, etc.)
 * would be ideal but are outside this session's scope.
 */
@Singleton
class UserVoiceProfile @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("user_voice_profile", android.content.Context.MODE_PRIVATE)

    data class Sample(val rms: Double, val zcr: Double, val dynRange: Int)

    data class Profile(
        val rmsMean: Double, val rmsStd: Double,
        val zcrMean: Double, val zcrStd: Double,
        val dynMean: Double, val dynStd: Double,
        val sampleCount: Int
    )

    private var collectedSamples: MutableList<Sample> = mutableListOf()

    companion object {
        private const val KEY_COUNT = "count"
        private const val KEY_RMS_MEAN = "rms_mean"
        private const val KEY_RMS_STD = "rms_std"
        private const val KEY_ZCR_MEAN = "zcr_mean"
        private const val KEY_ZCR_STD = "zcr_std"
        private const val KEY_DYN_MEAN = "dyn_mean"
        private const val KEY_DYN_STD = "dyn_std"
        private const val MIN_TRAIN_SAMPLES = 5       // need 5+ samples for reasonable stats
        // ±3σ — covers ~99.7% of legitimate user variance while still rejecting AI-TTS echo
        // tail and ambient noise whose features (esp. ZCR) sit well outside the user's range.
        // Was 5σ which essentially never rejected anything; user reported "엉뚱한 대답"
        // because non-user audio was reaching STT.
        const val MATCH_SIGMAS = 3.0
        const val MATCH_SIGMAS_STRICT = 2.0           // tighter check while echo tail is possible
    }

    /** Extract signal features from a PCM16 mono utterance. */
    fun extractFeatures(pcm: ByteArray): Sample {
        if (pcm.size < 2) return Sample(0.0, 0.0, 0)
        var sumSq = 0.0
        var zeroCrossings = 0
        var minSample = Int.MAX_VALUE
        var maxSample = Int.MIN_VALUE
        var prevSign = 0
        var i = 0
        var n = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val signed = if (sample > 32767) sample - 65536 else sample
            sumSq += (signed * signed).toDouble()
            minSample = min(minSample, signed)
            maxSample = max(maxSample, signed)
            val sign = if (signed >= 0) 1 else -1
            if (prevSign != 0 && sign != prevSign) zeroCrossings++
            prevSign = sign
            n++
            i += 2
        }
        if (n == 0) return Sample(0.0, 0.0, 0)
        val rms = sqrt(sumSq / n)
        val zcr = zeroCrossings.toDouble() / n
        val dyn = maxSample - minSample
        return Sample(rms, zcr, dyn)
    }

    fun addTrainingSample(pcm: ByteArray) {
        val feat = extractFeatures(pcm)
        if (feat.rms < 100.0) return  // ignore silence
        collectedSamples.add(feat)
        Timber.i("Voice profile sample #%d rms=%.0f zcr=%.3f dyn=%d",
            collectedSamples.size, feat.rms, feat.zcr, feat.dynRange)
        if (collectedSamples.size >= MIN_TRAIN_SAMPLES) commitProfile()
    }

    private fun commitProfile() {
        val n = collectedSamples.size
        if (n == 0) return
        val rmsValues = collectedSamples.map { it.rms }
        val zcrValues = collectedSamples.map { it.zcr }
        val dynValues = collectedSamples.map { it.dynRange.toDouble() }

        fun stats(vs: List<Double>): Pair<Double, Double> {
            val mean = vs.average()
            val variance = vs.sumOf { (it - mean) * (it - mean) } / vs.size
            return mean to sqrt(variance)
        }
        val (rmsMean, rmsStd) = stats(rmsValues)
        val (zcrMean, zcrStd) = stats(zcrValues)
        val (dynMean, dynStd) = stats(dynValues)
        prefs.edit {
            putInt(KEY_COUNT, n)
            putFloat(KEY_RMS_MEAN, rmsMean.toFloat())
            putFloat(KEY_RMS_STD, rmsStd.toFloat())
            putFloat(KEY_ZCR_MEAN, zcrMean.toFloat())
            putFloat(KEY_ZCR_STD, zcrStd.toFloat())
            putFloat(KEY_DYN_MEAN, dynMean.toFloat())
            putFloat(KEY_DYN_STD, dynStd.toFloat())
        }
        Timber.i("Voice profile trained: n=%d rms=%.0f±%.0f zcr=%.3f±%.3f",
            n, rmsMean, rmsStd, zcrMean, zcrStd)
    }

    fun loadProfile(): Profile? {
        val n = prefs.getInt(KEY_COUNT, 0)
        if (n < MIN_TRAIN_SAMPLES) return null
        return Profile(
            rmsMean = prefs.getFloat(KEY_RMS_MEAN, 0f).toDouble(),
            rmsStd = max(50.0, prefs.getFloat(KEY_RMS_STD, 50f).toDouble()),
            zcrMean = prefs.getFloat(KEY_ZCR_MEAN, 0f).toDouble(),
            zcrStd = max(0.005, prefs.getFloat(KEY_ZCR_STD, 0.005f).toDouble()),
            dynMean = prefs.getFloat(KEY_DYN_MEAN, 0f).toDouble(),
            dynStd = max(1000.0, prefs.getFloat(KEY_DYN_STD, 1000f).toDouble()),
            sampleCount = n
        )
    }

    /**
     * Returns true if the utterance resembles the trained user voice.
     * If no profile yet (training phase), always returns true (accept all).
     *
     * @param sigmas tolerance in standard deviations. Pass [MATCH_SIGMAS_STRICT] when called
     *               within the TTS-echo window to bias toward rejecting echo tail; default
     *               [MATCH_SIGMAS] for normal listening.
     */
    fun matchesUser(pcm: ByteArray, sigmas: Double = MATCH_SIGMAS): Boolean {
        val profile = loadProfile() ?: return true
        val feat = extractFeatures(pcm)
        if (feat.rms < 100.0) return false  // silence — reject

        val rmsZ = abs(feat.rms - profile.rmsMean) / profile.rmsStd
        val zcrZ = abs(feat.zcr - profile.zcrMean) / profile.zcrStd
        val dynZ = abs(feat.dynRange - profile.dynMean) / profile.dynStd

        val maxZ = maxOf(rmsZ, zcrZ, dynZ)
        val accepted = maxZ <= sigmas
        if (!accepted) {
            Timber.w("Voice profile REJECTED utterance: rmsZ=%.1f zcrZ=%.1f dynZ=%.1f (>%.1fσ)",
                rmsZ, zcrZ, dynZ, sigmas)
        }
        return accepted
    }

    fun reset() {
        collectedSamples.clear()
        prefs.edit { clear() }
    }

    /** True once enough samples have been collected for the profile to filter audio. */
    fun isTrained(): Boolean = (loadProfile()?.sampleCount ?: 0) >= MIN_TRAIN_SAMPLES

    /** Number of training samples currently stored (for UI progress display). */
    fun sampleCount(): Int = prefs.getInt(KEY_COUNT, 0)
}
