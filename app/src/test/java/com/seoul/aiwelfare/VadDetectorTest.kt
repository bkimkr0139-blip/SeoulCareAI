package com.seoul.aiwelfare

import com.seoul.aiwelfare.audio.VadDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VadDetectorTest {

    @Test
    fun `silence does not mark speech`() {
        val vad = VadDetector()
        val silence = ByteArray(3200) { 0 }
        val state = vad.analyze(silence)
        assertFalse(state.isSpeech)
    }

    @Test
    fun `loud pcm marks speech`() {
        val vad = VadDetector()
        val loud = ByteArray(3200) { ((it * 31) % 127 - 64).toByte() }  // jittery non-zero
        // pad bytes to simulate 16-bit signed samples with amplitude
        val signal = ByteArray(3200)
        for (i in 0 until 1600) {
            val amp = (Math.sin(i * 0.3) * 20000).toInt()
            signal[i * 2] = (amp and 0xFF).toByte()
            signal[i * 2 + 1] = ((amp shr 8) and 0xFF).toByte()
        }
        val state = vad.analyze(signal)
        assertTrue("Expected high-RMS signal to register as speech", state.isSpeech)
    }
}
