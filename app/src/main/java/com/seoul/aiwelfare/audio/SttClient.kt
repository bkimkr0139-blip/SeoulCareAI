package com.seoul.aiwelfare.audio

import com.seoul.aiwelfare.network.Base44Repository
import com.seoul.aiwelfare.util.NetworkMonitor
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dual-path STT:
 *   - Primary: Base44 → dagloStreamingSTT (cloud, high accuracy)
 *   - Fallback: Android SpeechRecognizer (offline)
 *
 * Exposes a single `transcribe(pcm16: ByteArray)` surface so UI/service code
 * doesn't care about the current path.
 *
 * The Android SpeechRecognizer path is not implemented here because it requires
 * an Activity/Service context and emits via Listener — see CallService.kt for
 * the on-device fallback flow.
 */
@Singleton
class SttClient @Inject constructor(
    private val base44Repo: Base44Repository,
    private val networkMonitor: NetworkMonitor
) {

    data class Result(
        val transcript: String,
        val latencyMs: Long? = null,
        val usedFallback: Boolean = false
    )

    suspend fun transcribe(pcm16: ByteArray, sampleRate: Int = 16_000): Result {
        return if (networkMonitor.isOnline()) {
            runCatching {
                val wav = wrapPcmAsWav(pcm16, sampleRate)
                val base64 = Base64.getEncoder().encodeToString(wav)
                val response = base44Repo.transcribeAudio(base64, mimeType = "audio/wav")
                Timber.i("STT: %d PCM bytes -> transcript=%s (%d ms)",
                    pcm16.size, response.transcript.take(40), response.latencyMs ?: -1)
                Result(response.transcript, response.latencyMs)
            }.getOrElse { t ->
                Timber.w(t, "Daglo STT failed — caller should trigger on-device fallback")
                Result("", null, usedFallback = true)
            }
        } else {
            Timber.i("Offline — caller should trigger on-device SpeechRecognizer fallback")
            Result("", null, usedFallback = true)
        }
    }

    /** Wraps mono 16-bit little-endian PCM in a 44-byte WAV RIFF header (canonical form). */
    private fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val out = ByteArrayOutputStream(44 + pcm.size)

        fun writeIntLE(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeShortLE(v: Int) = out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())

        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeIntLE(36 + pcm.size)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        writeIntLE(16)             // fmt chunk size
        writeShortLE(1)            // PCM
        writeShortLE(channels)
        writeIntLE(sampleRate)
        writeIntLE(byteRate)
        writeShortLE(blockAlign)
        writeShortLE(bitsPerSample)
        out.write("data".toByteArray(Charsets.US_ASCII))
        writeIntLE(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
