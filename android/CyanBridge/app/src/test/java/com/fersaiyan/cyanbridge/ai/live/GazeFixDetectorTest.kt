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

    // ── 📚 수학·영어 문제 풀이 (#2004): the same detector at a 2.5 s hold ─────────────────────

    @Test
    fun `study mode triggers after two and a half seconds`() {
        val detector = GazeFixDetector(holdMs = GazeFixDetector.STUDY_HOLD_MS)
        var now = 1_000L
        detector.onFrame(flat(120), now)

        val events = mutableListOf<GazeFixDetector.Event>()
        // 500 ms apart: the stillness clock starts at t=1500, so 2.5 s is reached at t=4000.
        repeat(6) {
            now += 500L
            events += detector.onFrame(flat(120), now)
        }
        assertEquals(GazeFixDetector.Event.NONE, events.first())
        assertEquals(1, events.count { it == GazeFixDetector.Event.GAZE_FIXED })
        assertFalse(detector.armed)
    }

    @Test
    fun `the default narrator hold does not fire at two and a half seconds`() {
        val detector = GazeFixDetector()
        var now = 1_000L
        detector.onFrame(flat(120), now)

        val events = mutableListOf<GazeFixDetector.Event>()
        repeat(5) {
            now += 500L
            events += detector.onFrame(flat(120), now)
        }
        // 2.0 s of stillness: not yet the narrator's 3 s hold.
        assertEquals(0, events.count { it == GazeFixDetector.Event.GAZE_FIXED })
        now += 500L
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(flat(120), now))
        now += 500L
        assertEquals(GazeFixDetector.Event.GAZE_FIXED, detector.onFrame(flat(120), now))
    }

    @Test
    fun `each mode asks for its own hold`() {
        assertEquals(2_500L, GazeFixDetector.holdMsFor(AssistantMode.STUDY_TUTOR))
        assertEquals(3_000L, GazeFixDetector.holdMsFor(AssistantMode.SILENT_COMPANION))
        assertEquals(3_000L, GazeFixDetector.holdMsFor(AssistantMode.ART_DOCENT))
        assertEquals(3_000L, GazeFixDetector.holdMsFor(AssistantMode.DEFAULT))
    }

    @Test
    fun `switching to the study hold mid-stream restarts the hold`() {
        val detector = GazeFixDetector()
        var now = 1_000L
        detector.onFrame(flat(120), now)
        // 1.5 s of stillness at the 3 s hold: nothing fires yet.
        repeat(3) {
            now += 500L
            assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(flat(120), now))
        }

        detector.holdMs = GazeFixDetector.holdMsFor(AssistantMode.STUDY_TUTOR)
        var event = GazeFixDetector.Event.NONE
        repeat(6) {
            now += 500L
            event = detector.onFrame(flat(120), now)
        }
        assertEquals(GazeFixDetector.Event.GAZE_FIXED, event)
    }

    @Test
    fun `the study request names the signal and the save tool`() {
        assertTrue(GazeFixText.REQUEST_STUDY.startsWith("[GAZE_FIXED_STUDY]"))
        assertTrue(GazeFixText.REQUEST_STUDY.contains("2.5초"))
        assertTrue(GazeFixText.REQUEST_STUDY.contains("save_study_solution"))
        assertEquals("📚 시선 고정 · 문제 풀이 요청", GazeFixText.STATUS_STUDY)
    }

    // ── 🎨 그림 도슨트 (P13): the same detector at the 3 s hold ─────────────────────────────

    @Test
    fun `the art docent triggers at three seconds and only once`() {
        val detector = GazeFixDetector(holdMs = GazeFixDetector.holdMsFor(AssistantMode.ART_DOCENT))
        var now = 1_000L
        detector.onFrame(flat(120), now)

        val events = mutableListOf<GazeFixDetector.Event>()
        repeat(7) {
            now += 500L
            events += detector.onFrame(flat(120), now)
        }
        // 2.5 s of stillness does not fire the docent's 3 s hold; the 3 s frame does.
        assertEquals(0, events.take(6).count { it == GazeFixDetector.Event.GAZE_FIXED })
        assertEquals(1, events.count { it == GazeFixDetector.Event.GAZE_FIXED })
        assertFalse(detector.armed)
    }

    @Test
    fun `the docent request names the signal, the hold and the no-guess rule`() {
        assertTrue(GazeFixText.REQUEST_DOCENT.startsWith("[GAZE_FIXED_DOCENT]"))
        assertTrue(GazeFixText.REQUEST_DOCENT.contains("3초"))
        assertTrue(GazeFixText.REQUEST_DOCENT.contains("도슨트"))
        assertTrue(GazeFixText.REQUEST_DOCENT.contains("20~30초"))
        assertTrue(GazeFixText.REQUEST_DOCENT.contains("지어내지 말고"))
        assertEquals("🎨 시선 고정 · 그림 해설 요청", GazeFixText.STATUS_DOCENT)
    }

    // ── 🎓 고등학생 1:1 과외 (P15): the short 1.5 s pen-mark hold ───────────────────────────────

    @Test
    fun `the tutor mode fires on a short one and a half second hold`() {
        val detector = GazeFixDetector(holdMs = GazeFixDetector.holdMsFor(AssistantMode.TUTOR_COACH))
        assertEquals(GazeFixDetector.TUTOR_HOLD_MS, detector.holdMs)
        var now = 1_000L
        detector.onFrame(flat(120), now)

        val events = mutableListOf<GazeFixDetector.Event>()
        repeat(2) {
            now += 500L
            events += detector.onFrame(flat(120), now)
        }
        // 1.0 s of stillness is not enough for the tutor's 1.5 s hold.
        assertEquals(0, events.count { it == GazeFixDetector.Event.GAZE_FIXED })

        now += 500L
        assertEquals(GazeFixDetector.Event.GAZE_FIXED, detector.onFrame(flat(120), now))
        now += 500L
        // It fired once: the same mark is not read again until the view moves.
        assertEquals(GazeFixDetector.Event.NONE, detector.onFrame(flat(120), now))
    }

    @Test
    fun `the tutor signals name the mark check and the pen double tap`() {
        assertTrue(TutorMarkText.REQUEST_MARK.startsWith("[TUTOR_MARK_CHECK]"))
        assertTrue(TutorMarkText.REQUEST_MARK.contains("밑줄"))
        assertTrue(TutorMarkText.REQUEST_MARK.contains("동그라미"))
        assertTrue(TutorMarkText.REQUEST_MARK.contains("3단계 힌트"))
        assertTrue(TutorMarkText.REQUEST_TAP.startsWith("[PEN_DOUBLE_TAP]"))
        assertTrue(TutorMarkText.REQUEST_TAP.contains("톡톡"))
        assertEquals("🎓 펜 표시 감지 · 단어·문장 해설", TutorMarkText.STATUS_MARK)
        assertEquals("🎓 펜 톡톡 감지 · 해설 요청", TutorMarkText.STATUS_TAP)
        assertEquals(6_000L, TutorMarkText.MARK_COOLDOWN_MS)
    }
}
