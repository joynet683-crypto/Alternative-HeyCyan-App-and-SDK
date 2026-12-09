package com.fersaiyan.cyanbridge.ai.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The `[GAZE_FIXED]` signal 🌿 말없는 동행자 sends into the Live session when the wearer stops walking
 * and holds the camera on one subject (#1858).
 */
object GazeFixText {
    /** The exact clientContent turn the mode's prompt is written to expect. */
    const val REQUEST =
        "[GAZE_FIXED] 사용자가 걸음을 멈추고 눈앞의 대상을 바라보고 있습니다. 짧게 해설해 주세요."

    /** The Live screen's subtle indicator while the request goes out. */
    const val STATUS = "🌿 시선 고정 감지 · 해설 요청"

    /**
     * 📚 수학·영어 문제 풀이 (#2004): the same client-side stillness check, at 2.5 s, asking for the
     * problem to be read from the newest high-resolution frame and saved with `save_study_solution`.
     */
    const val REQUEST_STUDY =
        "[GAZE_FIXED_STUDY] 사용자가 수학 또는 영어 문제를 2.5초 이상 응시하고 있습니다. " +
            "최신 고선명 카메라 프레임에서 문제를 판독해 음성 요약과 save_study_solution 저장을 수행하세요."

    /** The Live screen's chip while 📚 문제 풀이 reads the page. */
    const val STATUS_STUDY = "📚 시선 고정 · 문제 풀이 요청"

    /**
     * 🎨 그림 도슨트 (P13): the same client-side stillness check at 3 s, asking for the work in the newest
     * frame to be narrated the way a museum docent would — never a made-up title.
     */
    const val REQUEST_DOCENT =
        "[GAZE_FIXED_DOCENT] 사용자가 그림·전시물을 3초 이상 응시하고 있습니다. " +
            "최신 카메라 프레임의 작품을 도슨트처럼 3~4문장(음성 20~30초)으로 해설하세요. " +
            "확실하지 않은 작품명·작가는 지어내지 말고 보이는 화풍·색감·구도·소재로 솔직히 설명하세요."

    /** The Live screen's chip while 🎨 그림 도슨트 narrates the work. */
    const val STATUS_DOCENT = "🎨 시선 고정 · 그림 해설 요청"
}

/** How long the Live screen keeps 🌿 시선 고정 감지 · 해설 요청 on screen after a trigger. */
object GazeFixStatus {
    const val SHOW_MS = 6_000L

    private val _lastTriggeredAtMs = MutableStateFlow(0L)
    val lastTriggeredAtMs: StateFlow<Long> = _lastTriggeredAtMs.asStateFlow()

    /** The line the chip shows: the narrator's, or 📚 문제 풀이's when that mode triggered. */
    private val _lastStatus = MutableStateFlow(GazeFixText.STATUS)
    val lastStatus: StateFlow<String> = _lastStatus.asStateFlow()

    fun triggered(atMs: Long = System.currentTimeMillis(), status: String = GazeFixText.STATUS) {
        _lastStatus.value = status
        _lastTriggeredAtMs.value = atMs
    }
}

/**
 * The 64×64 grayscale frame the detector compares: 4,096 bytes, one luminance value per cell.
 * Shrinking to 64×64 throws away detail on purpose — a tree, a sign or a bird keeps the same coarse
 * shape while a walking wearer changes it every frame.
 */
object GazeFixFrame {
    const val GRID = 64
    const val SIZE = GRID * GRID

    /** One decoded frame (any size) as a 64×64 grey [SIZE]-byte array. Thread-safe; recycles its copy. */
    fun luma(bitmap: Bitmap): ByteArray {
        val small = if (bitmap.width == GRID && bitmap.height == GRID) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, GRID, GRID, true)
        }
        val pixels = IntArray(SIZE)
        try {
            small.getPixels(pixels, 0, GRID, 0, 0, GRID, GRID)
        } finally {
            if (small !== bitmap) small.recycle()
        }
        return ByteArray(SIZE) { index -> luminance(pixels[index]) }
    }

    /** A JPEG frame (phone camera or glasses still) as a 64×64 grey array; null when it cannot decode. */
    fun luma(jpeg: ByteArray): ByteArray? {
        if (jpeg.isEmpty()) return null
        val options = BitmapFactory.Options().apply {
            // A 64×64 target needs no detail: 1/8 is already small enough for every camera frame.
            inSampleSize = 8
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) }.getOrNull()
            ?: return null
        return try {
            luma(decoded)
        } finally {
            decoded.recycle()
        }
    }

    /** 3:6:1 RGB luminance, the same weighting the frame-signature check uses. */
    private fun luminance(pixel: Int): Byte {
        val red = (pixel shr 16) and 0xFF
        val green = (pixel shr 8) and 0xFF
        val blue = pixel and 0xFF
        return ((red * 3 + green * 6 + blue) / 10).toByte()
    }
}

