package com.fersaiyan.cyanbridge.ai.live

/**
 * Conditional frame gating for AI 비서관 모드: the camera does not stream at 1 FPS all the time.
 * While the user is quiet a frame every [Intervals.idleMs] keeps the model's context current; from
 * the moment the local speech detector hears the user, frames go at [SPEECH_INTERVAL_MS].
 *
 * The idle cadence follows the selected [AssistantMode], so the settings screen needs no
 * "프레임 게이팅" switch: 기본 모드 balances battery and context, 점검 모드 watches the work at hand
 * more closely, 침묵 대기 saves power while the user is not talking.
 *
 * Pure functions only: the Live vision controller owns the frames and their timing.
 */
object GeminiLiveFrameGate {
    /** Idle / speech cadence for one assistant mode. */
    data class Intervals(val idleMs: Long, val speechMs: Long)

    /** 1 FPS while the user's speech/VAD is active, in every mode. */
    const val SPEECH_INTERVAL_MS = 1_000L

    /** 기본 모드: a balanced 4 s context refresh. */
    const val DEFAULT_IDLE_INTERVAL_MS = 4_000L

    /** 점검 모드: watch the equipment/procedure in front of the wearer every 2 s. */
    const val INSPECTION_IDLE_INTERVAL_MS = 2_000L

    /** 침묵 대기: the quietest cadence, 5 s. */
    const val PASSIVE_IDLE_INTERVAL_MS = 5_000L

    /** The automatic cadence for [mode]. */
    fun intervals(mode: AssistantMode): Intervals = when (mode) {
        AssistantMode.DEFAULT -> Intervals(DEFAULT_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.INSPECTION -> Intervals(INSPECTION_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.PASSIVE -> Intervals(PASSIVE_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
    }

    fun intervalMs(mode: AssistantMode, userSpeaking: Boolean): Long =
        if (userSpeaking) SPEECH_INTERVAL_MS else intervals(mode).idleMs

    /** True when the next frame is due; the first frame of a session always is. */
    fun isDue(nowMs: Long, lastFrameSentMs: Long, mode: AssistantMode, userSpeaking: Boolean): Boolean =
        lastFrameSentMs <= 0L || nowMs - lastFrameSentMs >= intervalMs(mode, userSpeaking)

    /** The cadence in words, for the status line and the help screen ("평소 4초 · 말할 때 1초"). */
    fun describe(mode: AssistantMode): String {
        val intervals = intervals(mode)
        return "평소 ${intervals.idleMs / 1_000}초 · 말할 때 ${intervals.speechMs / 1_000}초"
    }
}
