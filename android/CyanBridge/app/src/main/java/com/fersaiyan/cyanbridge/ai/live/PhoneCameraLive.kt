package com.fersaiyan.cyanbridge.ai.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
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
import androidx.core.content.ContextCompat
import com.fersaiyan.cyanbridge.devices.DeviceProfileStore
import com.fersaiyan.cyanbridge.shared.devices.DeviceClass
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max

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

    /** The phone camera takes over only when it is enabled and no glasses camera is connected. */
    fun shouldUse(context: Context): Boolean = isEnabled(context) && !glassesConnected(context)

    fun hasPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
        context.applicationContext,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED

    /** "전면" / "후면" for the preview label. */
    fun lensLabel(front: Boolean): String = if (front) "전면" else "후면"
}

/**
 * A small Camera2 session for the phone-as-camera Live mode: a repeating YUV preview stream, turned
 * into upright JPEG frames at ~2 FPS. Each frame is handed to [onFrame] (the Live vision gate decides
 * when one goes to Gemini) and, throttled, to [onPreview] as a bitmap for the Live screen's card.
 *
 * CameraX is not part of this app, and a camera preview does not justify a new dependency here:
 * Camera2 + ImageReader keeps the build as it is. Every callback runs on this class's own thread;
 * [onPreview] must post to the main thread itself.
 */
class PhoneCameraSource(
    context: Context,
    private val onFrame: (jpeg: ByteArray, atMs: Long) -> Unit,
    private val onPreview: (bitmap: Bitmap, label: String) -> Unit,
    private val onStatus: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val manager: CameraManager? =
        appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val thread = HandlerThread("w630-phone-camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var sensorOrientation = 90
    private var lastFrameAtMs = 0L
    private var lastPreviewAtMs = 0L

    @Volatile private var facing = CameraCharacteristics.LENS_FACING_BACK
    @Volatile private var running = false
    @Volatile private var opening = false

    /** The newest upright JPEG, for the Live screen's 사진 button. */
    @Volatile var latestJpeg: ByteArray? = null
        private set

    val isFront: Boolean get() = facing == CameraCharacteristics.LENS_FACING_FRONT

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
        handler.post {
            closeCamera()
            openCameraOnHandler()
        }
    }

    fun stop() {
        running = false
        latestJpeg = null
        handler.post { closeCamera() }
    }

    fun close() {
        stop()
        runCatching { thread.quitSafely() }
    }

    private fun openCamera() {
        handler.post { openCameraOnHandler() }
    }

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
            val size = chooseSize(sizes, TARGET_WIDTH, TARGET_HEIGHT)
            val imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = imageReader
            imageReader.setOnImageAvailableListener({ source -> onImageAvailable(source) }, handler)
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    device = camera
                    startSession(camera, imageReader.surface)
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

    private fun startSession(camera: CameraDevice, surface: android.view.Surface) {
        val request = runCatching {
            camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }.build()
        }.getOrNull() ?: return
        runCatching {
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    session = configured
                    runCatching { configured.setRepeatingRequest(request, null, handler) }
                    onStatus("폰 카메라 Live: ${PhoneCameraLive.lensLabel(isFront)} 카메라로 시야를 봅니다")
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

    private fun closeCamera() {
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        session = null
        runCatching { reader?.close() }
        reader = null
        runCatching { device?.close() }
        device = null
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
            val upright = rotate(decoded, sensorOrientation)
            val jpeg = ByteArrayOutputStream().use { output ->
                upright.compress(Bitmap.CompressFormat.JPEG, LIVE_JPEG_QUALITY, output)
                output.toByteArray()
            }
            latestJpeg = jpeg
            onFrame(jpeg, now)
            if (now - lastPreviewAtMs >= PREVIEW_GAP_MS) {
                lastPreviewAtMs = now
                onPreview(upright, PhoneCameraLive.lensLabel(isFront))
            }
        } catch (error: Exception) {
            Log.w(TAG, "Phone camera frame dropped: ${error.javaClass.simpleName}")
        } finally {
            runCatching { image.close() }
        }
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

    private fun chooseSize(sizes: Array<Size>?, targetWidth: Int, targetHeight: Int): Size {
        val available = sizes?.takeIf { it.isNotEmpty() } ?: return Size(targetWidth, targetHeight)
        return available.minByOrNull { abs(it.width - targetWidth) + abs(it.height - targetHeight) }
            ?: Size(targetWidth, targetHeight)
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
        const val TARGET_WIDTH = 640
        const val TARGET_HEIGHT = 480
        /** 2 FPS: enough for the 1 FPS speech cadence and cheap on battery. */
        const val FRAME_GAP_MS = 500L
        const val PREVIEW_GAP_MS = 400L
        const val RAW_JPEG_QUALITY = 80
        const val LIVE_JPEG_QUALITY = 75
    }
}
