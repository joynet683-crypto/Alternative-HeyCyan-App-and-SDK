package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 📺 화면 공유 코치 (v5, 2026-12-17) — the phone's own screen (인강, 유튜브, PDF 문제집, 차트, 발표 자료)
 * becomes Gemini's eyes instead of the camera, and the coaching voice comes out of the Bluetooth
 * earphones.
 *
 * The pieces:
 *
 * - **권한**: the Live screen asks for the system screen-share consent
 *   (`MediaProjectionManager.createScreenCaptureIntent()`) and hands the result to
 *   [ScreenShareCoachService], which holds the `MediaProjection` in a `mediaProjection` foreground
 *   service (Android 14+ requires the service to be in the foreground before the projection is
 *   obtained, and shows an ongoing notification the user can stop from).
 * - **프레임**: the service mirrors the display into an [android.media.ImageReader] scaled down to
 *   [ScreenShareCoachService.MAX_WIDTH] px, encodes a JPEG about every 0.7 s and hands it to
 *   [frameSink]. The Live session's [GeminiLiveVisionController] gates it exactly like a camera frame
 *   and the client writes it into `realtimeInput.video`, so no protocol work is added here.
 * - **백그라운드**: while a share is running the screen may be in another app (the lecture, the PDF),
 *   so the Live session keeps its microphone and socket alive (see
 *   [GeminiLiveDestination]'s `screenShareActive` guards). Every other mode keeps the ordinary
 *   background rule (📴 백그라운드 자동 종료, [LiveCostGuard]).
 */
object ScreenShareCoach {
    /**
     * Where the service's JPEG frames go while a Live session is attached. The Live screen sets this
     * when a share starts and clears it when the screen goes away.
     */
    @Volatile
    var frameSink: ((ByteArray, Long) -> Unit)? = null

    private val _active = MutableStateFlow(false)

    /** True while [ScreenShareCoachService] holds a projection; the Live screen follows this. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    fun isActive(): Boolean = _active.value

    /** Called by the service when it starts and when it releases the projection. */
    fun setActive(value: Boolean) {
        _active.value = value
        if (!value) frameSink = null
    }

    /** One encoded frame of the shared screen. */
    fun offerFrame(jpeg: ByteArray, atMs: Long) {
        frameSink?.invoke(jpeg, atMs)
    }

    /** Starts the capture service with the consent result the user just gave. */
    fun start(context: Context, resultCode: Int, data: Intent) {
        ScreenShareCoachService.start(context, resultCode, data)
    }

    /** Stops the capture (notification action, Live screen's 중지, or session end). */
    fun stop(context: Context) {
        ScreenShareCoachService.stop(context)
    }

    /** Text of the Live screen's share button for the current state. */
    fun buttonLabel(active: Boolean): String =
        if (active) "⏹ 화면 공유 중지 · 코칭 종료" else "📺 화면 공유 코치 시작"

    /** One line of what the mode does, for the Live screen's status area. */
    const val STATUS: String = "📺 화면 공유 코치: 공유한 화면을 보며 이어폰으로 코칭합니다."
}
