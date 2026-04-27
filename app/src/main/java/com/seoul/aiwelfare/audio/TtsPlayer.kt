package com.seoul.aiwelfare.audio

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.seoul.aiwelfare.data.UserSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.io.File
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TTS playback queue.
 *
 * Two important correctness properties:
 *   1. `isSpeaking` must reflect the *actual* audio output state, not just whether the player
 *      has items queued. Echo suppression in [com.seoul.aiwelfare.service.CallService] reads
 *      this flag, so a stuck `true` blocks the mic forever.
 *   2. `prepare()` must be re-called after ENDED or IDLE, otherwise new media items added to
 *      the queue are never actually played.
 */
@Singleton
class TtsPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val userSettings: UserSettings
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val audioManager: AudioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    private val player: ExoPlayer by lazy {
        Timber.i("Initializing ExoPlayer on %s", Thread.currentThread().name)
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_VOICE_COMMUNICATION)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = true
        Timber.i("Audio routing: VOICE_COMMUNICATION mode + speakerphone ON")
        ExoPlayer.Builder(context)
            .setLooper(Looper.getMainLooper())
            .build()
            .apply {
                setAudioAttributes(attributes, /* handleAudioFocus = */ false)
                volume = 1.0f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        val name = when (state) {
                            Player.STATE_IDLE -> "IDLE"
                            Player.STATE_BUFFERING -> "BUFFERING"
                            Player.STATE_READY -> "READY"
                            Player.STATE_ENDED -> "ENDED"
                            else -> "?"
                        }
                        // When transitioning to BUFFERING (a new item starts), do one more
                        // routing re-arm — covers race conditions where another system event
                        // flipped mode/speakerphone between our enqueue and ExoPlayer's start.
                        if (state == Player.STATE_BUFFERING) {
                            runCatching {
                                if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                                }
                                @Suppress("DEPRECATION")
                                if (!audioManager.isSpeakerphoneOn) audioManager.isSpeakerphoneOn = true
                            }
                        }
                        Timber.i("TTS state=%s mediaItems=%d playing=%s vol=%.2f",
                            name, mediaItemCount, isPlaying, volume)
                        // Only ENDED definitively means "done talking". IDLE can be transient
                        // (fresh item being prepared). BUFFERING/READY mean we're still active.
                        if (state == Player.STATE_ENDED) {
                            _isSpeaking.value = false
                            _lastStoppedAt.value = System.currentTimeMillis()
                        }
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        Timber.i("TTS onIsPlayingChanged=%s state=%d", isPlaying, playbackState)
                        // Authoritative signal: if ExoPlayer says it's not playing and we're not
                        // buffering/ready waiting, release the flag so mic can come back online.
                        if (!isPlaying) {
                            val st = playbackState
                            if (st == Player.STATE_ENDED || st == Player.STATE_IDLE) {
                                _isSpeaking.value = false
                                _lastStoppedAt.value = System.currentTimeMillis()
                            }
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        Timber.e(error, "TTS player error code=%d", error.errorCode)
                        _isSpeaking.value = false
                        _lastStoppedAt.value = System.currentTimeMillis()
                    }
                })
            }
    }

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking

    private val _lastStoppedAt = MutableStateFlow(0L)
    val lastStoppedAt: StateFlow<Long> = _lastStoppedAt

    private var isSpeakingWatchdogStartMs = 0L
    private val speakingWatchdog = object : Runnable {
        override fun run() {
            if (_isSpeaking.value) {
                val elapsed = System.currentTimeMillis() - isSpeakingWatchdogStartMs
                if (elapsed > 60_000) {
                    // 60s of "speaking" with no ENDED event = stuck. Force reset.
                    Timber.w("TTS speakingWatchdog: stuck for %dms — forcing reset", elapsed)
                    runOnMain {
                        runCatching { player.stop() }
                        _isSpeaking.value = false
                        _lastStoppedAt.value = System.currentTimeMillis()
                    }
                } else {
                    mainHandler.postDelayed(this, 5_000)
                }
            }
        }
    }

    /** True if TTS is currently playing or ended within the cooldown window. */
    fun isActiveOrCoolingDown(cooldownMs: Long = 700L): Boolean {
        if (_isSpeaking.value) return true
        val stopped = _lastStoppedAt.value
        return stopped > 0L && (System.currentTimeMillis() - stopped) < cooldownMs
    }

    /** Ducked volume for "AI is speaking, user barge-in detected" — stays audible but yields
     *  focus to the user's voice. Full volume is restored once the current user utterance ends. */
    fun duck() = runOnMain {
        runCatching { player.volume = 0.3f }
        Timber.i("TTS ducked to 0.3")
    }

    fun restoreVolume() = runOnMain {
        runCatching { player.volume = 1.0f }
        Timber.i("TTS volume restored to 1.0")
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    fun enqueueSentence(index: Int, audioUrl: String?) {
        if (audioUrl.isNullOrBlank()) {
            Timber.w("enqueueSentence index=%d skipped: audioUrl is null/blank", index)
            return
        }
        // Defensive re-arm BEFORE every playback. We log current state so the field user can
        // see exactly when audio routing was wrong and what we corrected to.
        runOnMain {
            runCatching {
                val maxVoiceVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
                val voiceVol = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                val musicVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                @Suppress("DEPRECATION")
                Timber.i("audio pre-play: mode=%d speakerphone=%s voiceVol=%d/%d musicVol=%d",
                    audioManager.mode, audioManager.isSpeakerphoneOn, voiceVol, maxVoiceVol, musicVol)

                if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    Timber.w("audio mode was %d, forced to IN_COMMUNICATION", audioManager.mode)
                }
                @Suppress("DEPRECATION")
                if (!audioManager.isSpeakerphoneOn) {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = true
                    Timber.w("speakerphone was OFF, forced ON")
                }
                // If volume dropped to zero (system might mute on bluetooth disconnect, etc.),
                // bump it back to at least 60% so the elder hears the response.
                val minAudibleVol = (maxVoiceVol * 0.6).toInt().coerceAtLeast(8)
                if (voiceVol < minAudibleVol) {
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, minAudibleVol, 0)
                    Timber.w("voice volume was %d, bumped to %d", voiceVol, minAudibleVol)
                }
            }.onFailure { Timber.w(it, "audio routing re-arm failed") }
        }
        val mediaItem = try {
            if (audioUrl.startsWith("data:")) {
                val file = writeDataUriToCache(index, audioUrl)
                Timber.i("enqueueSentence #%d → %s (%d bytes)", index, file.name, file.length())
                MediaItem.fromUri(Uri.fromFile(file))
            } else {
                Timber.i("enqueueSentence #%d ← remote URL", index)
                MediaItem.fromUri(audioUrl)
            }
        } catch (t: Throwable) {
            Timber.e(t, "Failed to materialize MediaItem for #%d", index)
            return
        }

        runOnMain {
            try {
                // Apply user's speech-rate setting (70..130 %) BEFORE adding the next item so
                // it takes effect from the very first frame. Without this, speech-rate setting
                // saved fine but never reached ExoPlayer — playback was always 1.0x.
                val speed = (userSettings.state.value.speechRatePercent.coerceIn(50, 200) / 100f)
                if (kotlin.math.abs(player.playbackParameters.speed - speed) > 0.01f) {
                    player.playbackParameters = PlaybackParameters(speed)
                    Timber.i("Applied playback speed: %.2fx", speed)
                }

                val stateBefore = player.playbackState
                player.addMediaItem(mediaItem)
                // Critical: after ENDED or IDLE the player will NOT spontaneously play new items.
                // Must prepare() again. seekToDefaultPosition resets the playlist index to 0
                // so the newly-appended item gets played rather than skipped.
                if (stateBefore == Player.STATE_ENDED || stateBefore == Player.STATE_IDLE) {
                    val seekIdx = player.mediaItemCount - 1
                    player.seekTo(seekIdx, 0)
                    player.prepare()
                    Timber.i("addMediaItem: reset after state=%d, seek to item=%d", stateBefore, seekIdx)
                } else {
                    Timber.i("addMediaItem: appended to running queue, count=%d", player.mediaItemCount)
                }
                player.playWhenReady = true
                _isSpeaking.value = true
                if (isSpeakingWatchdogStartMs == 0L || !player.isPlaying) {
                    isSpeakingWatchdogStartMs = System.currentTimeMillis()
                    mainHandler.postDelayed(speakingWatchdog, 5_000)
                }
            } catch (t: Throwable) {
                Timber.e(t, "enqueueSentence dispatch failed index=%d", index)
                _isSpeaking.value = false
            }
        }
    }

    /** Apply a STREAM_VOICE_CALL volume level (1..15). Used to honor the user's setting. */
    fun applyVoiceCallVolume(level: Int) {
        runOnMain {
            runCatching {
                val target = level.coerceIn(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL))
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, target, 0)
                Timber.i("STREAM_VOICE_CALL volume set to %d", target)
            }.onFailure { Timber.w(it, "applyVoiceCallVolume failed") }
        }
    }

    fun stop() {
        runOnMain {
            try {
                player.stop()
                player.clearMediaItems()
            } catch (t: Throwable) {
                Timber.e(t, "stop failed")
            }
            _isSpeaking.value = false
            _lastStoppedAt.value = System.currentTimeMillis()
            mainHandler.removeCallbacks(speakingWatchdog)
            isSpeakingWatchdogStartMs = 0L
        }
    }

    /**
     * Wipe state at the START of a new call so a previous call's residue can't bleed in.
     * Without this, [_lastStoppedAt] from the prior call could be < 2s old when the new call's
     * first user utterance arrives, triggering the echo-window voice-profile reject path in
     * CallService.handleUtterance — i.e. the user's first word is dropped.
     *
     * Also defensively stops the player and clears any leftover media items in case stopCall
     * from the previous instance was racing with the player's listener callbacks.
     */
    fun resetState() {
        runOnMain {
            runCatching {
                player.stop()
                player.clearMediaItems()
            }
            _isSpeaking.value = false
            _lastStoppedAt.value = 0L
            mainHandler.removeCallbacks(speakingWatchdog)
            isSpeakingWatchdogStartMs = 0L
            Timber.i("TtsPlayer: state reset for new call")
        }
    }

    /**
     * Release ExoPlayer resources. Since [TtsPlayer] is a [Singleton], this should ONLY be
     * called when the entire app process is shutting down — never on per-call teardown.
     * Releasing on per-call teardown was the root cause of "second call has no TTS audio":
     * the singleton survived but the lazily-initialized player did not get re-created, so all
     * [enqueueSentence] calls on the released player silently failed inside the catch block.
     */
    fun release() {
        runOnMain { runCatching { player.release() } }
    }

    private fun writeDataUriToCache(index: Int, dataUri: String): File {
        val base64 = dataUri.substringAfter(",")
        val bytes = Base64.getDecoder().decode(base64)
        val dir = File(context.cacheDir, "tts").apply { mkdirs() }
        val file = File(dir, "sentence_$index.wav")
        file.outputStream().use { it.write(bytes) }
        return file
    }
}
