package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 64×64 MAD stillness detector behind 🌿 말없는 동행자's `[GAZE_FIXED]` (#1858). */
class GazeFixDetectorTest {

    private fun flat(value: Int): ByteArray = ByteArray(GazeFixFrame.SIZE) { value.toByte() }

    @Test
    fun `three seconds of the same view triggers exactly once`() {
        val detector = GazeFixDetector()
        var now = 1_000L
        detector.onFrame(flat(120), now)

        val events = mutableListOf<GazeFixDetector.Event>()
        // 500 ms apart: the stillness clock starts on the first comparison (t=1500) and fires at t=4500.
        repeat(10) {
            now += 500L
            events += detector.onFrame(flat(120), now)
        }
        assertEquals(1, events.count { it == GazeFixDetector.Event.GAZE_FIXED })
        assertFalse(detector.armed)
    }

    @Test
    fun `walking again re-arms after a second of movement`() {
        val detector = GazeFixDetector()
        var now = 1_000L
        detector.onFrame(flat(100), now)
        repeat(8) {
            now += 500L
            detector.onFrame(flat(100), now)
        }
        assertFalse(detector.armed)

        // A clearly different view (MAD 90 > 12) for one second re-arms the detector.
        now += 500L
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(flat(10), now))
        now += 500L
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(flat(10), now))
        now += 500L
        assertEquals(GazeFixDetector.Event.REARMED, detector.onFrame(flat(10), now))
        assertTrue(detector.armed)
    }

    @Test
    fun `a frame gap restarts the hold instead of counting the pause`() {
        val detector = GazeFixDetector()
        detector.onFrame(flat(80), 1_000L)
        detector.onFrame(flat(80), 1_500L)
        detector.onFrame(flat(80), 2_000L)
        // 4.5 s later the camera comes back on the same view: the pause is not a held gaze.
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(flat(80), 6_500L))
        assertEquals(0L, detector.stillDurationMs)

        var now = 6_500L
        var triggered = false
        repeat(8) {
            now += 500L
            if (detector.onFrame(flat(80), now) == GazeFixDetector.Event.GAZE_FIXED) triggered = true
        }
        assertTrue(triggered)
    }

    @Test
    fun `a small handheld wobble inside the threshold still counts as still`() {
        val detector = GazeFixDetector()
        var now = 0L
        var triggered = false
        for (index in 0..10) {
            now += 500L
            // Alternating ±3 grey levels: MAD 3, below the still threshold of 8.
            val value = if (index % 2 == 0) 100 else 103
            if (detector.onFrame(flat(value), now) == GazeFixDetector.Event.GAZE_FIXED) triggered = true
        }
        assertTrue(triggered)
        assertTrue(detector.lastMad <= GazeFixDetector.DEFAULT_STILL_THRESHOLD)
    }

    @Test
    fun `mean absolute difference is measured in 0 to 255`() {
        assertEquals(0, GazeFixDetector.meanAbsDiff(flat(0), flat(0)))
        assertEquals(255, GazeFixDetector.meanAbsDiff(flat(0), flat(255)))
        assertEquals(10, GazeFixDetector.meanAbsDiff(flat(100), flat(110)))
        // Signed bytes must not wrap: 0xFF is 255, not -1.
        assertEquals(255, GazeFixDetector.meanAbsDiff(ByteArray(4) { 0x00 }, ByteArray(4) { 0xFF.toByte() }))
    }

    @Test
    fun `a null or wrongly sized frame cannot fake a stop`() {
        val detector = GazeFixDetector()
        detector.onFrame(flat(50), 0L)
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(null, 500L))
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(ByteArray(10), 1_000L))
        detector.reset()
        assertTrue(detector.armed)
    }
}
