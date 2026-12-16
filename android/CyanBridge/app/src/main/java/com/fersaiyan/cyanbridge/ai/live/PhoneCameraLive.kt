package com.fersaiyan.cyanbridge.ai.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.core.content.ContextCompat
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * "폰 카메라 Live": with no glasses connected, the phone's own camera stands in for the W630 camera,
 * so Gemini Live, the AI 비서관 frame gate, memos with a snapshot and the shorts buffer all work
 * before (or without) the glasses.
 *
 * Only the HeyCyan/W630 line and a phone with no glasses profile selected use it: another glasses
 * family keeps its own vision path.
 */
object PhoneCameraLive {
    /** On by default: the glasses camera is simply not there to use. */
    fun isEnabled(context: Context): Boolean =
        runCatching { AssistantPrefs.AssistantSecretary.phoneCameraLive[context.applicationContext] }
            .getOrDefault(true)

    fun setEnabled(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.AssistantSecretary.phoneCameraLive[context.applicationContext] = enabled }
    }

    /**
     * "안경 연결 시에도 폰 카메라로 보기" — P26 기본값은 켜짐(하이브리드). The glasses stay the audio
     * path (Bluetooth headset) while the phone's own camera supplies the image: the response is about
     * a second, nothing drops when Wi-Fi changes, and no per-turn hotspot wait. The W630's 1.5 Mbit/s
     * Wi-Fi video stream and its SCO voice also interfere on the 2.4 GHz band, which the phone camera
     * avoids. Only a user who turned it off gets the glasses camera back.
     */
    fun forceWithGlasses(context: Context): Boolean =
        runCatching { AssistantPrefs.AssistantSecretary.phoneCameraForceWithGlasses[context.applicationContext] }
            .getOrDefault(true)

    fun setForceWithGlasses(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.AssistantSecretary.phoneCameraForceWithGlasses[context.applicationContext] = enabled }
    }

    /** True when a glasses camera of the selected family is actually connected right now. */
    fun glassesConnected(context: Context): Boolean {
        val deviceClass = DeviceProfileStore.selectedClass(context)
        return when (deviceClass) {
            DeviceClass.HEY_CYAN ->
                runCatching { com.oudmon.ble.base.bluetooth.BleOperateManager.getInstance().isConnected }
                    .getOrDefault(false)
            // A phone profile: there are no glasses to wait for.
            DeviceClass.UNKNOWN, DeviceClass.GENERIC_AUDIO -> false
            // Any other glasses family keeps its own capture path; do not take its vision over.
            else -> true
        }
    }

    /**
     * The phone camera takes over when it is enabled and no glasses camera is connected, or — P26's
     * default, the hybrid — when "안경 연결 시에도 폰 카메라로 보기" is on for the W630 line (or a phone
     * profile): the glasses keep being the audio path only. Another glasses family (Meta, EyeVue,
     * Mentra…) keeps its own capture path, because this camera is built for the W630 line.
     */
    fun shouldUse(context: Context): Boolean {
        if (!isEnabled(context)) return false
        if (!glassesConnected(context)) return true
        return forceWithGlasses(context) && standsInForSelectedFamily(context)
    }

    /** The selected family whose vision the phone camera is allowed to take over. */
    private fun standsInForSelectedFamily(context: Context): Boolean = when (DeviceProfileStore.selectedClass(context)) {
        DeviceClass.HEY_CYAN, DeviceClass.UNKNOWN, DeviceClass.GENERIC_AUDIO -> true
        else -> false
    }

    /** What the preview label says about the glasses beside a phone-camera Live session. */
    fun visionSourceNote(context: Context): String =
        if (glassesConnected(context)) "안경은 오디오만" else "안경 미연결"

    fun hasPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
        context.applicationContext,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED

    /** "전면" / "후면" for the preview label. */
    fun lensLabel(front: Boolean): String = if (front) "전면" else "후면"
}

/**
 * A small Camera2 session for the phone-as-camera Live mode.
 *
 * Two outputs share one `TEMPLATE_PREVIEW` repeating request:
 * - a hardware [TextureView] preview — the camera renders straight into the view's surface, so the
 *   picture is the sensor's own 30 fps stream at full sharpness with no CPU work at all;
 * - an [ImageReader] (1280×720 when the phone has it) that becomes upright JPEG frames at ~2 FPS for
 *   the Live vision gate, memos and the Shorts buffer.
 *
 * The earlier version converted every frame to a bitmap and set it on an `ImageView`, which is why
 * the preview looked slow and soft. Nothing in the preview path touches the CPU now.
 *
 * CameraX is not part of this app, and a preview does not justify a new dependency: Camera2 keeps
 * the build as it is. [onFrame] runs on this class's own thread.
 */
