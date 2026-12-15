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

    /** 📖 초서 & 사색: the page or scene changes slowly, so the balanced 4 s is enough. */
    const val CHOSEO_IDLE_INTERVAL_MS = 4_000L

    /** 🌿 말없는 동행자: a walk changes the view quickly; 3 s keeps the model close to what is seen. */
    const val COMPANION_IDLE_INTERVAL_MS = 3_000L

    /** 🎧 팩트체크·용어 귓속말: a meeting/lecture slide or face changes slowly; 5 s is enough. */
    const val WHISPER_IDLE_INTERVAL_MS = 5_000L

    /**
     * 📚 수학·영어 문제 풀이: the page is held still while the 2.5 s gaze check runs, so 2 s keeps a
     * sharp, current frame of the problem in the session at all times.
     */
    const val STUDY_IDLE_INTERVAL_MS = 2_000L

    /**
     * 🎨 그림 도슨트: the gallery walk changes the view quickly and a 3 s hold starts the narration, so
     * a frame every 3 s keeps the work being described current in the session.
     */
    const val DOCENT_IDLE_INTERVAL_MS = 3_000L

    /**
     * 🎓 과외 (P15): a marked word or sentence is small, and the pen stops only for a moment, so the
     * tutor mode keeps a fresh frame every 1.5 s while the page is being read.
     */
    const val TUTOR_IDLE_INTERVAL_MS = 1_500L

    /**
     * 📝 회의·칠판 요약 (P19): a whiteboard or agenda is read once, then barely changes, so a 3 s frame
     * is enough to keep the text current without spending tokens on a still room.
     */
    const val MEETING_IDLE_INTERVAL_MS = 3_000L

    /** The automatic cadence for [mode]. */
    fun intervals(mode: AssistantMode): Intervals = when (mode) {
        AssistantMode.DEFAULT -> Intervals(DEFAULT_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.INSPECTION -> Intervals(INSPECTION_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.PASSIVE -> Intervals(PASSIVE_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.CHOSEO -> Intervals(CHOSEO_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.SILENT_COMPANION -> Intervals(COMPANION_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.WHISPER_FACT_CHECK -> Intervals(WHISPER_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.STUDY_TUTOR -> Intervals(STUDY_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.ART_DOCENT -> Intervals(DOCENT_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.TUTOR_COACH -> Intervals(TUTOR_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
        AssistantMode.MEETING_SUMMARY -> Intervals(MEETING_IDLE_INTERVAL_MS, SPEECH_INTERVAL_MS)
    }

    fun intervalMs(mode: AssistantMode, userSpeaking: Boolean): Long =
        if (userSpeaking) SPEECH_INTERVAL_MS else intervals(mode).idleMs

    /** True when the next frame is due; the first frame of a session always is. */
    fun isDue(nowMs: Long, lastFrameSentMs: Long, mode: AssistantMode, userSpeaking: Boolean): Boolean =
        lastFrameSentMs <= 0L || nowMs - lastFrameSentMs >= intervalMs(mode, userSpeaking)

    /** The cadence in words, for the status line and the help screen ("평소 4초 · 말할 때 1초"). */
    fun describe(mode: AssistantMode): String {
        val intervals = intervals(mode)
        return "평소 ${seconds(intervals.idleMs)} · 말할 때 ${seconds(intervals.speechMs)}"
    }

    /** `4초`, `2.5초` or `1.5초` — 🎓 과외 holds a frame every 1.5 s, which must not read as "1초". */
    fun seconds(ms: Long): String =
        if (ms % 1_000L == 0L) "${ms / 1_000}초" else String.format(java.util.Locale.US, "%.1f초", ms / 1_000.0)
}
