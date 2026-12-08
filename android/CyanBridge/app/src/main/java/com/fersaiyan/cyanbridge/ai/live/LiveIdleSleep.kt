package com.fersaiyan.cyanbridge.ai.live

/**
 * 🔋 무발화 자동 절전 (#2098): a Live session costs Gemini quota and glasses/phone battery while it
 * merely streams a microphone, so after the user has neither spoken ([AssistantSecretary] mode's VAD)
 * nor heard Gemini for the chosen time the session closes itself and says why.
 *
 * The user picks 끔(0) / 3분 / 5분 in 설정 → Gemini 직접 연결; 3 minutes is the default. The timing
 * itself is [LiveIdleTimer], kept free of Android so the boundary can be unit-tested.
 */
object LiveIdleSleep {
    /** The idle minutes a fresh install starts with. */
    const val DEFAULT_MINUTES: Int = 3

    /** The choices the settings row offers, in order (0 = 끔). */
    val CHOICES: List<Int> = listOf(0, 3, 5)

    /** What the user sees on the chip. */
    fun label(minutes: Int): String = when (sanitize(minutes)) {
        0 -> "끔"
        else -> "${sanitize(minutes)}분"
    }

    /** `🔋 무발화 자동 절전 (3분)` — the settings label for [minutes]. */
    fun settingLabel(minutes: Int): String = "🔋 무발화 자동 절전 (${label(minutes)})"

    /** Anything outside the offered choices falls back to the default, so a stored 7 never sticks. */
    fun sanitize(minutes: Int): Int = if (minutes in CHOICES) minutes else DEFAULT_MINUTES

    /** The sentence the session says/announces when it sleeps. */
    const val NOTICE: String = "대화가 없어 절전을 위해 Live를 자동 종료했습니다."

    /** How often the session checks the clock: one check a minute is plenty for a 3–5 minute rule. */
    const val CHECK_INTERVAL_MS: Long = 30_000L
}

/**
 * The idle clock of one Live session: [onActivity] whenever the user speaks or Gemini answers, and
 * [isIdle] once nothing has happened for [timeoutMs]. A timeout of 0 means the rule is off.
 */
class LiveIdleTimer(
    val timeoutMs: Long,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** When the session last had user speech or Gemini audio; 0 before the first activity. */
    var lastActivityMs: Long = 0L
        private set

    /** Arms the clock: the session just started and nothing has happened yet. */
    fun start(atMs: Long = nowMs()) {
        lastActivityMs = atMs
    }

    /** The user spoke, Gemini started speaking, or a turn completed. */
    fun onActivity(atMs: Long = nowMs()) {
        if (lastActivityMs > 0L) lastActivityMs = atMs
    }

    /** Silences the clock (session stopped, or the rule is off). */
    fun clear() {
        lastActivityMs = 0L
    }

    val isEnabled: Boolean get() = timeoutMs > 0L

    /** Milliseconds left before the session would sleep; 0 once it is due. */
    fun remainingMs(atMs: Long = nowMs()): Long {
        if (!isEnabled || lastActivityMs <= 0L) return Long.MAX_VALUE
        return (timeoutMs - (atMs - lastActivityMs)).coerceAtLeast(0L)
    }

    /** True when the rule is on, the clock is armed, and nothing happened for [timeoutMs]. */
    fun isIdle(atMs: Long = nowMs()): Boolean = isEnabled && lastActivityMs > 0L && atMs - lastActivityMs >= timeoutMs

    companion object {
        /** A timer for the stored minutes, or a disabled one for 끔. */
        fun forMinutes(minutes: Int): LiveIdleTimer =
            LiveIdleTimer(LiveIdleSleep.sanitize(minutes) * 60_000L)
    }
}
