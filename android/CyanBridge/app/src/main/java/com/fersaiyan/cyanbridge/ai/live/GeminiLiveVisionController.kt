package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.fersaiyan.cyanbridge.plugins.walkingaid.WalkingAidLiveVideoCapture
import com.fersaiyan.cyanbridge.plugins.walkingaid.WalkingAidVideoMode
import com.fersaiyan.cyanbridge.plugins.walkingaid.vision.VisionFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import com.fersaiyan.cyanbridge.ai.vision.ImageQuestionPreferences
import com.fersaiyan.cyanbridge.ai.image.ImageThumbnailQuality
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.devices.metarayban.MetaRaybanManager
import com.fersaiyan.cyanbridge.glasses.HeyCyanPhotoReadyTimeoutException
import com.fersaiyan.cyanbridge.glasses.HeyCyanThumbnailTransferException
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Feeds visual context only while Gemini Live itself is active.
 * Other Pro models/providers never instantiate or call this controller.
 *
 * Mutable scheduling state is owned by [scope] on the main dispatcher. Audio activity can arrive
 * from an IO coroutine, so it is dispatched onto this scope before touching that state.
 */
class GeminiLiveVisionController(
    context: Context,
    private val client: GeminiLiveClient,
    private val onStatus: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val captureInProgress = AtomicBoolean(false)
    private val encodingInProgress = AtomicBoolean(false)

    @Volatile
    private var active = false
    private var userSpeaking = false
    @Volatile
    private var lastAutomaticStillMs = 0L
    /**
     * A failed automatic still pauses the next one for [STILL_FAILURE_COOLDOWN_MS]: in EVERY_TURN mode
     * the refresh interval is 0, so without this a transfer that keeps dying fires the glasses shutter on
     * every single utterance (33 shots in the v55 field test).
     */
    @Volatile
    private var stillFailureCooldownUntilMs = 0L
    /**
     * P24 (v57): this W630 never streams a BLE `0xFD` thumbnail (`packets=0/-1, bytes=0` — v56 실기),
     * so in this Live session every still after the first detection is taken with the shutter only and
     * imported over the glasses' own hotspot, instead of waiting out the BLE receiver each turn.
     * P25: seeded from [GlassesThumbnailRoute] at session start, so a glasses that already answered
     * empty in an earlier app run takes its very first still from the hotspot too.
     */
    @Volatile
    private var bleThumbnailUnsupported = false
    private var lastVideoFrameSentMs = 0L
    private var metaFramePendingForSpeechWindow = false
    private var latestMetaFrame: Bitmap? = null
    private var stillJob: Job? = null
    private var frameJob: Job? = null
    private var metaManager: MetaRaybanManager? = null
    private var startedMetaSession = false
    private var startedMetaStream = false

    /** Live video mode: the newest glasses frame, replaced as frames arrive; taken (owned) when sent. */
    private val latestStreamFrame = AtomicReference<VisionFrame?>(null)
    private var streamJob: Job? = null
    @Volatile private var streamFailed = false

    /** AI 비서관 모드's VAD-linked frame gating (mode cadence while idle, 1 FPS while the user speaks). */
    private var assistantGateJob: Job? = null
    private var lastGatedFrameMs = 0L

    /**
     * 🌿 말없는 동행자 / 📚 문제 풀이 / 🎨 그림 도슨트's client-side gaze detector (#1858, #2004, P13).
     * Every frame this session receives (phone camera JPEGs, glasses video frames, per-turn stills) is
     * downscaled to 64×64 greyscale and compared; a held view (3 s of narration or art docent,
     * 2.5 s of problem solving) sends one request. The work is throttled and decoded off the main
     * thread, so the Live audio path never waits for it.
     */
    private val gazeFixDetector = GazeFixDetector()
    private val gazeFrameBusy = AtomicBoolean(false)
    @Volatile private var lastGazeFeedMs = 0L

    /** 🎓 과외 (P15): one pen mark is explained at most once every [TutorMarkText.MARK_COOLDOWN_MS]. */
    private var lastTutorMarkMs = 0L

    /**
     * Phone camera as the vision source (no glasses connected): the Live screen's camera hands over
     * ready JPEGs, and the same gate decides when one goes to Gemini.
     */
    private var phoneCameraActive = false
    /** This session chose the phone camera; every restart keeps it (see [start]). */
    @Volatile private var phonePreferred = false
    private val latestPhoneFrame = AtomicReference<PhoneFrame?>(null)

    /**
     * 📺 화면 공유 코치 (v5): the frames are the phone's own screen, captured by
     * [ScreenShareCoachService] with `MediaProjection`. They take the same gate as the camera frames
     * ([onScreenFrame] replaces the newest frame), so nothing downstream changes: the JPEG goes out on
     * `realtimeInput.video` and lands in [GeminiLiveFrameArchive] like a camera frame.
     */
    @Volatile private var screenShareActive = false

    private class PhoneFrame(val jpeg: ByteArray, val atMs: Long)

    /** Shared with the physical photo button so two captures never run on the glasses at once. */
    val captureLock = Mutex()
    @Volatile private var lastManualImageMs = 0L
    private var budgetNoticeShown = false
    /** 8x8 grey signature of the last automatic image Gemini received ([sceneChanged]). */
    private var lastSentSignature: IntArray? = null

    val deviceClass: DeviceClass
        get() = DeviceProfileStore.selectedClass(appContext)

    val capabilities: GeminiLiveVisionCapabilities
        get() = GeminiLiveVisionPolicy.forDevice(deviceClass)

    private val automaticRefreshIntervalMs: Long?
        get() = GeminiLiveVisionPreferences.automaticRefreshIntervalMs(appContext)

    fun start() {
        if (active) return
        // 제미나이 포켓: there is no glasses connection in this edition. Should any caller reach this
        // entry point (a stale glasses profile, an old shortcut), the phone camera still answers
        // instead of waiting on a BLE thumbnail or a glasses hotspot that do not exist.
        startPhoneCameraSource()
    }

    /**
     * The W630 glasses vision path (BLE `0xFD` thumbnail, per-turn shutter, hotspot import, Meta DAT
     * stream, vendor live video). 제미나이 포켓 has no glasses, so nothing calls it; it stays beside
     * the phone-camera path so the glasses edition (branch `w630-v60`) can be rebuilt from this code.
     */
    @Suppress("unused")
    private fun startGlassesVision() {
        if (active) return
        // P25: a glasses that answered the shutter with no BLE packet before still has no 0xFD stream.
        bleThumbnailUnsupported = runCatching { GlassesThumbnailRoute.bleThumbnailUnsupportedFor(appContext) }
            .getOrDefault(false)
        // The Live screen decided the phone camera stands in for the glasses: keep that on a restart.
        if (phonePreferred) {
            startPhoneCameraSource()
            return
        }
        active = true
        phoneCameraActive = false
        latestPhoneFrame.set(null)
        val streamMode = liveVideoMode()
        if (streamMode != null) {
            startGlassesStream(streamMode)
            return
        }
        if (automaticRefreshIntervalMs == null) {
            onStatus("Glasses vision: only the initial image; manual AI-photo button remains available")
            return
        }
        when (capabilities.mode) {
            GeminiLiveVisionCapabilities.Mode.LIVE_FRAMES -> startMetaLiveFrames()
            GeminiLiveVisionCapabilities.Mode.OPPORTUNISTIC_STILL -> {
                onStatus("Glasses vision: fresh stills on eligible speech turns")
            }
            GeminiLiveVisionCapabilities.Mode.MANUAL_STILL -> {
                onStatus("Glasses vision: manual still images")
            }
            GeminiLiveVisionCapabilities.Mode.NONE -> {
                onStatus("Glasses vision: no compatible live camera source detected")
            }
        }
    }

    fun stop() {
        active = false
        userSpeaking = false
        phoneCameraActive = false
        screenShareActive = false
        latestPhoneFrame.set(null)
        metaFramePendingForSpeechWindow = false
        stillJob?.cancel()
        stillJob = null
        bleThumbnailUnsupported = false
        client.cancelDeferredVisualContext()
        frameJob?.cancel()
        frameJob = null
        streamJob?.cancel()
        streamJob = null
        streamFailed = false
        assistantGateJob?.cancel()
        assistantGateJob = null
        lastGatedFrameMs = 0L
        gazeFixDetector.reset()
        lastGazeFeedMs = 0L
        gazeFrameBusy.set(false)
        latestStreamFrame.getAndSet(null)?.bitmap?.recycle()
        lastSentSignature = null
        captureInProgress.set(false)
        encodingInProgress.set(false)
        latestMetaFrame = null

        metaManager?.let { manager ->
            if (startedMetaStream) manager.stopStreaming()
            if (startedMetaSession) manager.stopSession()
        }
        startedMetaStream = false
        startedMetaSession = false
        metaManager = null
    }

    fun close() {
        stop()
        phonePreferred = false
        scope.cancel()
    }

    fun onSpeechActivity(speaking: Boolean) {
        scope.launch {
            if (!active) return@launch
            val changedToSpeaking = speaking && !userSpeaking
            val changedToSilent = !speaking && userSpeaking
            userSpeaking = speaking
            if (phoneCameraActive) {
                // The phone hands frames over continuously; a new speech turn sends the newest at once.
                if (changedToSpeaking) maybeSendPhoneFrame()
                return@launch
            }
            if (photoAtSpeechEnd()) {
                // HeyCyan over its own mic: the glasses drop mic audio while a photo transfers, so the
                // still is taken once the user stops talking. The turn is held from the end of speech;
                // speech that resumes within the debounce cancels the photo and keeps streaming.
                if (changedToSpeaking) {
                    endPhotoJob?.cancel()
                    endPhotoJob = null
                    if (!captureInProgress.get()) client.releaseAudioAfterVisualContext()
                } else if (changedToSilent && streamJob == null &&
                    capabilities.mode == GeminiLiveVisionCapabilities.Mode.OPPORTUNISTIC_STILL
                ) {
                    client.deferAudioForVisualContext()
                    endPhotoJob?.cancel()
                    endPhotoJob = scope.launch {
                        delay(END_PHOTO_DEBOUNCE_MS)
                        Log.i(TAG, "Speech ended ${END_PHOTO_DEBOUNCE_MS} ms ago; taking the turn's photo (glasses mic)")
                        maybeCaptureAutomaticStill()
                    }
                }
                return@launch
            }
            if (!changedToSpeaking) return@launch

            if (streamJob != null && !streamFailed) {
                sendLatestStreamFrame()
                return@launch
            }
            when (capabilities.mode) {
                GeminiLiveVisionCapabilities.Mode.LIVE_FRAMES -> {
                    val now = System.currentTimeMillis()
                    val due = GeminiLiveVisionPolicy.shouldSendVideoFrame(
                        capabilities = capabilities,
                        userSpeaking = true,
                        nowMs = now,
                        lastFrameSentMs = lastVideoFrameSentMs,
                        encodingInProgress = encodingInProgress.get(),
                        refreshIntervalMs = automaticRefreshIntervalMs,
                    )
                    if (due) {
                        metaFramePendingForSpeechWindow = true
                        maybeSendLatestMetaFrame()
                    }
                }
                GeminiLiveVisionCapabilities.Mode.OPPORTUNISTIC_STILL -> maybeCaptureAutomaticStill()
                else -> Unit
            }
        }
    }

    private var endPhotoJob: Job? = null

    /**
     * Photo at the end of each speech turn instead of its start: HeyCyan Live on its own (BLE) mic,
     * whose audio stops during a photo transfer. Debug builds: `debug.cyanbridge.live_photo_at` =
     * `start` keeps the usual order.
     */
    private fun photoAtSpeechEnd(): Boolean {
        if (deviceClass != DeviceClass.HEY_CYAN || !client.glassesBleInputActive) return false
        if (!com.fersaiyan.cyanbridge.BuildConfig.DEBUG) return true
        return runCatching {
            Runtime.getRuntime().exec(arrayOf("getprop", "debug.cyanbridge.live_photo_at"))
                .inputStream.bufferedReader().use { it.readText() }.trim()
        }.getOrDefault("") != "start"
    }

    fun onVisualContextSent() {
        scope.launch {
            val now = System.currentTimeMillis()
            lastAutomaticStillMs = now
            lastVideoFrameSentMs = now
        }
    }

    /** The physical photo button sent an image: automatic images skip the next few seconds. */
    fun onManualImageSent() {
        lastManualImageMs = System.currentTimeMillis()
        onVisualContextSent()
    }

    private fun liveVideoMode(): WalkingAidVideoMode? {
        if (!GeminiLiveVisionPreferences.liveVideoEnabled(appContext)) return null
        return when (deviceClass) {
            DeviceClass.HEY_CYAN -> WalkingAidVideoMode.HEYCYAN_VIDEO
            DeviceClass.EYEVUE -> WalkingAidVideoMode.EYEVUE_VIDEO
            DeviceClass.MENTRA_LIVE -> WalkingAidVideoMode.MENTRA_VIDEO
            DeviceClass.TUNEBUDS -> WalkingAidVideoMode.TUNEBUDS_VIDEO
            else -> null // Meta keeps its DAT stream path (LIVE_FRAMES); others fall back to stills.
        }
    }

    /** Keeps the glasses' video open for the session; only the newest frame is kept. */
    private fun startGlassesStream(mode: WalkingAidVideoMode) {
        streamFailed = false
        onStatus("Glasses vision: starting live video; the newest frame goes to Gemini when you speak")
        // LAZY + an explicit start: the body can fail before its first suspension (the capture setup),
        // and its catch clears streamJob — so the field must be assigned before the body runs, not after.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (mode == WalkingAidVideoMode.TUNEBUDS_VIDEO) {
                    val micFirst = client.awaitGlassesMicBeforeVideo(TUNEBUDS_MIC_BEFORE_VIDEO_MS)
                    Log.i(TAG, "TuneBuds video starts after the glasses mic check (glasses mic streaming=$micFirst)")
                }
                WalkingAidLiveVideoCapture(appContext, featureName = "Gemini Live").collect(mode) { frame ->
                    if (!active) {
                        frame.bitmap.recycle()
                        return@collect
                    }
                    // 🌿 시선 고정: the same frames the model sees also feed the 64×64 stillness detector.
                    feedGazeFixBitmap(frame.bitmap, frame.timestampMs)
                    latestStreamFrame.getAndSet(frame)?.bitmap?.recycle()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                streamFailed = true
                // P23: the `말할 때마다` fallback lives in photoAtSpeechEnd(), which only works once
                // streamJob is null — leaving the finished job here kept the session on the dead video
                // path, so no still was ever taken after a failed `실시간 영상` start.
                streamJob = null
                latestStreamFrame.getAndSet(null)?.bitmap?.recycle()
                Log.w(TAG, "Live video unavailable; using photos on speech instead", error)
                if (active) onStatus("Glasses vision: live video unavailable (${error.message}); photos on speech instead")
            }
        }
        streamJob = job
        job.start()
        startAssistantGating()
    }

    /**
     * AI 비서관 모드: keeps the model's view current without a 1 FPS stream all the time.
     * A frame goes at the selected mode's idle cadence while the wearer is quiet (기본 4 s, 점검 2 s,
     * 침묵 5 s) and every [GeminiLiveFrameGate.SPEECH_INTERVAL_MS] from the moment the speech detector
     * hears them. Frames land in [GeminiLiveFrameArchive] through `client.sendContextFrame`, so the
     * newest one is what a memo carries and the last minute is what a shorts package copies.
     *
     * [always] keeps the loop running for the phone camera, where the gate is the only path frames
     * take to Gemini and therefore must not depend on the assistant switch.
     */
    private fun startAssistantGating(always: Boolean = false) {
        if (!always && !AssistantSecretary.isEnabled(appContext)) return
        assistantGateJob?.cancel()
        assistantGateJob = scope.launch {
            while (active) {
                delay(ASSISTANT_GATE_TICK_MS)
                if (!active) break
                if (phoneCameraActive) maybeSendPhoneFrame() else maybeSendGatedFrame()
            }
        }
        onStatus("AI 비서관: 자동 프레임 최적화 (${AssistantSecretary.frameGateDescription(appContext)})")
    }

    /**
     * Switches this session's vision to the phone camera (no glasses connected). The Live screen owns
     * the camera itself and hands over encoded frames through [onPhoneCameraFrame].
     */
    fun startPhoneCameraSource() {
        phonePreferred = true
        if (active) {
            phoneCameraActive = true
            return
        }
        active = true
        phoneCameraActive = true
        lastGatedFrameMs = 0L
        lastSentSignature = null
        onStatus("폰 카메라 Live: 휴대전화 카메라로 봅니다 (${PhoneCameraLive.visionSourceNote(appContext)}, ${AssistantSecretary.frameGateDescription(appContext)})")
        startAssistantGating(always = true)
    }

    /** One frame from the phone camera, already JPEG-encoded; the gate decides when it is sent. */
    fun onPhoneCameraFrame(jpeg: ByteArray, atMs: Long) {
        if (!active || !phoneCameraActive || jpeg.isEmpty()) return
        latestPhoneFrame.set(PhoneFrame(jpeg, atMs))
        feedGazeFixJpeg(jpeg, atMs)
    }

    /**
     * 📺 화면 공유 코치 (v5): switches this session's vision to the shared phone screen. The frames
     * arrive from [ScreenShareCoachService] and the same gate sends them; the camera is not used.
     */
    fun startScreenShareSource() {
        screenShareActive = true
        phonePreferred = true
        if (active) {
            phoneCameraActive = true
            return
        }
        active = true
        phoneCameraActive = true
        lastGatedFrameMs = 0L
        lastSentSignature = null
        onStatus("📺 화면 공유 코치: 공유한 휴대전화 화면을 봅니다 (평소 3초 · 말할 때 1초)")
        startAssistantGating(always = true)
    }

    /** One JPEG of the shared screen; the gate decides when it reaches Gemini. */
    fun onScreenFrame(jpeg: ByteArray, atMs: Long) {
        if (!active || !phoneCameraActive || jpeg.isEmpty()) return
        latestPhoneFrame.set(PhoneFrame(jpeg, atMs))
        // The stillness detector belongs to the camera modes; a shared screen is not a held view.
    }

    // ── 🌿 시선 고정 ([GAZE_FIXED]) ────────────────────────────────────────────────────────

    private fun gazeFixModeActive(): Boolean {
        if (!AssistantSecretary.isEnabled(appContext)) return false
        val mode = AssistantSecretary.mode(appContext)
        return mode == AssistantMode.SILENT_COMPANION ||
            mode == AssistantMode.STUDY_TUTOR ||
            mode == AssistantMode.ART_DOCENT ||
            mode == AssistantMode.TUTOR_COACH
    }

    /** A phone-camera JPEG for the stillness detector, at most every [GAZE_FEED_INTERVAL_MS]. */
    private fun feedGazeFixJpeg(jpeg: ByteArray, atMs: Long) {
        if (!active || jpeg.isEmpty() || !gazeFixModeActive()) return
        if (gazeFrameBusy.get()) return
        if (atMs - lastGazeFeedMs < GAZE_FEED_INTERVAL_MS) return
        lastGazeFeedMs = atMs
        gazeFrameBusy.set(true)
        scope.launch {
            val luma = withContext(Dispatchers.Default) { GazeFixFrame.luma(jpeg) }
            gazeFrameBusy.set(false)
            onGazeFixFrame(luma)
        }
    }

    /** A glasses video frame (or per-turn still) for the stillness detector. */
    private fun feedGazeFixBitmap(bitmap: Bitmap, atMs: Long) {
        if (!active || !gazeFixModeActive()) return
        if (gazeFrameBusy.get()) return
        if (atMs - lastGazeFeedMs < GAZE_FEED_INTERVAL_MS) return
        // The stream replaces and recycles its bitmaps; shrink a copy on the background thread.
        val snapshot = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
        lastGazeFeedMs = atMs
        gazeFrameBusy.set(true)
        scope.launch {
            val luma = withContext(Dispatchers.Default) {
                try {
                    GazeFixFrame.luma(snapshot)
                } finally {
                    snapshot.recycle()
                }
            }
            gazeFrameBusy.set(false)
            onGazeFixFrame(luma)
        }
    }

    /**
     * Main thread: one detector step. When the wearer has held the view for the mode's hold (3 s in
     * 🌿 말없는 동행자 and 🎨 그림 도슨트, 2.5 s in 📚 문제 풀이, 1.5 s in 🎓 과외) the mode sends exactly
     * one request turn — unless the user is talking, Gemini is mid-answer, or the interpreter is on, in
     * which case the detector re-arms and tries again on the next stop. 🎓 과외 additionally keeps a
     * 6 s cooldown, so a single underline is not explained twice.
     */
    private fun onGazeFixFrame(luma: ByteArray?) {
        if (!active) return
        if (!gazeFixModeActive()) {
            gazeFixDetector.reset()
            return
        }
        val mode = AssistantSecretary.mode(appContext)
        gazeFixDetector.holdMs = GazeFixDetector.holdMsFor(mode)
        val now = System.currentTimeMillis()
        val event = gazeFixDetector.onFrame(luma, now)
        if (event != GazeFixDetector.Event.GAZE_FIXED) return
        if (userSpeaking || client.isModelSpeaking() || InterpreterMode.isActive() || !client.contextFrameAllowed()) {
            gazeFixDetector.rearm()
            return
        }
        // 🎓 과외: the same mark must not be explained twice, so a second signal waits out the cooldown.
        if (mode == AssistantMode.TUTOR_COACH && now - lastTutorMarkMs < TutorMarkText.MARK_COOLDOWN_MS) {
            gazeFixDetector.rearm()
            return
        }
        val request = when (mode) {
            AssistantMode.STUDY_TUTOR -> GazeFixText.REQUEST_STUDY
            AssistantMode.ART_DOCENT -> GazeFixText.REQUEST_DOCENT
            AssistantMode.TUTOR_COACH -> TutorMarkText.REQUEST_MARK
            else -> GazeFixText.REQUEST
        }
        val status = when (mode) {
            AssistantMode.STUDY_TUTOR -> GazeFixText.STATUS_STUDY
            AssistantMode.ART_DOCENT -> GazeFixText.STATUS_DOCENT
            AssistantMode.TUTOR_COACH -> TutorMarkText.STATUS_MARK
            else -> GazeFixText.STATUS
        }
        if (mode == AssistantMode.TUTOR_COACH) lastTutorMarkMs = now
        // 📚 문제 풀이 / 🎨 그림 도슨트: the newest full-resolution frame goes first, so the model reads
        // or sees the page/work it was asked about rather than something it saw a minute ago.
        if (mode != AssistantMode.SILENT_COMPANION) sendGazeFrameNow()
        // 🎓 과외 (P18): a held pen mark is a new problem — the phone panel restarts its hint ladder
        // at 1단계 and shows the frame that was just sent, so the badge and the spoken hint agree.
        if (mode == AssistantMode.TUTOR_COACH) TutorSessionState.onNewProblem(now)
        client.sendTextTurn(request)
        GazeFixStatus.triggered(status = status)
        Log.i(TAG, "GAZE fixed sent (mode=${mode.id}, mad=${gazeFixDetector.lastMad})")
        onStatus(status)
    }

    /**
     * 📚 문제 풀이 / 🎨 그림 도슨트: the newest phone-camera frame, sent with the request. False when
     * there is no fresh phone frame (the glasses path already streams its frames through the gate).
     */
    private fun sendGazeFrameNow(): Boolean {
        val frame = latestPhoneFrame.get() ?: return false
        if (System.currentTimeMillis() - frame.atMs > PHONE_FRAME_MAX_AGE_MS) return false
        return client.sendContextFrame(frame.jpeg)
    }

    /** Sends the newest phone frame if the mode's cadence allows it and the view has changed. */
    private fun maybeSendPhoneFrame() {
        if (!phoneCameraActive) return
        if (!client.contextFrameAllowed()) return
        val frame = latestPhoneFrame.get() ?: return
        val now = System.currentTimeMillis()
        if (now - frame.atMs > PHONE_FRAME_MAX_AGE_MS) return
        val mode = AssistantSecretary.mode(appContext)
        val lastSent = maxOf(lastGatedFrameMs, lastVideoFrameSentMs)
        val intervals = if (screenShareActive) GeminiLiveFrameGate.screenShareIntervals()
        else GeminiLiveFrameGate.intervals(mode)
        if (!GeminiLiveFrameGate.isDue(now, lastSent, intervals, userSpeaking)) return
        val signature = jpegSignature(frame.jpeg) ?: return
        if (!sceneChanged(signature)) {
            lastGatedFrameMs = now
            return
        }
        if (client.sendContextFrame(frame.jpeg)) {
            lastSentSignature = signature
            lastGatedFrameMs = now
            lastVideoFrameSentMs = now
            Log.i(TAG, "Phone camera gated frame sent (${frame.jpeg.size} bytes, speaking=$userSpeaking)")
        }
    }

    /** An 8x8 grey signature of an encoded frame, decoded small: same view detection as the glasses path. */
    private fun jpegSignature(jpeg: ByteArray): IntArray? {
        val options = BitmapFactory.Options().apply {
            inSampleSize = 8
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) }.getOrNull()
            ?: return null
        return try {
            bitmap.signature()
        } finally {
            bitmap.recycle()
        }
    }

    private fun maybeSendGatedFrame() {
        if (phoneCameraActive) return
        if (streamJob == null || streamFailed) return
        if (encodingInProgress.get()) return
        if (!client.contextFrameAllowed()) return
        val frame = latestStreamFrame.get() ?: return
        val now = System.currentTimeMillis()
        if (now - frame.timestampMs > STREAM_FRAME_MAX_AGE_MS) return
        val lastSent = maxOf(lastGatedFrameMs, lastVideoFrameSentMs)
        if (!GeminiLiveFrameGate.isDue(now, lastSent, AssistantSecretary.mode(appContext), userSpeaking)) return
        // The stream replaces and recycles its bitmaps; encode a copy so a gated send cannot race it.
        val snapshot = runCatching { frame.bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
        val signature = snapshot.signature()
        if (!sceneChanged(signature)) {
            snapshot.recycle()
            lastGatedFrameMs = now
            return
        }
        if (!encodingInProgress.compareAndSet(false, true)) {
            snapshot.recycle()
            return
        }
        lastGatedFrameMs = now
        frameJob = scope.launch {
            try {
                val jpeg = withContext(Dispatchers.Default) { snapshot.toGeminiLiveJpeg() }
                if (active && jpeg.isNotEmpty() && client.sendContextFrame(jpeg)) {
                    lastSentSignature = signature
                    lastVideoFrameSentMs = System.currentTimeMillis()
                    Log.i(TAG, "AI 비서관 gated frame sent (${jpeg.size} bytes, speaking=$userSpeaking)")
                }
            } finally {
                snapshot.recycle()
                encodingInProgress.set(false)
            }
        }
    }

    private fun sendLatestStreamFrame() {
        val frame = latestStreamFrame.getAndSet(null)
        val now = System.currentTimeMillis()
        if (frame == null || now - frame.timestampMs > STREAM_FRAME_MAX_AGE_MS) {
            Log.i(TAG, "Speech turn: no fresh stream frame (newest age=${frame?.let { now - it.timestampMs }} ms)")
            frame?.bitmap?.recycle()
            // The video holds the glasses (no stills while it runs); it is still starting or stalled.
            onStatus("Glasses vision: live video not delivering frames yet")
            return
        }
        if (!automaticImageAllowed() || encodingInProgress.get()) {
            frame.bitmap.recycle()
            return
        }
        val signature = frame.bitmap.signature()
        if (!sceneChanged(signature)) {
            frame.bitmap.recycle()
            onStatus("Glasses vision: same view as the last image; not resent")
            return
        }
        encodingInProgress.set(true)
        frameJob = scope.launch {
            try {
                val jpeg = withContext(Dispatchers.Default) { frame.bitmap.toGeminiLiveJpeg() }
                if (active && jpeg.isNotEmpty() && client.sendVideoFrame(jpeg)) {
                    lastSentSignature = signature
                    lastVideoFrameSentMs = System.currentTimeMillis()
                    Log.i(TAG, "Speech turn: stream frame sent (${jpeg.size} bytes, age ${now - frame.timestampMs} ms)")
                    onStatus("Glasses vision: newest live frame sent")
                }
            } finally {
                frame.bitmap.recycle()
                encodingInProgress.set(false)
            }
        }
    }

    /**
     * The physical photo button while live video runs (the video holds the glasses, so no photo can
     * be taken): sends the newest frame at once. False when there is no live frame to send.
     */
    fun sendNewestFrameForButton(): Boolean {
        if (!active || streamJob == null || streamFailed) return false
        val frame = latestStreamFrame.getAndSet(null) ?: return false
        if (System.currentTimeMillis() - frame.timestampMs > STREAM_FRAME_MAX_AGE_MS || client.remainingVisualInputs() <= 0) {
            frame.bitmap.recycle()
            return false
        }
        val signature = frame.bitmap.signature()
        scope.launch {
            try {
                val jpeg = withContext(Dispatchers.Default) { frame.bitmap.toGeminiLiveJpeg() }
                if (active && jpeg.isNotEmpty() && client.sendVideoFrame(jpeg)) {
                    lastSentSignature = signature
                    onManualImageSent()
                    onStatus("Glasses vision: photo button sent the newest live frame")
                }
            } finally {
                frame.bitmap.recycle()
            }
        }
        return true
    }

    /** Free/Economy sessions allow ten images; keep [RESERVED_FOR_MANUAL] for the photo button. */
    private fun automaticImageAllowed(): Boolean {
        if (System.currentTimeMillis() - lastManualImageMs < MANUAL_IMAGE_DEDUPE_MS) return false
        if (client.remainingVisualInputs() <= RESERVED_FOR_MANUAL) {
            if (!budgetNoticeShown) onStatus("Glasses vision: image budget kept for the photo button")
            budgetNoticeShown = true
            return false
        }
        return true
    }

    private fun sceneChanged(signature: IntArray): Boolean {
        val previous = lastSentSignature ?: return true
        val meanDiff = signature.indices.sumOf { abs(signature[it] - previous[it]) } / signature.size
        return meanDiff >= SCENE_CHANGE_THRESHOLD
    }

    private fun Bitmap.signature(): IntArray {
        val small = Bitmap.createScaledBitmap(this, SIGNATURE_EDGE, SIGNATURE_EDGE, true)
        val pixels = IntArray(SIGNATURE_EDGE * SIGNATURE_EDGE)
        small.getPixels(pixels, 0, SIGNATURE_EDGE, 0, 0, SIGNATURE_EDGE, SIGNATURE_EDGE)
        if (small !== this) small.recycle()
        return IntArray(pixels.size) { i ->
            val p = pixels[i]
            (((p shr 16) and 0xff) * 3 + ((p shr 8) and 0xff) * 6 + (p and 0xff)) / 10
        }
    }

    private fun maybeCaptureAutomaticStill() {
        val now = System.currentTimeMillis()
        if (now < stillFailureCooldownUntilMs) {
            Log.i(TAG, "Automatic still skipped: ${stillFailureCooldownUntilMs - now} ms of the failure cooldown left")
            return
        }
        if (!automaticImageAllowed()) return
        if (!GeminiLiveVisionPolicy.shouldCaptureAutomaticStill(
                capabilities = capabilities,
                nowMs = now,
                lastAutomaticStillMs = lastAutomaticStillMs,
                captureInProgress = captureInProgress.get(),
                refreshIntervalMs = automaticRefreshIntervalMs,
            )
        ) return
        if (!captureLock.tryLock()) return // The photo button is capturing; that image covers this turn.
        if (!captureInProgress.compareAndSet(false, true)) {
            captureLock.unlock()
            return
        }

        // HeyCyan makes an audible shutter sound when the capture command is issued. Start the
        // cooldown on the attempt, not on successful transfer, so a BLE/thumbnail failure cannot
        // make the next utterance immediately trigger another shutter.
        lastAutomaticStillMs = now
        client.deferAudioForVisualContext()
        stillJob = scope.launch {
            client.recordVisionCaptureStarted()
            var captured = false
            var captureError: Throwable? = null
            try {
                onStatus(STILL_WAITING)
                // EyeVue over its BLE mic: the reply's tail on A2DP would slow the BLE photo.
                if (client.glassesBleInputActive) client.awaitReplyAudioDrained(REPLY_DRAIN_WAIT_MS)
                val result = captureAutomaticStill()
                result.onSuccess { still ->
                    captured = true
                    val jpeg = still.jpeg
                    if (active) {
                        feedGazeFixJpeg(jpeg, System.currentTimeMillis())
                        val sent = if (client.labelledStills()) client.sendLabelledStill(jpeg) else client.sendVideoFrame(jpeg)
                        if (sent) {
                            // A hotspot still arrives seconds after the turn's speech: one line is what
                            // makes Gemini look at it instead of answering from the previous view.
                            if (still.viaHotspot) scope.launch { tellModelAboutHotspotStill() }
                            onStatus("안경 시야: 새 사진 ${jpeg.size / 1024}KB — Gemini로 보냄")
                        } else onStatus("안경 시야: 사진은 받았지만 Live 연결이 준비되지 않아 보내지 못했습니다")
                    }
                }.onFailure { error ->
                    captureError = error
                    // Hold the next automatic still back: a dying BLE transfer must not turn every
                    // following utterance into another shutter press.
                    stillFailureCooldownUntilMs = System.currentTimeMillis() + STILL_FAILURE_COOLDOWN_MS
                    if (active) {
                        // P26: the shutter stored nothing new — say so instead of "사진을 받지 못했습니다"
                        // or, worse, sending the same old photo again.
                        onStatus(
                            if (error is GeminiLiveGlassesImageCapture.HotspotPhotoUnchangedException) {
                                NO_NEW_GLASSES_PHOTO
                            } else {
                                "안경 시야: 사진을 받지 못했습니다 — ${stillFailureReason(error)}"
                            },
                        )
                    }
                }
            } finally {
                client.recordVisionCaptureFinished(captured, captureError)
                captureInProgress.set(false)
                captureLock.unlock()
                if (active) client.releaseAudioAfterVisualContext()
                else client.cancelDeferredVisualContext()
            }
        }
    }

    /** One automatic still, and whether it came from the glasses' hotspot instead of BLE. */
    private class StillCapture(val jpeg: ByteArray, val viaHotspot: Boolean)

    /**
     * One per-turn still. The W630 order (v57, P24):
     *
     * 1. the glasses sent no BLE thumbnail packet at all (`packets=0/-1, bytes=0` — AQC firmware
     *    never starts the `0xFD` stream): stop retrying BLE, remember it for the session and take the
     *    photo the glasses really serve — the newest file over their own hotspot;
     * 2. from the next turn on, [bleThumbnailUnsupported] skips the BLE receiver entirely: shutter
     *    only, then the hotspot;
     * 3. otherwise a single BLE retry, as in v56: the shutter or its `0x02` confirmation never
     *    arrived (ask again with link tuning skipped — 2M PHY / MTU 517 can unsettle a working W630
     *    link), or `0x02` arrived but the thumbnail died (re-request its packets, no second shutter).
     *
     * Other glasses families keep their single attempt.
     */
    private suspend fun captureAutomaticStill(): Result<StillCapture> {
        val capture = GeminiLiveGlassesImageCapture(appContext)
        val heyCyan = deviceClass == DeviceClass.HEY_CYAN
        val live = liveThumbnailQuality()
        if (heyCyan && bleThumbnailUnsupported) return captureHotspotStill(capture, live)
        val progress = stillProgressReporter()
        val first = withContext(Dispatchers.IO) { runCatching { capture.capture(live, onProgress = progress) } }
        val firstPhoto = first.getOrNull()
        if (firstPhoto != null) return Result.success(StillCapture(firstPhoto, viaHotspot = false))
        val firstError = first.exceptionOrNull() ?: return Result.failure(IllegalStateException("Glasses still failed"))
        if (!heyCyan || !active) return Result.failure(firstError)
        if (noBleThumbnailPackets(firstError)) return switchToHotspotStill(capture, firstError)
        val thumbnailFailed = firstError is HeyCyanThumbnailTransferException
        onStatus(
            if (thumbnailFailed) "안경 시야: 사진 전송이 끊겨 같은 사진을 다시 요청합니다"
            else "안경 시야: 촬영 응답이 없어 링크 튜닝 없이 한 번 더 시도합니다",
        )
        Log.w(TAG, "Automatic still failed (${firstError.message}); retrying once", firstError)
        val retried = withContext(Dispatchers.IO) {
            val retry = runCatching {
                if (thumbnailFailed) capture.retryThumbnail(onProgress = progress)
                else capture.capture(live, heyCyanSkipLinkTuning = true, onProgress = progress)
            }
            if (!thumbnailFailed || retry.isSuccess) {
                retry
            } else {
                // The packets-only retry died too, so the glasses' transfer session is gone. One cheap
                // new still (smallest thumbnail, no 2M PHY/MTU tuning) is the lightest way back: a single
                // extra shutter, covered by the failure cooldown when it fails as well.
                onStatus("안경 시야: 재요청도 끊겨 가장 작은 사진으로 한 번 더 시도합니다")
                runCatching {
                    capture.capture(ImageThumbnailQuality.INSTANT, heyCyanSkipLinkTuning = true, onProgress = progress)
                }
            }
        }
        val retriedError = retried.exceptionOrNull()
        // P24: BLE carried nothing this time either — the photo is on the glasses' hotspot.
        if (retriedError != null && noBleThumbnailPackets(retriedError)) {
            return switchToHotspotStill(capture, retriedError)
        }
        return retried.map { StillCapture(it, viaHotspot = false) }
    }

    /** Live stills arrive while the user speaks: no larger than Clearer (Detailed doubles the BLE download). */
    private fun liveThumbnailQuality(): ImageThumbnailQuality {
        val chosen = ImageQuestionPreferences.thumbnailQuality(appContext)
        return if (chosen.sdkValue > ImageThumbnailQuality.CLEARER.sdkValue) ImageThumbnailQuality.CLEARER else chosen
    }

    /**
     * P24: the glasses answered the shutter but sent no BLE thumbnail packet. AQC firmware serves the
     * photo over its own hotspot, so that is the one path left: remember it for the rest of this Live
     * session (no repeated 10 s BLE receiver waits) and take the still from there. P25: also kept per
     * glasses, so the next Live session skips the BLE receiver from its first still.
     */
    private suspend fun switchToHotspotStill(
        capture: GeminiLiveGlassesImageCapture,
        error: Throwable,
    ): Result<StillCapture> {
        bleThumbnailUnsupported = true
        runCatching { GlassesThumbnailRoute.setBleThumbnailUnsupported(appContext) }
        Log.w(TAG, "No BLE thumbnail packet (${error.message}); this session takes stills on the glasses hotspot")
        // The failed attempt already fired the shutter and confirmed `0x02`, so its photo is waiting.
        return fetchLatestPhotoViaHotspot(capture, afterShutter = false)
            .mapCatching { StillCapture(it, viaHotspot = true) }
    }

    /**
     * [bleThumbnailUnsupported] path: shutter only (no BLE thumbnail to wait for), then the newest
     * photo from the glasses' hotspot.
     */
    private suspend fun captureHotspotStill(
        capture: GeminiLiveGlassesImageCapture,
        quality: ImageThumbnailQuality,
    ): Result<StillCapture> {
        val shutter = withContext(Dispatchers.IO) { runCatching { capture.shutterOnly(quality) } }
        shutter.exceptionOrNull()?.let { error ->
            Log.w(TAG, "Hotspot still: the shutter command failed", error)
            return Result.failure(error)
        }
        if (!shutter.getOrDefault(false)) {
            // Without `0x02` the newest hotspot file is an older photo: do not offer it as this turn's.
            Log.w(TAG, "Hotspot still: the glasses did not confirm 0x02")
            return Result.failure(HeyCyanPhotoReadyTimeoutException("Glasses did not confirm 0x02 (hotspot still)"))
        }
        return fetchLatestPhotoViaHotspot(capture, afterShutter = true)
            .mapCatching { StillCapture(it, viaHotspot = true) }
    }

    /**
     * P24: brings the still in over the glasses' own hotspot (`HeyCyanHotspotSync`, latest photo only) —
     * the route AQC W630 firmware actually serves photos on. The full-resolution file is kept in
     * `Pictures/W630_Photos` (a real 8MP shot must not be lost) and the Live screen's photo card is
     * updated at once; the shrunk copy is what goes to Gemini.
     *
     * [afterShutter] only labels the wait: the shutter was pressed, the glasses need a moment to store it.
     */
    private suspend fun fetchLatestPhotoViaHotspot(
        capture: GeminiLiveGlassesImageCapture,
        afterShutter: Boolean,
    ): Result<ByteArray> {
        onStatus(HOTSPOT_STILL_FETCHING)
        return withContext(Dispatchers.IO) {
            try {
                if (afterShutter) delay(HOTSPOT_STORE_WAIT_MS)
                val still = capture.latestViaHotspot()
                W630GlassesPhotoSaver.saveAsync(appContext, still.original)
                Log.i(TAG, "Hotspot still ready (${still.original.size} B, sent ${still.jpeg.size} B)")
                Result.success(still.jpeg)
            } catch (unchanged: GeminiLiveGlassesImageCapture.HotspotPhotoUnchangedException) {
                // P26: nothing was downloaded, saved or sent — the same photo must not come back.
                Log.i(TAG, "Hotspot still unchanged (${unchanged.fileName}); nothing new was stored")
                Result.failure(unchanged)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.w(TAG, "Hotspot still failed", error)
                Result.failure(
                    IllegalStateException("안경 핫스팟에서 사진을 받지 못했습니다 (${error.message ?: "알 수 없는 오류"})", error),
                )
            }
        }
    }

    /**
     * A hotspot still lands seconds after the turn's speech. One short line after the frame is
     * ingested is what makes Gemini describe the photo it was just handed rather than answer the turn
     * from the previous view. Held back while Gemini is speaking so it never cuts into an answer.
     */
    private suspend fun tellModelAboutHotspotStill() {
        delay(HOTSPOT_STILL_INGEST_WAIT_MS)
        if (!active || client.isModelSpeaking()) return
        client.sendTextTurn(HOTSPOT_STILL_NOTE)
    }

    /** `안경 사진 수신 중 (received/total)`, throttled: the download reports every packet. */
    private fun stillProgressReporter(): (Int, Int) -> Unit = { received, total ->
        if (received == 1 || received == total || received % 5 == 0) {
            scope.launch { if (active) onStatus("안경 시야: 안경 사진 수신 중 ($received/$total)") }
        }
    }

    /** A failed still as one Korean line the user can act on. */
    private fun stillFailureReason(error: Throwable): String = when (error) {
        is HeyCyanPhotoReadyTimeoutException ->
            "안경이 촬영을 확인하지 못했습니다 (${error.message})"
        is HeyCyanThumbnailTransferException ->
            // P23: `packets=받은/전체, bytes=N` from the receiver, so a W630 that never sent a packet
            // (0/40) can be told apart from one that died half way at a glance.
            "사진 전송이 중간에 끊겼습니다${transferStateSuffix(error.message)}"
        else -> error.message ?: "자동 안경 사진을 쓸 수 없습니다"
    }

    /** ` (0/40, 12KB)` from a receiver message that carries `packets=0/40, bytes=12288`; else empty. */
    private fun transferStateSuffix(message: String?): String {
        val match = message?.let { STILL_TRANSFER_STATE.find(it) } ?: return ""
        val packets = match.groupValues[1]
        val total = match.groupValues[2]
        val bytes = match.groupValues[3].toIntOrNull() ?: 0
        val size = if (bytes >= 1024) "${bytes / 1024}KB" else "${bytes}B"
        return " ($packets/$total, $size)"
    }

    private fun startMetaLiveFrames() {
        val manager = MetaRaybanManager.getInstance(appContext)
        metaManager = manager
        manager.initialize()

        if (manager.isStreaming.value) {
            // MetaRaybanManager currently owns one frame callback for its stream, so stealing an
            // already-active stream would break the feature that started it.
            onStatus("Meta camera is already in use; Gemini Live video sampling is paused")
            return
        }

        manager.checkCameraPermission(
            onGranted = {
                if (!active) return@checkCameraPermission
                val hadSession = manager.deviceSessionState.value.name == "STARTED"
                manager.startSession(
                    onSuccess = {
                        if (!active) return@startSession
                        startedMetaSession = !hadSession
                        manager.startStreaming(
                            onFrame = { frame -> onMetaFrame(frame) },
                            onSuccess = {
                                if (!active) return@startStreaming
                                startedMetaStream = true
                                onStatus("Meta camera live: one fresh frame on each eligible speech turn")
                            },
                            onError = { message ->
                                if (active) onStatus("Meta live camera unavailable: $message")
                            },
                        )
                    },
                    onError = { message ->
                        if (active) onStatus("Meta camera session unavailable: $message")
                    },
                )
            },
            onRequestNeeded = {
                if (active) onStatus("Meta camera permission is required before Live vision can start")
            },
            onError = { message ->
                if (active) onStatus("Meta camera permission check failed: $message")
            },
        )
    }

    private fun onMetaFrame(bitmap: Bitmap) {
        if (!active) return
        latestMetaFrame = bitmap
        if (metaFramePendingForSpeechWindow) maybeSendLatestMetaFrame()
    }

    private fun maybeSendLatestMetaFrame() {
        val frame = latestMetaFrame ?: return
        val now = System.currentTimeMillis()
        val due = GeminiLiveVisionPolicy.shouldSendVideoFrame(
            capabilities = capabilities,
            userSpeaking = userSpeaking,
            nowMs = now,
            lastFrameSentMs = lastVideoFrameSentMs,
            encodingInProgress = encodingInProgress.get(),
            refreshIntervalMs = automaticRefreshIntervalMs,
        )
        if (!due || !automaticImageAllowed()) return
        val signature = frame.signature()
        if (!sceneChanged(signature)) {
            metaFramePendingForSpeechWindow = false
            return
        }
        if (!encodingInProgress.compareAndSet(false, true)) return
        metaFramePendingForSpeechWindow = false

        frameJob = scope.launch {
            val jpeg = withContext(Dispatchers.Default) { frame.toGeminiLiveJpeg() }
            if (active && userSpeaking && jpeg.isNotEmpty()) {
                if (client.sendVideoFrame(jpeg)) {
                    lastVideoFrameSentMs = System.currentTimeMillis()
                    lastSentSignature = signature
                }
            }
            encodingInProgress.set(false)
        }
    }

    private fun Bitmap.toGeminiLiveJpeg(): ByteArray {
        val longest = maxOf(width, height)
        val target = if (longest > MAX_FRAME_EDGE_PX) {
            val scale = MAX_FRAME_EDGE_PX.toFloat() / longest.toFloat()
            Bitmap.createScaledBitmap(
                this,
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            this
        }
        return ByteArrayOutputStream().use { output ->
            target.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            if (target !== this) target.recycle()
            output.toByteArray()
        }
    }

    private companion object {
        const val TUNEBUDS_MIC_BEFORE_VIDEO_MS = 12_000L
        /** How often the AI 비서관 gate checks whether the next gated frame is due. */
        const val ASSISTANT_GATE_TICK_MS = 250L
        /** A phone frame older than this no longer shows what the user is looking at. */
        const val PHONE_FRAME_MAX_AGE_MS = 2_500L
        const val END_PHOTO_DEBOUNCE_MS = 400L
        const val TAG = "GeminiLiveVision"
        /** Shown from the shutter command until the thumbnail is in (or the retry gives up). */
        const val STILL_WAITING = "안경 시야: 안경 촬영 응답 대기 중..."
        /** P24: the W630 serves photos over its own hotspot, so the Live status says where it is going. */
        const val HOTSPOT_STILL_FETCHING = "안경 시야: 안경 핫스팟에서 방금 찍은 사진을 가져오는 중…"
        /** P26: the shutter went out but the glasses stored nothing new, so no photo is sent this turn. */
        const val NO_NEW_GLASSES_PHOTO = "안경 시야: 새 사진이 촬영되지 않았습니다 — 이전 사진은 다시 보내지 않습니다"
        /** The glasses store a fresh photo a moment after the shutter before the media list shows it. */
        const val HOTSPOT_STORE_WAIT_MS = 200L
        /** Sent once after a hotspot still, so Gemini answers about the photo it was just handed. */
        const val HOTSPOT_STILL_NOTE = "방금 안경으로 찍은 사진입니다."
        /** Same wait the client uses before a text turn that follows a realtime photo frame. */
        const val HOTSPOT_STILL_INGEST_WAIT_MS = 150L
        /** A failed automatic still holds the next one back this long (see the cooldown field). */
        const val STILL_FAILURE_COOLDOWN_MS = 6_000L
        /** `packets=0/40, bytes=12288` inside [HeyCyanThumbnailReceiver]'s failure message. */
        val STILL_TRANSFER_STATE = Regex("packets=(\\d+)/(-?\\d+),\\s*bytes=(\\d+)")
        const val MAX_FRAME_EDGE_PX = 768
        const val JPEG_QUALITY = 72
        /** A live frame older than this is stale (stream stalled); a still is taken instead. */
        const val STREAM_FRAME_MAX_AGE_MS = 3_000L
        const val RESERVED_FOR_MANUAL = 2
        /** Longest a per-turn photo waits for the reply audio to finish. */
        const val REPLY_DRAIN_WAIT_MS = 1_500L
        const val MANUAL_IMAGE_DEDUPE_MS = 4_000L
        /** 🌿 시선 고정: the stillness detector sees at most two frames a second. */
        const val GAZE_FEED_INTERVAL_MS = 500L
        const val SIGNATURE_EDGE = 8
        /** Mean grey-level change (0-255) over the 8x8 signature that counts as a new view. */
        const val SCENE_CHANGE_THRESHOLD = 6
    }
}
