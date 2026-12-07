package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Hands-free state feedback for AI 비서관 모드 (Phase 1): one short, distinct sound and haptic pattern
 * per state, so the user knows whether the microphone is live, the secretary is standing by, or a
 * tool is working without looking at the phone.
 *
 * - mic active: one high short beep, light tap
 * - secretary standby: one low short beep, very light tap
 * - tool executing (memo/shorts/mode): two-tone acknowledgement, double tap
 *
 * Silent when the mode is off, when the user turned feedback off, or in 침묵 대기 모드 (nothing should
 * beep while the secretary is meant to stay quiet). The tone generator is created on first use and
 * shared for the process; a failure to create it only loses the beep, never the session.
 */
object AssistantFeedback {
    private const val TAG = "AssistantFeedback"
    private const val VOLUME_PERCENT = 70
    private const val MIC_TONE_MS = 60
    private const val STANDBY_TONE_MS = 90
    private const val WORK_TONE_MS = 70

    @Volatile
    private var tone: ToneGenerator? = null

    fun micActive(context: Context) =
        play(context, ToneGenerator.TONE_PROP_BEEP, MIC_TONE_MS, longArrayOf(0L, 18L))

    fun standby(context: Context) =
        play(context, ToneGenerator.TONE_PROP_BEEP2, STANDBY_TONE_MS, longArrayOf(0L, 12L))

    fun working(context: Context) =
        play(context, ToneGenerator.TONE_PROP_ACK, WORK_TONE_MS, longArrayOf(0L, 20L, 70L, 20L))

    fun modeChanged(context: Context) =
        play(context, ToneGenerator.TONE_PROP_PROMPT, WORK_TONE_MS, longArrayOf(0L, 15L, 60L, 15L))

    fun memoStored(context: Context) =
        play(context, ToneGenerator.TONE_PROP_ACK, WORK_TONE_MS, longArrayOf(0L, 25L))

    private fun play(context: Context, toneType: Int, durationMs: Int, vibration: LongArray?): Unit {
        if (!AssistantSecretary.feedbackAudible(context)) return
        val appContext = context.applicationContext
        runCatching { generator()?.startTone(toneType, durationMs) }
            .onFailure { Log.w(TAG, "Beep skipped: ${it.javaClass.simpleName}") }
        vibration?.let { pattern -> runCatching { vibrate(appContext, pattern) } }
    }

    private fun generator(): ToneGenerator? {
        tone?.let { return it }
        val created = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, VOLUME_PERCENT) }
            .onFailure { Log.w(TAG, "ToneGenerator unavailable: ${it.javaClass.simpleName}") }
            .getOrNull()
        tone = created
        return created
    }

    private fun vibrate(context: Context, pattern: LongArray) {
        val vibrator = vibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
}
