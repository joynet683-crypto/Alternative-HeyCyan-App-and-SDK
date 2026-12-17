package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 🌐 v8 통역 **화자 확정 대기 버퍼**(`InterpreterAudioHold`)와 그 판단(`InterpreterOutputRouting.waitsForSpeaker`).
 *
 * Live 의 번역 오디오는 입력 전사(화자)보다 먼저 오기 때문에, 화자가 정해지기 전 덩어리는 폰 스피커로
 * 새지 않게 잠깐 모아 두었다가 확정되는 즉시 내보내야 한다. 여기서는 그 버퍼의 순서·타임아웃·폐기를
 * Android 없이 검증한다.
 */
class InterpreterAudioHoldTest {
    private fun chunk(size: Int, fill: Byte): ByteArray = ByteArray(size) { fill }

    @Test
    fun `a chunk is held and drained in the order it came in`() {
        val hold = InterpreterAudioHold()
        assertFalse(hold.holding)
        assertTrue(hold.hold(chunk(4, 1), nowMs = 1_000))
        assertTrue(hold.hold(chunk(6, 2), nowMs = 1_120))
        assertTrue(hold.holding)
        assertEquals(2, hold.chunkCount)
        assertEquals(10, hold.heldByteCount)
        // 첫 덩어리를 붙잡은 시각을 기억한다(타임아웃 기준).
        assertEquals(1_000L, hold.startedAtMs)

        val drained = hold.drain(InterpreterAudioHold.Reason.SPEAKER_RESOLVED)
        requireNotNull(drained)
        assertEquals(InterpreterAudioHold.Reason.SPEAKER_RESOLVED, drained.reason)
        assertEquals(listOf<Byte>(1, 1, 1, 1, 2, 2, 2, 2, 2, 2), drained.chunks.flatMap { it.toList() })
        assertEquals(10, drained.byteCount)
        // 비우고 나면 아무것도 남지 않는다(두 번 내보내지 않는다).
        assertFalse(hold.holding)
        assertEquals(0, hold.heldByteCount)
        assertEquals(0L, hold.startedAtMs)
        assertNull(hold.drain(InterpreterAudioHold.Reason.TIMEOUT))
    }

    @Test
    fun `the hold expires after the 2_5s cap and not before`() {
        val hold = InterpreterAudioHold()
        hold.hold(chunk(8, 0), nowMs = 5_000)
        // v9: v8 의 600ms 는 전사가 늦게 오는 발화에서 폰 스피커 폴백을 먼저 터뜨렸다 → 2.5초.
        assertFalse(hold.expired(nowMs = 5_600))
        assertFalse(hold.expired(nowMs = 7_499))
        assertEquals(1L, hold.waitMs(nowMs = 7_499))
        assertEquals(2_500L, hold.waitMs(nowMs = 5_000))
        // 2.5s 가 지나야 안전 폴백으로 내보낼 수 있다(그전에는 이어폰 방향을 계속 기다린다).
        assertTrue(hold.expired(nowMs = 7_500))
        assertEquals(0L, hold.waitMs(nowMs = 7_600))
    }

    @Test
    fun `the defaults are the v9 sizes`() {
        val hold = InterpreterAudioHold()
        assertEquals(2_500L, hold.maxHoldMs)
        assertEquals(240 * 1024, hold.maxHoldBytes)
    }

    @Test
    fun `two seconds of translation audio still waits for the speaker`() {
        // 24kHz PCM16 모노 = 48KB/s. 2초분(96KB)을 모아도 v9 상한(240KB) 아래라 시간 경계까지 기다린다.
        val hold = InterpreterAudioHold()
        hold.hold(chunk(48_000, 1), nowMs = 20_000)
        hold.hold(chunk(48_000, 2), nowMs = 20_500)
        assertFalse(hold.expired(nowMs = 22_400))
        assertTrue(hold.expired(nowMs = 22_500))
        assertEquals(96_000, hold.heldByteCount)
    }

    @Test
    fun `the 240KB byte cap flushes before the 2_5s cap`() {
        val hold = InterpreterAudioHold()
        hold.hold(chunk(240 * 1024 - 1, 0), nowMs = 30_000)
        assertFalse(hold.expired(nowMs = 30_001))
        hold.hold(chunk(1, 0), nowMs = 30_010)
        // 시간은 아직 남았지만(2.5초 전) 상한(240KB)에 닿았으니 기다리지 않는다.
        assertTrue(hold.expired(nowMs = 30_011))
    }

