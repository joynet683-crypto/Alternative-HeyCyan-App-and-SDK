package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 🔋 무발화 자동 절전 + ⏱🖼 텔레메트리 (#2098): the idle clock, its choices and the badge text.
 * Pure Kotlin, so no Android runtime is needed.
 */
class LiveIdleSleepTest {

    @Test
    fun `only off, three and five minutes are offered`() {
        assertEquals(listOf(0, 3, 5), LiveIdleSleep.CHOICES)
        assertEquals("끔", LiveIdleSleep.label(0))
        assertEquals("3분", LiveIdleSleep.label(3))
        assertEquals("5분", LiveIdleSleep.label(5))
        assertEquals("🔋 무발화 자동 절전 (3분)", LiveIdleSleep.settingLabel(3))
        // A stored value the build never offered looks like the default, not like a broken timer.
        assertEquals(LiveIdleSleep.DEFAULT_MINUTES, LiveIdleSleep.sanitize(7))
        assertEquals(LiveIdleSleep.DEFAULT_MINUTES, LiveIdleSleep.sanitize(-1))
        assertEquals(0, LiveIdleSleep.sanitize(0))
    }

    @Test
    fun `the timer sleeps exactly after the configured silence`() {
        val timer = LiveIdleTimer.forMinutes(3)
        assertEquals(180_000L, timer.timeoutMs)
        // Nothing armed yet: a session that never started cannot sleep.
        assertFalse(timer.isIdle(atMs = 1_000_000L))

        timer.start(atMs = 1_000_000L)
        assertFalse(timer.isIdle(atMs = 1_000_000L + 179_999L))
        assertEquals(1L, timer.remainingMs(atMs = 1_000_000L + 179_999L))
        assertTrue(timer.isIdle(atMs = 1_000_000L + 180_000L))
        assertTrue(timer.isIdle(atMs = 1_000_000L + 400_000L))

        // User speech or Gemini audio restarts the clock.
        timer.onActivity(atMs = 1_000_000L + 179_000L)
        assertFalse(timer.isIdle(atMs = 1_000_000L + 350_000L))
        assertTrue(timer.isIdle(atMs = 1_000_000L + 179_000L + 180_000L))

        timer.clear()
        assertFalse(timer.isIdle(atMs = 2_000_000L))
    }

    @Test
    fun `turning the rule off disables the timer entirely`() {
        val off = LiveIdleTimer.forMinutes(0)
        assertEquals(0L, off.timeoutMs)
        assertFalse(off.isEnabled)
        off.start(atMs = 1_000L)
        assertFalse(off.isIdle(atMs = 10_000_000L))
        assertEquals(Long.MAX_VALUE, off.remainingMs(atMs = 10_000_000L))

        val five = LiveIdleTimer.forMinutes(5)
        assertEquals(300_000L, five.timeoutMs)
        assertTrue(five.isEnabled)
    }

    @Test
    fun `the badge reads as elapsed time and frames sent`() {
        assertEquals("00:00", LiveSessionTelemetry.clock(0))
        assertEquals("01:23", LiveSessionTelemetry.clock(83))
        assertEquals("10:05", LiveSessionTelemetry.clock(605))
        assertEquals("⏱ 01:23 · 🖼 12장", LiveSessionTelemetry.badge(83, 12))
        assertEquals("⏱ 00:00 · 🖼 0장", LiveSessionTelemetry.badge(0, 0))

        val snapshot = LiveTelemetrySnapshot(startedAtMs = 5_000_000L, framesSent = 3, active = true)
        assertEquals(83L, snapshot.elapsedSeconds(nowMs = 5_083_000L))
        assertEquals(0L, LiveTelemetrySnapshot().elapsedSeconds(nowMs = 9_999_999L))
    }
}