/**
 * Client-side stillness detector: mean absolute difference (MAD, 0..255) between consecutive 64×64
 * grey frames.
 *
 * - `MAD <= stillThreshold` for [holdMs] continuously → one [Event.GAZE_FIXED] and the detector
 *   disarms, so standing still for a minute still produces exactly one narration request.
 * - `MAD > moveThreshold` for [releaseMs] (the wearer starts walking or turns away) → [Event.REARMED],
 *   after which a new stop can trigger again.
 * - A gap longer than [maxGapMs] between frames breaks continuity: frame delivery paused, so the
 *   hold timer restarts instead of counting a pause as stillness.
 *
 * Pure Kotlin (no Android, no coroutines) so the timing can be tested with plain timestamps.
 */
class GazeFixDetector(
    private val stillThreshold: Int = DEFAULT_STILL_THRESHOLD,
    private val moveThreshold: Int = DEFAULT_MOVE_THRESHOLD,
    holdMs: Long = HOLD_MS,
    private val releaseMs: Long = RELEASE_MS,
    private val maxGapMs: Long = MAX_GAP_MS,
) {
    enum class Event { NONE, GAZE_FIXED, REARMED }

    /**
     * How long the view must be held before the event fires: [HOLD_MS] (3 s) for 🌿 말없는 동행자 and
     * 🎨 그림 도슨트, [STUDY_HOLD_MS] (2.5 s) for 📚 문제 풀이, [TUTOR_HOLD_MS] (1.5 s) for 🎓 과외 — the
     * pen stops for a moment after underlining or circling a word. Changing it mid-session restarts
     * the hold.
     */
    var holdMs: Long = holdMs
        set(value) {
            if (field == value) return
            field = value
            stillSinceMs = 0L
            stillDurationMs = 0L
        }

    private var previous: ByteArray? = null
    private var lastFrameMs = 0L
    private var stillSinceMs = 0L
    private var movingSinceMs = 0L

    /** True while a new stop can trigger; false between a trigger and the next movement. */
    var armed: Boolean = true
        private set

    /** The last MAD in 0..255, for the status line and the debug log. */
    var lastMad: Int = 0
        private set

    /** How long the current stillness has lasted. */
    var stillDurationMs: Long = 0L
        private set

    /**
     * Feeds one 64×64 grey frame. A null (or wrongly sized) frame keeps the state untouched, so a
     * decode failure cannot fake a stop.
     */
    fun onFrame(luma: ByteArray?, atMs: Long): Event {
        if (luma == null || luma.size != GazeFixFrame.SIZE) return Event.NONE
        val before = previous
        previous = luma.copyOf()
        if (before == null) {
            lastFrameMs = atMs
            return Event.NONE
        }
        val gap = atMs - lastFrameMs
        lastFrameMs = atMs
        val mad = meanAbsDiff(before, luma)
        lastMad = mad
        if (gap > maxGapMs) {
            // Frame delivery paused (screen off, camera restart): a pause is not a held gaze.
            stillSinceMs = 0L
            movingSinceMs = 0L
            stillDurationMs = 0L
            return Event.NONE
        }
        if (armed) {
            if (mad <= stillThreshold) {
                if (stillSinceMs <= 0L) stillSinceMs = atMs
                stillDurationMs = atMs - stillSinceMs
                if (stillDurationMs >= holdMs) {
                    armed = false
                    stillSinceMs = 0L
                    stillDurationMs = 0L
                    return Event.GAZE_FIXED
                }
            } else {
                stillSinceMs = 0L
                stillDurationMs = 0L
            }
            return Event.NONE
        }
        // Disarmed: wait for the view to move again (walking, turning the head) before re-arming.
        if (mad > moveThreshold) {
            if (movingSinceMs <= 0L) movingSinceMs = atMs
            if (atMs - movingSinceMs >= releaseMs) {
                armed = true
                movingSinceMs = 0L
                return Event.REARMED
            }
        } else {
            movingSinceMs = 0L
        }
        return Event.NONE
    }

    /**
     * Waits for the next stop without requiring movement: used when a trigger fired while Gemini was
     * talking and the request was held back, so the same held gaze can be narrated a moment later.
     */
    fun rearm() {
        armed = true
        stillSinceMs = 0L
        movingSinceMs = 0L
        stillDurationMs = 0L
    }

    /** New session / new mode: no previous frame, armed, timers cleared. */
    fun reset() {
        previous = null
        lastFrameMs = 0L
        stillSinceMs = 0L
        movingSinceMs = 0L
        stillDurationMs = 0L
        lastMad = 0
        armed = true
    }

    companion object {
        /** MAD 0..255 below which two 64×64 frames are "the same view" (real handheld stability). */
        const val DEFAULT_STILL_THRESHOLD = 8

        /** MAD above which the wearer clearly moved; the band between the two avoids flicker. */
        const val DEFAULT_MOVE_THRESHOLD = 12

        /** A held gaze has to last this long before the mode speaks. */
        const val HOLD_MS = 3_000L

        /** 📚 수학·영어 문제 풀이: a problem is held briefly while the page is framed, so 2.5 s. */
        const val STUDY_HOLD_MS = 2_500L

        /** 🎨 그림 도슨트: a work has to be framed calmly, so the narrator's 3 s hold applies. */
        const val DOCENT_HOLD_MS = 3_000L

        /**
         * 🎓 과외 (P15): the pen stops right after underlining, circling or two taps, so a short 1.5 s
         * hold is enough. The vision controller adds a 6 s cooldown on top, so one mark is not read
         * twice.
         */
        const val TUTOR_HOLD_MS = 1_500L

        /** The hold the selected mode needs before its signal goes out. */
        fun holdMsFor(mode: AssistantMode): Long = when (mode) {
            AssistantMode.STUDY_TUTOR -> STUDY_HOLD_MS
            AssistantMode.ART_DOCENT -> DOCENT_HOLD_MS
            AssistantMode.TUTOR_COACH -> TUTOR_HOLD_MS
            else -> HOLD_MS
        }

        /** Movement must last this long before a new stop can trigger again. */
        const val RELEASE_MS = 1_000L

        /** Frames arriving further apart than this do not count as a continuous hold. */
        const val MAX_GAP_MS = 1_500L

        /** Mean absolute difference of two grey frames, 0..255 (0 = identical). */
        fun meanAbsDiff(a: ByteArray, b: ByteArray): Int {
            val size = minOf(a.size, b.size)
            if (size == 0) return 0
            var total = 0L
            for (index in 0 until size) {
                total += abs((a[index].toInt() and 0xFF) - (b[index].toInt() and 0xFF))
            }
            return (total / size).toInt()
        }
    }
}
