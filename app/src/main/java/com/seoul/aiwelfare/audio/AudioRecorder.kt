package com.seoul.aiwelfare.audio

import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

// no extra imports needed

/**
 * Captures 16 kHz mono PCM 16-bit audio with echo cancel + noise suppression + AGC.
 * Emits 500ms chunks as ByteArrays so callers can feed VAD and STT.
 */
@Singleton
class AudioRecorder @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        private const val CHUNK_MS = 500
        val CHUNK_BYTES = (SAMPLE_RATE * 2 * CHUNK_MS) / 1000  // 16-bit = 2 bytes per sample
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

    fun record(): Flow<ByteArray> = callbackFlow {
        if (!hasMicPermission()) {
            close(SecurityException("RECORD_AUDIO permission not granted"))
            return@callbackFlow
        }

        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        val bufferSize = maxOf(minBuffer, CHUNK_BYTES * 4)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            SAMPLE_RATE,
            CHANNEL,
            ENCODING,
            bufferSize
        )

        val sessionId = recorder.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler.create(sessionId)?.enabled = true
        }
        if (NoiseSuppressor.isAvailable()) {
            NoiseSuppressor.create(sessionId)?.enabled = true
        }
        if (AutomaticGainControl.isAvailable()) {
            AutomaticGainControl.create(sessionId)?.enabled = true
        }

        try {
            recorder.startRecording()
            val buffer = ByteArray(CHUNK_BYTES)
            // Discard first ~200ms of recording — Samsung mic / VOICE_COMMUNICATION source
            // produces unstable / silent samples while AEC + AGC settle. Skipping these means
            // the first real user utterance after call start isn't half-truncated.
            val warmupBytes = (SAMPLE_RATE * 2 * 200) / 1000
            var skipped = 0
            while (skipped < warmupBytes && !isClosedForSend) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) skipped += read
            }
            Timber.i("AudioRecorder: warmup discarded %d bytes (~200ms)", skipped)

            while (!isClosedForSend) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    trySend(buffer.copyOf(read))
                }
            }
        } catch (t: Throwable) {
            Timber.e(t, "AudioRecorder error")
            close(t)
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }

        awaitClose { /* closed by producer loop */ }
    }.flowOn(Dispatchers.IO)
}
