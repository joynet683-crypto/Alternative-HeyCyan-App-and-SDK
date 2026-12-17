package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 🛡️ API 과금 가드레일 (v5, 2026-12-17) — 성종님 걱정: "Live 창을 닫지 않거나 오래 켜 두어 예상치 못한 API
 * 과금이 생기는 것".
 *
 * Two things this file owns:
 *
 * 1. **세션 시간 제한** — the user picks, in `Gemini 직접 연결` settings or on the Live screen, one of
 *    [TIME_CHOICES]: 10 minutes **알림 only** (the default), 15 minutes **자동 종료**, or 무제한. The
 *    Live screen counts the running session's wall clock and raises [TimeGuard.ALERT] once at the
 *    chosen minute; with a stop limit it raises [TimeGuard.STOPPED] at the limit and the screen ends
 *    the session itself.
 * 2. **추정 토큰/요금** — the same clock turns into an order-of-magnitude estimate of what the session
 *    has cost so far, so the top pill can say `⏱ 12:30 · ≈₩41` instead of only how long it ran.
 *
 * The estimate is deliberately labelled **추정**: it is computed from the published Gemini Live API
 * rates and the usual token-per-second figures, not from the invoice. Every constant below is one
 * number to change when the rates move.
 */
object LiveCostGuard {
    /** 10분이 지나면 알림만 — the default, and what a fresh install starts with. */
    const val TIME_ALERT_10 = 10

    /** 15분이 지나면 자동 종료. */
    const val TIME_STOP_15 = 15

    /** 시간 제한 없음. */
    const val TIME_UNLIMITED = 0

    /** The choices the settings row and the Live screen offer, in order (0 = 무제한). */
    val TIME_CHOICES: List<Int> = listOf(TIME_ALERT_10, TIME_STOP_15, TIME_UNLIMITED)

    /** 화면을 나간 뒤 몇 분이면 일반 모드의 Live를 스스로 끌지 (0 = 끔). */
    const val BACKGROUND_OFF = 0

    /** The background choices: 끔 / 3분 / 5분. */
    val BACKGROUND_CHOICES: List<Int> = listOf(BACKGROUND_OFF, 3, 5)

    /** A fresh install alerts at 10 minutes and closes a backgrounded session after 5. */
    const val DEFAULT_TIME_MINUTES = TIME_ALERT_10
    const val DEFAULT_BACKGROUND_MINUTES = 5

    private const val PREFS = "gemini_pocket_guard"
    private const val KEY_TIME_MINUTES = "session_time_limit_minutes"
    private const val KEY_BACKGROUND_MINUTES = "background_stop_minutes"

    // ── Published rates (USD per 1M tokens, Gemini Live native-audio, 2026-12) ──────────────────
    /** Audio input: $3.00 / 1M tokens. */
    const val USD_PER_M_AUDIO_IN = 3.0

    /** Audio output: $12.00 / 1M tokens. */
    const val USD_PER_M_AUDIO_OUT = 12.0

    /** Video / image input: $3.00 / 1M tokens. */
    const val USD_PER_M_VIDEO_IN = 3.0

    /** Live API audio is about 32 tokens per second of speech (input and output). */
    const val AUDIO_TOKENS_PER_SECOND = 32.0

    /** One shared frame (720×1280 or 540-wide screen) is about 258 image tokens. */
    const val TOKENS_PER_FRAME = 258.0

    /** Not every second of a session carries Gemini's voice; this is the share the estimate assumes. */
    const val MODEL_SPEECH_SHARE = 0.4

    /**
     * A display-only exchange rate for the 원 estimate. The app never charges anything in KRW; the
     * Google bill is in USD, so this line exists to make the number feel like money and says so.
     */
    const val KRW_PER_USD = 1_400.0

    fun timeLimitMinutes(context: Context): Int {
        val stored = prefs(context).getInt(KEY_TIME_MINUTES, DEFAULT_TIME_MINUTES)
        return if (stored in TIME_CHOICES) stored else DEFAULT_TIME_MINUTES
    }

