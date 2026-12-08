package com.fersaiyan.cyanbridge.ai.live

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the Live screen's ⏱🖼 badge shows: how long this session has run and how many frames it sent. */
data class LiveTelemetrySnapshot(
    /** Wall clock when the session began listening; 0 while nothing is running. */
    val startedAtMs: Long = 0L,
    /** Frames (camera stills, gated context frames, manual photos) this session handed to Gemini. */
    val framesSent: Int = 0,
    val active: Boolean = false,
) {
    /** Whole seconds this session has been listening. */
    fun elapsedSeconds(nowMs: Long = System.currentTimeMillis()): Long =
        if (startedAtMs <= 0L) 0L else ((nowMs - startedAtMs) / 1_000L).coerceAtLeast(0L)
}

/**
 * API·배터리 사용량 텔레메트리 (#2098): the session-wide counters behind the Live screen's compact
 * `⏱ 01:23 · 🖼 12장` pill. One session owns it at a time: [start] on the first listening event,
 * [frameSent] from the client whenever a JPEG actually goes out, [stop] when the session ends.
 */
object LiveSessionTelemetry {
    private val _state = MutableStateFlow(LiveTelemetrySnapshot())
    val state: StateFlow<LiveTelemetrySnapshot> = _state.asStateFlow()

    /** A session began (or resumed after reconnecting without losing its clock). */
    fun start(atMs: Long = System.currentTimeMillis()) = _state.update { current ->
        if (current.active && current.startedAtMs > 0L) current.copy(active = true)
        else LiveTelemetrySnapshot(startedAtMs = atMs, framesSent = 0, active = true)
    }

    /** One frame left this phone for Gemini. */
    fun frameSent() = _state.update { current ->
        if (current.active) current.copy(framesSent = current.framesSent + 1) else current
    }

    /** The session ended: the badge disappears, the next session starts from zero. */
    fun stop() = _state.update { LiveTelemetrySnapshot() }

    /** `01:23` — minutes and seconds, zero padded. */
    fun clock(seconds: Long): String = String.format(
        Locale.US,
        "%02d:%02d",
        (seconds / 60).coerceAtLeast(0),
        (seconds % 60).coerceAtLeast(0),
    )

    /** `⏱ 01:23 · 🖼 12장` — the pill's whole text. */
    fun badge(seconds: Long, framesSent: Int): String = "⏱ ${clock(seconds)} · 🖼 ${framesSent}장"
}
