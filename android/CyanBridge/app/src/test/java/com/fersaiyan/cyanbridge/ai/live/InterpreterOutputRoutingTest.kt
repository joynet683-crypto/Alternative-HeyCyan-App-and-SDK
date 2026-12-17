package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 🌐 v6 마주보기 통역의 출력 방향: 내가 말한 한국어의 번역은 상대가 듣도록 폰 스피커로, 상대가 말한
 * 외국어의 번역은 내가 듣도록 이어폰으로. 화자를 아직 모를 때(speaker == null)는 폰 스피커가 기본이다.
 */
class InterpreterOutputRoutingTest {
    @Test
    fun `my translation goes to the phone speaker even with earphones in`() {
        assertEquals(
            InterpreterOutputDevice.SPEAKER,
            InterpreterOutputRouting.device(InterpreterOutputRoute.AUTO, InterpreterSpeaker.ME, headsetConnected = true),
        )
    }

    @Test
    fun `partner translation comes back to the earphone`() {
        assertEquals(
            InterpreterOutputDevice.EARPHONE,
            InterpreterOutputRouting.device(InterpreterOutputRoute.AUTO, InterpreterSpeaker.PARTNER, headsetConnected = true),
        )
    }

    @Test
    fun `partner translation without an earphone stays on the speaker`() {
        assertEquals(
            InterpreterOutputDevice.SPEAKER,
            InterpreterOutputRouting.device(InterpreterOutputRoute.AUTO, InterpreterSpeaker.PARTNER, headsetConnected = false),
        )
    }

    @Test
    fun `an unknown speaker is treated like my own turn`() {
        // Live's first audio chunk can arrive before the input transcription names the speaker.
        assertEquals(
            InterpreterOutputDevice.SPEAKER,
            InterpreterOutputRouting.device(InterpreterOutputRoute.AUTO, speaker = null, headsetConnected = true),
        )
    }

    @Test
    fun `both fixed routes ignore the speaker`() {
        assertEquals(
            InterpreterOutputDevice.SPEAKER,
            InterpreterOutputRouting.device(InterpreterOutputRoute.SPEAKER_BOTH, InterpreterSpeaker.PARTNER, headsetConnected = true),
        )
        assertEquals(
            InterpreterOutputDevice.EARPHONE,
            InterpreterOutputRouting.device(InterpreterOutputRoute.HEADSET, InterpreterSpeaker.ME, headsetConnected = true),
        )
        // 이어폰이 없으면 '모두 이어폰'도 폰 스피커로 소리가 나야 한다.
        assertEquals(
            InterpreterOutputDevice.SPEAKER,
            InterpreterOutputRouting.device(InterpreterOutputRoute.HEADSET, InterpreterSpeaker.ME, headsetConnected = false),
        )
    }

    @Test
    fun `the output chip cycles through the three routes`() {
        assertEquals(InterpreterOutputRoute.SPEAKER_BOTH, InterpreterOutputRoute.AUTO.next())
        assertEquals(InterpreterOutputRoute.HEADSET, InterpreterOutputRoute.SPEAKER_BOTH.next())
        assertEquals(InterpreterOutputRoute.AUTO, InterpreterOutputRoute.HEADSET.next())
    }

    @Test
    fun `a stored or unknown id keeps a safe route`() {
        assertEquals(InterpreterOutputRoute.AUTO, InterpreterOutputRoute.fromId(null))
        assertEquals(InterpreterOutputRoute.AUTO, InterpreterOutputRoute.fromId(""))
        assertEquals(InterpreterOutputRoute.AUTO, InterpreterOutputRoute.fromId("없는값"))
        assertEquals(InterpreterOutputRoute.HEADSET, InterpreterOutputRoute.fromId("headset"))
        assertEquals(InterpreterOutputRoute.SPEAKER_BOTH, InterpreterOutputRoute.fromId(" SPEAKER_BOTH "))
    }
}