class PhoneCameraSource(
    context: Context,
    private val onFrame: (jpeg: ByteArray, atMs: Long) -> Unit,
    private val onStatus: (String) -> Unit,
) {
    /** The Activity context: [android.view.Display] rotation is read from it (the app context has none). */
    private val uiContext: Context = context
    private val appContext = context.applicationContext
    private val manager: CameraManager? =
        appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val thread = HandlerThread("w630-phone-camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var sensorOrientation = 90
    @Volatile private var captureSize: Size = Size(TARGET_WIDTH, TARGET_HEIGHT)
    private var lastFrameAtMs = 0L

    /** The hardware preview: the camera draws into this view's surface directly. */
    private var previewView: TextureView? = null
    // Written on the UI thread, read on the camera thread: the session targets this Surface, so
    // both sides must see the same value.
    @Volatile private var previewSurface: Surface? = null

    @Volatile private var facing = CameraCharacteristics.LENS_FACING_BACK
    @Volatile private var running = false
    @Volatile private var opening = false

    /** The newest upright JPEG, for the Live screen's 사진 button. */
    @Volatile var latestJpeg: ByteArray? = null
        private set

    val isFront: Boolean get() = facing == CameraCharacteristics.LENS_FACING_FRONT

    /**
     * 제미나이에 보내는 프레임의 **세로/가로 비율** (720×1280 이면 1.78 = 16/9).
     *
     * [applyPreviewTransform] 이 이 프레임 전체를 잘림 없이 center-fit 으로 그리므로, 미리보기 박스 높이가
     * `폭 × 이 비율` 보다 작으면 그림이 그만큼 작아지고 좌우에 배경 여백이 생긴다(제미나이 포켓 v3의 "미리보기가
     * 다시 작아짐"). Live 화면은 이 값으로 박스 높이를 잡아 화면 폭을 꽉 채운다. 카메라가 실제로 고른
     * [captureSize] 가 9:16 이 아니면(예: 4:3) 그 비율이 그대로 쓰이므로 여백이 생기지 않는다.
     */
    val previewAspectRatio: Float
        get() {
            val shortSide = min(captureSize.width, captureSize.height).toFloat()
            val longSide = max(captureSize.width, captureSize.height).toFloat()
            if (shortSide <= 0f) return 16f / 9f
            val turned = displayRotation() == Surface.ROTATION_90 || displayRotation() == Surface.ROTATION_270
            return if (turned) shortSide / longSide else longSide / shortSide
        }

    /**
     * Hands the [TextureView] that shows the live picture. The session is rebuilt with the view's
     * surface as a second target as soon as the surface exists (and again if the card is hidden).
     */
    fun bindPreview(view: TextureView) {
        previewView = view
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                // The view owns the buffer now: give the SurfaceTexture the upright frame size the
                // transform below is computed for, before the camera writes its first frame.
                val previous = previewSurface
                runCatching { previewSurface = Surface(surfaceTexture) }
                applyPreviewTransform()
                // The camera thread still holds the old surface in the running session, so the
                // session is closed there before the old surface is released.
                val posted = postToCamera {
                    closeSession()
                    runCatching { previous?.release() }
                    restartSession()
                }
                if (!posted) runCatching { previous?.release() }
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                applyPreviewTransform()
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                val detached = postToCamera {
                    closeSession()
                    runCatching { previewSurface?.release() }
                    previewSurface = null
                    restartSession()
                }
                if (!detached) {
                    runCatching { previewSurface?.release() }
                    previewSurface = null
                }
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
        if (view.isAvailable && view.surfaceTexture != null) {
            val previous = previewSurface
            runCatching { previewSurface = Surface(view.surfaceTexture!!) }
            applyPreviewTransform()
            val posted = postToCamera {
                closeSession()
                runCatching { previous?.release() }
                restartSession()
            }
            if (!posted) runCatching { previous?.release() }
        }
    }

    /**
     * Lets go of the preview view without touching its buffer from the UI thread.
     *
     * The camera thread may still be drawing into [previewSurface] (the capture session targets it),
     * and releasing a Surface under a running session on the caller's thread is what could tear the
     * preview down mid-frame or crash the camera callback. So the session is closed and the surface
     * released on the camera thread, and the frame loop is rebuilt right after: with both outputs
     * when a new view has been bound, with the ImageReader alone when the preview is simply gone
     * (Live keeps receiving frames).
     */
    fun unbindPreview(view: TextureView) {
        if (previewView === view) previewView = null
        val detached = postToCamera {
            closeSession()
            runCatching { previewSurface?.release() }
            previewSurface = null
            restartSession()
        }
        if (!detached) {
            // The camera thread has already quit: nothing can be drawing into the surface any more.
            runCatching { previewSurface?.release() }
            previewSurface = null
        }
    }

    fun start(): Boolean {
        if (!PhoneCameraLive.hasPermission(appContext)) {
            onStatus("폰 카메라: 카메라 권한이 없어 음성만 사용합니다")
            return false
        }
        if (running) return true
        running = true
        openCamera()
        return true
    }

    fun switchLens() {
        if (!running) return
        facing = if (facing == CameraCharacteristics.LENS_FACING_BACK) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        onStatus("폰 카메라: ${PhoneCameraLive.lensLabel(isFront)} 카메라로 전환합니다")
        postToCamera {
            closeCamera()
            openCameraOnHandler()
        }
    }

    fun stop() {
        running = false
        latestJpeg = null
        postToCamera { closeCamera() }
    }

    fun close() {
        stop()
        runCatching { thread.quitSafely() }
    }

    private fun openCamera() {
        postToCamera { openCameraOnHandler() }
    }

    /**
     * Hands work to the camera thread, or reports that the thread has already quit (after [close]).
     * A post that arrives once the [HandlerThread] ended would otherwise be dropped silently, and
     * closing a session from the UI thread is exactly what this class must not do.
     */
    private fun postToCamera(block: Runnable): Boolean =
        if (thread.isAlive) runCatching { handler.post(block) }.getOrDefault(false) else false

    private fun openCameraOnHandler() {
        if (!running || opening) return
        val manager = manager ?: run {
            onStatus("폰 카메라를 사용할 수 없습니다")
            running = false
            return
        }
        opening = true
        try {
            val cameraId = pickCameraId(manager, facing) ?: run {
                onStatus("폰 카메라를 찾지 못했습니다")
                running = false
                opening = false
                return
            }
            val characteristics = manager.getCameraCharacteristics(cameraId)
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val sizes = characteristics
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.YUV_420_888)
            val size = chooseCaptureSize(sizes)
            captureSize = size
            val imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
            reader = imageReader
            imageReader.setOnImageAvailableListener({ source -> onImageAvailable(source) }, handler)
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    device = camera
                    startSession(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    opening = false
                    runCatching { camera.close() }
                    device = null
                    if (running) onStatus("폰 카메라 연결이 끊겼습니다")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    opening = false
                    runCatching { camera.close() }
                    device = null
                    Log.w(TAG, "Phone camera error $error")
                    onStatus("폰 카메라 오류($error): 음성만 사용합니다")
                }
            }, handler)
        } catch (error: Exception) {
            opening = false
            Log.w(TAG, "Phone camera could not open: ${error.javaClass.simpleName} ${error.message}")
            onStatus("폰 카메라를 열지 못했습니다: ${error.message ?: error.javaClass.simpleName}")
            running = false
        }
    }

    /** Rebuilds the repeating session around the outputs that exist right now. */
    private fun startSession(camera: CameraDevice) {
        val readerSurface = reader?.surface ?: return
        val preview = previewSurface
        val targets = mutableListOf(readerSurface)
        if (preview != null && preview.isValid) targets += preview
        val request = runCatching {
            camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                targets.forEach { addTarget(it) }
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }.build()
        }.getOrNull() ?: return
        runCatching {
            camera.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    session = configured
                    runCatching { configured.setRepeatingRequest(request, null, handler) }
                    // setTransform touches the View, so it belongs on the UI thread.
                    previewView?.post { applyPreviewTransform() }
                    onStatus(
                        if (targets.size > 1) {
                            "폰 카메라 Live: ${PhoneCameraLive.lensLabel(isFront)} 카메라 · ${captureSize.width}×${captureSize.height}"
                        } else {
                            "폰 카메라 Live: ${PhoneCameraLive.lensLabel(isFront)} 카메라 준비 중"
                        },
                    )
                }

                override fun onConfigureFailed(configured: CameraCaptureSession) {
                    onStatus("폰 카메라 세션을 열지 못했습니다")
                }
            }, handler)
        }.onFailure { error ->
            Log.w(TAG, "Phone camera session failed: ${error.javaClass.simpleName}")
            onStatus("폰 카메라 세션을 열지 못했습니다")
        }
    }

    /** Session rebuild after the preview surface appeared or went away. */
    private fun restartSession() {
        val camera = device ?: return
        if (!running) return
        closeSession()
        startSession(camera)
    }

    private fun closeSession() {
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        session = null
    }

    private fun closeCamera() {
        closeSession()
        runCatching { reader?.close() }
        reader = null
        runCatching { device?.close() }
        device = null
    }

    /**
     * Makes the hardware preview upright and shows the whole frame without stretching it.
     *
     * A [TextureView] already receives the camera preview turned to the display's orientation (the
     * HAL gives a portrait buffer while the phone is upright) and stretches that buffer over the
     * whole view by itself. The earlier version rotated this upright picture by `sensorOrientation`
     * (90°) on top of that, which is exactly why the Galaxy showed the scene lying on its side.
     *
     * So the transform starts by taking the view's own stretch back, then scales uniformly to show
     * the *whole* frame (center fit, nothing squashed or cut off), rotates only when the display
     * itself is turned, and mirrors a front camera like a mirror. The sensor angle stays in
     * [rotationDegrees] for the JPEG frames, because the [ImageReader] does receive the raw sensor
     * buffer.
     *
     * P27(v60): this used to be a center *crop* (`max`) to fill the card. The [ImageReader] hands
     * Gemini the full 720×1280 frame, so cropping the preview hid nearly half of the height the AI
     * was actually looking at — the viewfinder and the recognition range disagreed. A center *fit*
     * (`min`) keeps every pixel of the sent frame on screen; the leftover strip beside a 9:16
     * picture is the card's own `bg_dark` background, so nothing looks cut.
     */
    private fun applyPreviewTransform() {
        val view = previewView ?: return
        val viewWidth = view.width
        val viewHeight = view.height
        if (viewWidth <= 0 || viewHeight <= 0) return
        val rotation = displayRotation()
        // The frame TextureView draws is the upright one — the camera's landscape stream turned for the
        // display — so its content space is the same 720×1280 whatever the phone's rotation.
        val bufferWidth = min(captureSize.width, captureSize.height)
        val bufferHeight = max(captureSize.width, captureSize.height)
        runCatching { view.surfaceTexture?.setDefaultBufferSize(bufferWidth, bufferHeight) }

        val angle = when (rotation) {
            Surface.ROTATION_90 -> -90f
            Surface.ROTATION_270 -> 90f
            Surface.ROTATION_180 -> 180f
            else -> 0f
        }
        val turned = angle == -90f || angle == 90f
        val shownWidth = if (turned) bufferHeight else bufferWidth
        val shownHeight = if (turned) bufferWidth else bufferHeight
        val scale = min(viewWidth.toFloat() / shownWidth, viewHeight.toFloat() / shownHeight)
        val centerX = viewWidth / 2f
        val centerY = viewHeight / 2f
        runCatching {
            val matrix = Matrix()
            // 1) Undo the stretch TextureView applies to the buffer by itself.
            matrix.postScale(bufferWidth.toFloat() / viewWidth, bufferHeight.toFloat() / viewHeight)
            // 2) Uniform center fit: the whole frame the AI sees, never squashed or cut off.
            matrix.postScale(scale, scale, centerX, centerY)
            // 3) A phone held sideways needs the quarter turn; upright portrait is already correct.
            if (angle != 0f) matrix.postRotate(angle, centerX, centerY)
            // 4) A front camera reads like a mirror.
            if (isFront) matrix.postScale(-1f, 1f, centerX, centerY)
            view.setTransform(matrix)
        }.onFailure { Log.w(TAG, "Preview transform failed: ${it.javaClass.simpleName}") }
    }

    private fun onImageAvailable(source: ImageReader) {
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = System.currentTimeMillis()
            if (!running || now - lastFrameAtMs < FRAME_GAP_MS) return
            lastFrameAtMs = now
            val width = image.width
            val height = image.height
            val nv21 = runCatching { image.toNv21() }.getOrNull() ?: return
            val raw = ByteArrayOutputStream().use { output ->
                YuvImage(nv21, ImageFormat.NV21, width, height, null)
                    .compressToJpeg(Rect(0, 0, width, height), RAW_JPEG_QUALITY, output)
                output.toByteArray()
            }
            val decoded = runCatching { BitmapFactory.decodeByteArray(raw, 0, raw.size) }.getOrNull() ?: return
            // Samsung Galaxy cameras deliver a landscape sensor buffer; the frames sent to Gemini and
            // kept in W630_Photos must be upright too, not just the preview.
            val upright = rotate(decoded, rotationDegrees())
            val jpeg = ByteArrayOutputStream().use { output ->
                upright.compress(Bitmap.CompressFormat.JPEG, LIVE_JPEG_QUALITY, output)
                output.toByteArray()
            }
            latestJpeg = jpeg
            onFrame(jpeg, now)
        } catch (error: Exception) {
            Log.w(TAG, "Phone camera frame dropped: ${error.javaClass.simpleName}")
        } finally {
            runCatching { image.close() }
        }
    }

    /**
     * The clockwise angle that makes this frame upright: `sensorOrientation` corrected by the display
     * rotation, negated for the front camera exactly as Camera2's own JPEG-orientation helper does.
     */
    private fun rotationDegrees(): Int {
        val displayDegrees = displayRotationDegrees()
        val signed = if (isFront) -displayDegrees else displayDegrees
        return ((sensorOrientation + signed) % 360 + 360) % 360
    }

    /** The display's own rotation constant ([Surface.ROTATION_0] while the phone stands upright). */
    private fun displayRotation(): Int = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            uiContext.display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            val windowManager = uiContext.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
    }.getOrDefault(Surface.ROTATION_0)

    private fun displayRotationDegrees(): Int = when (displayRotation()) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return bitmap
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        val rotated = runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun pickCameraId(manager: CameraManager, wanted: Int): String? = runCatching {
        val ids = manager.cameraIdList
        ids.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wanted
        } ?: ids.firstOrNull()
    }.getOrNull()

    /** 720p when the phone has it (sharp enough for Gemini and Shorts), else the closest size. */
    private fun chooseCaptureSize(sizes: Array<Size>?): Size {
        val available = sizes?.takeIf { it.isNotEmpty() } ?: return Size(TARGET_WIDTH, TARGET_HEIGHT)
        listOf(Size(1280, 720), Size(960, 720), Size(640, 480)).forEach { preferred ->
            val match = available.firstOrNull {
                it.width == preferred.width && it.height == preferred.height
            }
            if (match != null) return match
            val swapped = available.firstOrNull {
                it.width == preferred.height && it.height == preferred.width
            }
            if (swapped != null) return swapped
        }
        return available.minByOrNull { abs(it.width - TARGET_WIDTH) + abs(it.height - TARGET_HEIGHT) }
            ?: Size(TARGET_WIDTH, TARGET_HEIGHT)
    }

    /** YUV_420_888 → NV21, the layout [YuvImage] wants; strides are honoured per plane. */
    private fun Image.toNv21(): ByteArray {
        val width = width
        val height = height
        val ySize = width * height
        val chromaWidth = max(1, width / 2)
        val chromaHeight = max(1, height / 2)
        val nv21 = ByteArray(ySize + chromaWidth * chromaHeight * 2)
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        for (row in 0 until height) {
            for (col in 0 until width) {
                nv21[row * width + col] = yBuffer.get(row * yRowStride + col * yPixelStride)
            }
        }
        var offset = ySize
        for (row in 0 until chromaHeight) {
            for (col in 0 until chromaWidth) {
                nv21[offset++] = vBuffer.get(row * vPlane.rowStride + col * vPlane.pixelStride)
                nv21[offset++] = uBuffer.get(row * uPlane.rowStride + col * uPlane.pixelStride)
            }
        }
        return nv21
    }

    private companion object {
        const val TAG = "PhoneCameraLive"
        const val TARGET_WIDTH = 1280
        const val TARGET_HEIGHT = 720
        /** 2 FPS: enough for the 1 FPS speech cadence and cheap on battery. */
        const val FRAME_GAP_MS = 500L
        const val RAW_JPEG_QUALITY = 88
        const val LIVE_JPEG_QUALITY = 85
    }
}
