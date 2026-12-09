package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 🎓 고등학생 1:1 과외 (P15): the pen tapped twice on the page ("두번 톡톡") is two short, sharp energy
 * peaks 150~600 ms apart. A single tap, speech or a rustle must never fire it.
 */
class PenDoubleTapDetectorTest {

    /** One 40 ms PCM16-LE chunk with a constant absolute amplitude. */
    private fun pcm(amplitude: Int): ByteArray {
        val samples = 640
        val out = ByteArray(samples * 2)
        for (index in 0 until samples) {
            val sample = if (index % 2 == 0) amplitude else -amplitude
            out[index * 2] = (sample and 0xff).toByte()
            out[index * 2 + 1] = ((sample shr 8) and 0xff).toByte()
        }
        return out
    }

    private val quiet = pcm(60)
    private val tap = pcm(4_000)

    @Test
    fun `two short peaks 240 ms apart fire once`() {
        val detector = PenDoubleTapDetector()
        // A quiet background first, so the tap is judged against a real floor.
        var now = 0L
        repeat(10) {
            now += 40L
            assertFalse(detector.offerPcm16Le(quiet, now))
        }
        assertFalse(detector.offerPcm16Le(tap, now))
        now += 40L
        assertFalse(detector.offerPcm16Le(quiet, now))
        now += 160L
        assertTrue(detector.offerPcm16Le(tap, now))
        // The same pair is not counted twice.
        now += 40L
        assertFalse(detector.offerPcm16Le(quiet, now))
    }

    @Test
    fun `one tap alone never fires`() {
        val detector = PenDoubleTapDetector()
        var now = 0L
        repeat(5) { now += 40L; detector.offerPcm16Le(quiet, now) }
        assertFalse(detector.offerPcm16Le(tap, now))
        repeat(20) { now += 40L; assertFalse(detector.offerPcm16Le(quiet, now)) }
    }

    @Test
    fun `two taps too far apart do not count as a double tap`() {
        val detector = PenDoubleTapDetector()
        var now = 0L
        repeat(5) { now += 40L; detector.offerPcm16Le(quiet, now) }
        assertFalse(detector.offerPcm16Le(tap, now))
        now += 40L
        assertFalse(detector.offerPcm16Le(quiet, now))
        // 1 s later: a separate tap, not the second half of "톡톡".
        now += 1_000L
        assertFalse(detector.offerPcm16Le(tap, now))
    }

    @Test
    fun `a long loud run is a rustle or a voice, not a tap`() {
        val detector = PenDoubleTapDetector()
        var now = 0L
        repeat(5) { now += 40L; detector.offerPcm16Le(quiet, now) }
        // Six loud chunks in a row: too long to be a pen tap, so it cannot start a pair.
        repeat(6) {
            detector.offerPcm16Le(tap, now)
            now += 40L
        }
        detector.offerPcm16Le(quiet, now)
        now += 240L
        assertFalse(detector.offerPcm16Le(tap, now))
    }

    @Test
    fun `a second double tap inside the cooldown is ignored`() {
        val detector = PenDoubleTapDetector()
        var now = 0L
        repeat(5) { now += 40L; detector.offerPcm16Le(quiet, now) }
        assertFalse(detector.offerPcm16Le(tap, now))
        now += 40L
        detector.offerPcm16Le(quiet, now)
        now += 240L
        assertTrue(detector.offerPcm16Le(tap, now))

        now += 40L
        detector.offerPcm16Le(quiet, now)
        now += 1_000L
        assertFalse(detector.offerPcm16Le(tap, now))
        now += 40L
        detector.offerPcm16Le(quiet, now)
        now += 240L
        assertFalse(detector.offerPcm16Le(tap, now))
    }

    @Test
    fun `reset clears the background and the pending first tap`() {
        val detector = PenDoubleTapDetector()
        var now = 0L
        repeat(5) { now += 40L; detector.offerPcm16Le(quiet, now) }
        assertFalse(detector.offerPcm16Le(tap, now))
        detector.reset()
        now += 40L
        detector.offerPcm16Le(quiet, now)
        now += 240L
        // The first tap belonged to the previous session, so this is only a new first tap.
        assertFalse(detector.offerPcm16Le(tap, now))
        assertEquals(4_000, detector.lastMeanAbs)
    }
}
