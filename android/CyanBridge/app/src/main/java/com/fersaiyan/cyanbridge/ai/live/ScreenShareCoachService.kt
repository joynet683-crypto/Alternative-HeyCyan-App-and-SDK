package com.fersaiyan.cyanbridge.ai.live

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.fersaiyan.cyanbridge.R
import java.io.ByteArrayOutputStream

/**
 * 📺 화면 공유 코치의 캡처 서비스 (v5, 2026-12-17).
 *
 * Android 14+ rules it follows:
 *
 * - the `mediaProjection` foreground service is started **before** `getMediaProjection()`;
 * - a [MediaProjection.Callback] is registered (Android 14 throws without one);
 * - the ongoing notification appears first (with a ⏹ 중지 action) and is removed when the share ends;
 * - `stopForeground` + `MediaProjection.stop()` + `VirtualDisplay.release()` + `ImageReader.close()`
 *   run together, so the screen-share indicator disappears with the session.
 *
 * No overlay (`SYSTEM_ALERT_WINDOW`) is used: the service only *sends* screen frames to Gemini, and
 * the user hears the coaching through the Bluetooth earphones while another app is on screen.
 */
class ScreenShareCoachService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var lastFrameMs = 0L
    private var startedAtMs = 0L
    private var framesSent = 0
    /** When the Live session last had a frame sink; 0 while one is attached. */
    private var sinkMissingSinceMs = 0L
    private var stopping = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The user stopped the share from the system UI (the status bar chip or the dialog).
            Log.i(TAG, "MediaProjection stopped by the system")
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val handlerThread = HandlerThread("pocket-screen-share")
        handlerThread.start()
        thread = handlerThread
        handler = Handler(handlerThread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode != Activity.RESULT_OK || data == null) {
                    Log.w(TAG, "Screen share start without a consent result (code=$resultCode)")
                    stopSelf()
                    return START_NOT_STICKY
                }
                // The notification has to be up before the projection exists (Android 14+).
                if (!startForegroundWithStatus("화면 공유를 준비하는 중…")) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!startCapture(resultCode, data)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_NOT_STICKY
            }
        }
        // A restart without an intent cannot resume a projection (the consent Intent is gone).
        stopSelf()
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, data: Intent): Boolean {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager == null) {
            Log.e(TAG, "MediaProjectionManager unavailable")
            return false
        }
        val metrics = resources.displayMetrics
        val screenWidth = metrics.widthPixels.coerceAtLeast(1)
        val screenHeight = metrics.heightPixels.coerceAtLeast(1)
        val scale = minOf(1f, MAX_WIDTH.toFloat() / screenWidth)
        val width = ((screenWidth * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val height = ((screenHeight * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val density = metrics.densityDpi

        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = imageReader
        val projectionManager = manager
        val mediaProjection = runCatching { projectionManager.getMediaProjection(resultCode, data) }
            .onFailure { Log.e(TAG, "getMediaProjection failed", it) }
            .getOrNull()
        if (mediaProjection == null) {
            imageReader.close()
            reader = null
            return false
        }
        projection = mediaProjection
        mediaProjection.registerCallback(projectionCallback, handler)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "pocket-screen-share",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            handler,
        )
        imageReader.setOnImageAvailableListener({ available -> onImage(available, width, height) }, handler)
        startedAtMs = System.currentTimeMillis()
        ScreenShareCoach.setActive(true)
        updateNotification("화면 공유 중 · 이어폰으로 코칭합니다")
        Log.i(TAG, "Screen share started ${width}x$height (screen ${screenWidth}x$screenHeight, dpi $density)")
        return true
    }

    /** One mirrored frame: throttled, cropped, scaled JPEG handed to the Live session. */
    private fun onImage(reader: ImageReader, width: Int, height: Int) {
        val image: Image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = System.currentTimeMillis()
            if (now - lastFrameMs < FRAME_INTERVAL_MS) return
            if (ScreenShareCoach.frameSink == null) {
                // The Live session closed: nothing consumes the frames any more.
                val missingSince = sinkMissingSinceMs
                if (missingSince == 0L) {
                    sinkMissingSinceMs = now
                } else if (now - missingSince >= MISSING_SINK_TIMEOUT_MS) {
                    Log.i(TAG, "No Live session attached for ${now - missingSince} ms; stopping the screen share")
                    stopSelf()
                }
                return
            }
            sinkMissingSinceMs = 0L
            lastFrameMs = now
            val jpeg = encode(image, width, height) ?: return
            framesSent += 1
            ScreenShareCoach.offerFrame(jpeg, now)
            if (framesSent % 15 == 0) updateNotification("화면 공유 중 · ${framesSent}장 전송")
        } finally {
            image.close()
        }
    }

    private fun encode(image: Image, width: Int, height: Int): ByteArray? = runCatching {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + if (rowPadding > 0) rowPadding / pixelStride else 0
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        plane.buffer.rewind()
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = if (paddedWidth != width) {
            Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
        } else {
            padded
        }
        val bytes = ByteArrayOutputStream()
        cropped.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
        cropped.recycle()
        bytes.toByteArray()
    }.onFailure { Log.w(TAG, "Frame encode failed: ${it.javaClass.simpleName}") }.getOrNull()

    private fun startForegroundWithStatus(text: String): Boolean {
        val stopIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, ScreenShareCoachService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("📺 화면 공유 코치 · 제미나이 포켓")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "$text\n화면 프레임만 제미나이로 보냅니다. 이어폰으로 코칭을 들으며 다른 앱을 그대로 쓰세요."
            ))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(NotificationCompat.Action.Builder(0, "⏹ 중지", stopIntent).build())
            .build()
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, types)
        }.onFailure { Log.e(TAG, "Unable to start the screen-share foreground service", it) }.isSuccess
    }

    private fun updateNotification(text: String) {
        if (stopping) return
        runCatching { startForegroundWithStatus(text) }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "화면 공유 코치", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "화면 공유 코치 세션이 켜져 있는 동안 표시됩니다"
                    setShowBadge(false)
                },
            )
        }
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    /** Every resource of the share is let go here, once. */
    private fun release() {
        if (stopping) return
        stopping = true
        ScreenShareCoach.setActive(false)
        reader?.setOnImageAvailableListener(null, null)
        runCatching { reader?.close() }
        reader = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }
        projection = null
        thread?.quitSafely()
        thread = null
        handler = null
        val seconds = if (startedAtMs > 0L) (System.currentTimeMillis() - startedAtMs) / 1000 else 0L
        Log.i(TAG, "Screen share released after ${seconds}s, $framesSent frames")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(NOTIFICATION_ID)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "ScreenShareCoach"
        const val ACTION_START = "com.joynet.geminipocket.action.SCREEN_SHARE_START"
        const val ACTION_STOP = "com.joynet.geminipocket.action.SCREEN_SHARE_STOP"
        const val EXTRA_RESULT_CODE = "screen_share_result_code"
        const val EXTRA_RESULT_DATA = "screen_share_result_data"
        private const val CHANNEL_ID = "pocket_screen_share"
        private const val NOTIFICATION_ID = 7055

        /** The mirrored surface is scaled to this width, so a frame is ~50~90 KB JPEG, not a 4K screen. */
        const val MAX_WIDTH = 540

        /** About one frame a second is enough context for a lecture or a PDF page. */
        const val FRAME_INTERVAL_MS = 700L
        private const val JPEG_QUALITY = 55

        /** After this long with no Live session attached, the share closes itself. */
        private const val MISSING_SINK_TIMEOUT_MS = 30_000L

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenShareCoachService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            runCatching { context.startForegroundService(intent) }
                .onFailure { Log.e(TAG, "Unable to start the screen-share service", it) }
        }

        fun stop(context: Context) {
            // stopService works from any app state (a background startService would be refused), and it
            // reaches onDestroy, which releases the projection and removes the notification.
            runCatching { context.stopService(Intent(context, ScreenShareCoachService::class.java)) }
                .onFailure { Log.w(TAG, "Unable to stop the screen-share service", it) }
        }
    }
}
