package com.fersaiyan.cyanbridge.ai.live

/**
 * Conditional frame gating for AI 비서관 모드 (Phase 1): the glasses' camera does not stream at 1 FPS
 * all the time. While the user is quiet a frame every [IDLE_INTERVAL_MS] keeps the model's context
 * current; from the moment the local speech detector hears the user, frames go at [SPEECH_INTERVAL_MS].
 *
 * Pure functions only: the Live vision controller owns the frames and their timing.
 */
object GeminiLiveFrameGate {
    /** Low-frequency context while nobody speaks (the user's roadmap: 3~5 s). */
    const val IDLE_INTERVAL_MS = 4_000L

    /** 1 FPS while the user's speech/VAD is active. */
    const val SPEECH_INTERVAL_MS = 1_000L

    fun intervalMs(userSpeaking: Boolean): Long =
        if (userSpeaking) SPEECH_INTERVAL_MS else IDLE_INTERVAL_MS

    /** True when the next frame is due; the first frame of a session always is. */
    fun isDue(nowMs: Long, lastFrameSentMs: Long, userSpeaking: Boolean): Boolean =
        lastFrameSentMs <= 0L || nowMs - lastFrameSentMs >= intervalMs(userSpeaking)
}
