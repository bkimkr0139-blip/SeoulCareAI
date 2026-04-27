package com.seoul.aiwelfare

import com.seoul.aiwelfare.audio.BargeInController
import com.seoul.aiwelfare.audio.TtsPlayer
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BargeInControllerTest {

    private fun ttsMock(speaking: Boolean, lastStopped: Long = 0L): TtsPlayer {
        val m = mockk<TtsPlayer>()
        every { m.isSpeaking } returns MutableStateFlow(speaking)
        every { m.lastStoppedAt } returns MutableStateFlow(lastStopped)
        return m
    }

    @Test fun `does not barge in when TTS idle`() {
        val ctrl = BargeInController(ttsMock(speaking = false))
        assertFalse(ctrl.shouldBargeIn("안녕하세요"))
    }

    @Test fun `short input rejected`() {
        val ctrl = BargeInController(ttsMock(speaking = true))
        assertFalse(ctrl.shouldBargeIn("아"))
    }

    @Test fun `non-hangul input rejected`() {
        val ctrl = BargeInController(ttsMock(speaking = true))
        assertFalse(ctrl.shouldBargeIn("aaaa"))
    }

    @Test fun `valid hangul 3+ chars triggers barge in`() {
        val ctrl = BargeInController(ttsMock(speaking = true))
        assertTrue(ctrl.shouldBargeIn("아니 잠깐만요"))
    }

    @Test fun `echo similarity suppresses`() {
        val ctrl = BargeInController(ttsMock(speaking = true))
        ctrl.noteAiSpoke("오늘 날씨가 참 좋네요 어르신")
        assertFalse(ctrl.shouldBargeIn("오늘 날씨가 참 좋네요"))
    }
}