    fun setTimeLimitMinutes(context: Context, minutes: Int) {
        val clean = if (minutes in TIME_CHOICES) minutes else DEFAULT_TIME_MINUTES
        prefs(context).edit().putInt(KEY_TIME_MINUTES, clean).apply()
    }

    fun backgroundMinutes(context: Context): Int {
        val stored = prefs(context).getInt(KEY_BACKGROUND_MINUTES, DEFAULT_BACKGROUND_MINUTES)
        return if (stored in BACKGROUND_CHOICES) stored else DEFAULT_BACKGROUND_MINUTES
    }

    fun setBackgroundMinutes(context: Context, minutes: Int) {
        val clean = if (minutes in BACKGROUND_CHOICES) minutes else DEFAULT_BACKGROUND_MINUTES
        prefs(context).edit().putInt(KEY_BACKGROUND_MINUTES, clean).apply()
    }

    /** `10분 알림`, `15분 자동 종료`, `무제한`. */
    fun timeLabel(minutes: Int): String = when (minutes) {
        TIME_UNLIMITED -> "무제한"
        TIME_STOP_15 -> "${TIME_STOP_15}분 자동 종료"
        else -> "${TIME_ALERT_10}분 알림"
    }

    /** `끔`, `3분`, `5분`. */
    fun backgroundLabel(minutes: Int): String = if (minutes <= 0) "끔" else "${minutes}분"

    /** `🛡️ 세션 시간 제한 (10분 알림)` — the settings label. */
    fun settingLabel(minutes: Int): String = "🛡️ 세션 시간 제한 (${timeLabel(minutes)})"

    /** `📴 백그라운드 자동 종료 (5분)` — the settings label. */
    fun backgroundSettingLabel(minutes: Int): String =
        if (minutes <= 0) "📴 백그라운드 자동 종료 (끔)" else "📴 백그라운드 자동 종료 (${minutes}분 뒤)"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ── 추정 토큰·요금 ─────────────────────────────────────────────────────────────────────

    /** What a session has likely spent so far, in tokens and in the two currencies the pill shows. */
    data class Estimate(
        val seconds: Long,
        val frames: Int,
        val inputAudioTokens: Long,
        val outputAudioTokens: Long,
        val frameTokens: Long,
        val usd: Double,
    ) {
        val totalTokens: Long get() = inputAudioTokens + outputAudioTokens + frameTokens
        val krw: Long get() = (usd * KRW_PER_USD).roundToLong()

        /** `≈2.4k tok` — compact enough for the top pill (k below 10k, then M). */
        val tokensLabel: String
            get() = when {
                totalTokens >= 1_000_000L -> String.format(Locale.US, "≈%.1fM tok", totalTokens / 1_000_000.0)
                totalTokens >= 10_000L -> String.format(Locale.US, "≈%.0fk tok", totalTokens / 1_000.0)
                totalTokens >= 1_000L -> String.format(Locale.US, "≈%.1fk tok", totalTokens / 1_000.0)
                else -> "≈${totalTokens} tok"
            }

        /** `≈₩41` — the estimate in won, the way the user thinks about the money. */
        val krwLabel: String get() = "≈₩${formatKrw(krw)}"
    }

    /** The session's estimate from its wall clock and the frames it actually sent. */
    fun estimate(seconds: Long, frames: Int): Estimate {
        val safeSeconds = seconds.coerceAtLeast(0L)
        val input = (safeSeconds * AUDIO_TOKENS_PER_SECOND).roundToLong()
        val output = (safeSeconds * AUDIO_TOKENS_PER_SECOND * MODEL_SPEECH_SHARE).roundToLong()
        val frameTokens = (frames.coerceAtLeast(0) * TOKENS_PER_FRAME).roundToLong()
        val usd = input / 1_000_000.0 * USD_PER_M_AUDIO_IN +
            output / 1_000_000.0 * USD_PER_M_AUDIO_OUT +
            frameTokens / 1_000_000.0 * USD_PER_M_VIDEO_IN
        return Estimate(
            seconds = safeSeconds,
            frames = frames.coerceAtLeast(0),
            inputAudioTokens = input,
            outputAudioTokens = output,
            frameTokens = frameTokens,
            usd = usd,
        )
    }