    @Test
    fun `an empty buffer never expires and a new hold restarts the timer`() {
        val hold = InterpreterAudioHold()
        assertFalse(hold.expired(nowMs = 10_000))
        assertEquals(0L, hold.waitMs(nowMs = 10_000))
        hold.hold(chunk(2, 0), nowMs = 10_000)
        hold.drain(InterpreterAudioHold.Reason.SPEAKER_RESOLVED)
        // 다음 교환은 자기 시각부터 다시 2.5초를 센다.
        hold.hold(chunk(2, 0), nowMs = 11_000)
        assertEquals(11_000L, hold.startedAtMs)
        assertFalse(hold.expired(nowMs = 13_490))
        assertTrue(hold.expired(nowMs = 13_500))
    }

    @Test
    fun `empty chunks are ignored and the byte cap flushes early`() {
        val hold = InterpreterAudioHold(maxHoldBytes = 12)
        assertFalse(hold.hold(ByteArray(0), nowMs = 1))
        assertFalse(hold.holding)
        hold.hold(chunk(8, 0), nowMs = 1_000)
        assertFalse(hold.expired(nowMs = 1_001))
        hold.hold(chunk(4, 0), nowMs = 1_010)
        // 시간(2.5초)은 남았지만 상한에 닿았으면 기다리지 않는다.
        assertTrue(hold.expired(nowMs = 1_011))
    }

    @Test
    fun `discarding reasons are told apart from playback reasons`() {
        assertTrue(InterpreterAudioHold.Reason.INTERRUPTED.discards)
        assertTrue(InterpreterAudioHold.Reason.STOPPED.discards)
        assertTrue(InterpreterAudioHold.Reason.DEACTIVATED.discards)
        assertFalse(InterpreterAudioHold.Reason.SPEAKER_RESOLVED.discards)
        assertFalse(InterpreterAudioHold.Reason.TIMEOUT.discards)
        assertFalse(InterpreterAudioHold.Reason.TURN_COMPLETE.discards)
    }

    @Test
    fun `clear drops everything without handing it back`() {
        val hold = InterpreterAudioHold()
        hold.hold(chunk(3, 7), nowMs = 100)
        hold.clear()
        assertFalse(hold.holding)
        assertNull(hold.drain(InterpreterAudioHold.Reason.DEACTIVATED))
    }

    @Test
    fun `only the split route with an earphone and an unknown speaker waits`() {
        // 화자를 모르면 기다린다: 그 덩어리가 상대 번역일 수 있고, 그때 폰 스피커로 나가면 안 된다.
        assertTrue(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.AUTO, speaker = null, headsetConnected = true))
        // 화자가 확정됐으면 기다릴 이유가 없다.
        assertFalse(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.AUTO, InterpreterSpeaker.ME, headsetConnected = true))
        assertFalse(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.AUTO, InterpreterSpeaker.PARTNER, headsetConnected = true))
        // 이어폰이 없으면 어차피 폰 스피커뿐이라 기다리지 않는다(지연만 늘어난다).
        assertFalse(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.AUTO, speaker = null, headsetConnected = false))
        // '모두 폰 스피커'·'모두 이어폰'은 화자와 무관하게 방향이 정해져 있다.
        assertFalse(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.SPEAKER_BOTH, speaker = null, headsetConnected = true))
        assertFalse(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.HEADSET, speaker = null, headsetConnected = true))
    }

    @Test
    fun `a held partner chunk ends up on the earphone once the speaker is known`() {
        // 붙잡아 둔 덩어리를 화자가 PARTNER 로 확정된 뒤 내보내면 이어폰으로 간다(버그 재현 → 수정 확인).
        val hold = InterpreterAudioHold()
        hold.hold(chunk(480, 3), nowMs = 0)
        assertTrue(InterpreterOutputRouting.waitsForSpeaker(InterpreterOutputRoute.AUTO, speaker = null, headsetConnected = true))
        val drained = hold.drain(InterpreterAudioHold.Reason.SPEAKER_RESOLVED)
        assertEquals(480, drained?.byteCount ?: -1)
        assertEquals(
            InterpreterOutputDevice.EARPHONE,
            InterpreterOutputRouting.device(InterpreterOutputRoute.AUTO, InterpreterSpeaker.PARTNER, headsetConnected = true),
        )
    }
}