    /** `≈₩41`, `≈₩3,200`. */
    fun formatKrw(krw: Long): String = String.format(Locale.KOREA, "%,d", krw)

    /** `⏱ 12:30 · 🖼 12 · ≈₩41` — the top pill's whole text, kept short enough for the header corner. */
    fun badge(seconds: Long, frames: Int): String {
        val estimate = estimate(seconds, frames)
        return "⏱ ${LiveSessionTelemetry.clock(seconds)} · 🖼 $frames · ${estimate.krwLabel}"
    }

    /** The sentence a notification carries, so a long session is visible outside the app. */
    fun detailLine(seconds: Long, frames: Int): String = buildString {
        append("⏱ ${LiveSessionTelemetry.clock(seconds)} 경과")
        val estimate = estimate(seconds, frames)
        append(" · ${estimate.tokensLabel} · ${estimate.krwLabel}")
    }

    /** `≈$0.03` — the same estimate in dollars, for the settings screen's explanation. */
    fun usdLabel(seconds: Long, frames: Int): String =
        String.format(Locale.US, "≈$%.2f", estimate(seconds, frames).usd)

    // ── 세션 시간 제한 ─────────────────────────────────────────────────────────────────────

    /** What the time guard says about a running session. */
    enum class TimeGuard {
        /** Nothing to say yet. */
        NONE,

        /** 1분 안에 제한에 닿는다 — "곧 종료됩니다". */
        SOON,

        /** The alert minute passed (10분 알림 or the run-up to 자동 종료). */
        ALERT,

        /** The auto-stop minute passed: the screen ends the session. */
        STOPPED,
    }

    data class TimeState(
        val guard: TimeGuard,
        /** The message to show, "" when [guard] is [TimeGuard.NONE]. */
        val line: String,
        /** True when the session should be closed now. */
        val stopNow: Boolean,
    )

    /**
     * The guard for [seconds] of a session with [limitMinutes]. `무제한` (0) never speaks.
     *
     * - 10분 알림: ALERT from 10:00 on, once (the caller remembers it said so).
     * - 15분 자동 종료: SOON from 14:00, ALERT from 10:00, STOPPED from 15:00.
     */
    fun timeState(seconds: Long, limitMinutes: Int): TimeState {
        if (limitMinutes <= 0) return TimeState(TimeGuard.NONE, "", stopNow = false)
        val limit = limitMinutes * 60L
        val autoStop = limitMinutes == TIME_STOP_15
        val left = limit - seconds
        return when {
            autoStop && seconds >= limit -> TimeState(
                TimeGuard.STOPPED,
                "🛡️ ${limitMinutes}분이 되어 Live를 자동 종료합니다. (${estimate(seconds, 0).krwLabel} 추정)",
                stopNow = true,
            )
            autoStop && left <= 60 -> TimeState(
                TimeGuard.SOON,
                "🛡️ ${limitMinutes}분 자동 종료까지 ${left.coerceAtLeast(1)}초 남았습니다.",
                stopNow = false,
            )
            seconds >= limit -> TimeState(
                TimeGuard.ALERT,
                "🛡️ ${limitMinutes}분이 지났습니다 · ${estimate(seconds, 0).krwLabel} 추정 · 계속 쓰려면 그대로 두고, 그만하려면 중지를 누르세요.",
                stopNow = false,
            )
            autoStop && left <= 120 -> TimeState(
                TimeGuard.SOON,
                "🛡️ ${limitMinutes}분 자동 종료까지 ${(left + 59) / 60}분 남았습니다.",
                stopNow = false,
            )
            else -> TimeState(TimeGuard.NONE, "", stopNow = false)
        }
    }
}
