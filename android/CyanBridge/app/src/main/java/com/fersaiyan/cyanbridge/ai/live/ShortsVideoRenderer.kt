package com.fersaiyan.cyanbridge.ai.live

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Turns the buffered JPEG frames into a real, playable 9:16 MP4 with the Korean subtitles burned
 * into the picture, using the phone's own H.264 encoder ([MediaCodec]) and [MediaMuxer].
 *
 * Why not the encoder's input `Surface` + `Canvas`: a canvas-locked codec surface takes its frame
 * timestamps from the wall clock, so a clip rendered faster than real time would play in a fraction
 * of its length. Feeding YUV420 planes lets us set the presentation time of every frame, so a
 * 3-second scene is really 3 seconds in Samsung Gallery.
 *
 * The colour format comes from what this phone's AVC encoder actually advertises: semi-planar (NV12)
 * first, planar (I420) next, and `COLOR_FormatYUV420Flexible` through [Image] last. Strides, cropping
 * and the subtitle drawing are all handled here.
 */
object ShortsVideoRenderer {

    /** 9:16 portrait, the shape every Shorts/Reels/TikTok player expects. */
    const val WIDTH = 720
    const val HEIGHT = 1280

    /** 15 fps keeps a held scene smooth without making a 20-second clip take minutes to encode. */
    const val FPS = 15

    const val MIN_SEC = 5
    const val MAX_SEC = 30

    private const val TAG = "ShortsVideoRenderer"
    private const val BIT_RATE = 5_000_000
    private const val I_FRAME_INTERVAL_SEC = 1
    private const val INPUT_TIMEOUT_US = 10_000L
    private const val MAX_SOURCE_FRAMES = 12
    private const val MAX_SUBTITLE_LINES = 2
    private const val MAX_REJECTED_FRAMES = 3

    data class Rendered(
        val file: File,
        val totalFrames: Int,
        val durationMs: Long,
        val thumbnailJpeg: ByteArray,
        val width: Int = WIDTH,
        val height: Int = HEIGHT,
        val fps: Int = FPS,
    )

    /**
     * Renders [frames] (JPEG, oldest first) onto the timeline of [durationSec] with [subtitles]
     * burned in, writing [output]. Consecutive identical compositions (same scene, same subtitle)
     * are drawn once and fed to the encoder repeatedly, which is what makes a held scene steady.
     */
    fun render(
        frames: List<ByteArray>,
        subtitles: List<ShortsSubtitle>,
        durationSec: Int,
        output: File,
        onProgress: ((rendered: Int, total: Int) -> Unit)? = null,
    ): Rendered {
        val sources = sampleEvenly(frames.filter { it.isNotEmpty() }, MAX_SOURCE_FRAMES)
            .mapNotNull(::decodeFrame)
        require(sources.isNotEmpty()) { "No frame could be decoded" }
        val seconds = durationSec.coerceIn(MIN_SEC, MAX_SEC)
        val totalFrames = seconds * FPS
        val holdMs = seconds * 1000.0 / sources.size
        val totalMs = seconds * 1000L

        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val composed = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(WIDTH * HEIGHT)
        val encoder = createEncoder() ?: error("This phone has no H.264 encoder")
        val codec = encoder.first
        val colorFormat = encoder.second
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val bufferInfo = MediaCodec.BufferInfo()
        var trackIndex = -1
        var muxerStarted = false
        var lastKey = -1
        var thumbnailBytes = ByteArray(0)

        fun publishFormat(format: MediaFormat) {
            if (muxerStarted || trackIndex >= 0) return
            trackIndex = muxer.addTrack(format)
            muxer.start()
            muxerStarted = true
        }

        fun writeOutput(outIndex: Int) {
            val buffer = codec.getOutputBuffer(outIndex) ?: return
            if (bufferInfo.size <= 0) return
            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
            if (!muxerStarted || trackIndex < 0) return
            buffer.position(bufferInfo.offset)
            buffer.limit(bufferInfo.offset + bufferInfo.size)
            runCatching { muxer.writeSampleData(trackIndex, buffer, bufferInfo) }
                .onFailure { Log.w(TAG, "writeSampleData failed: ${it.javaClass.simpleName}") }
        }

        fun drainOutput(timeoutUs: Long = 0L): Boolean {
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> publishFormat(codec.outputFormat)
                    outIndex >= 0 -> {
                        writeOutput(outIndex)
                        val end = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(outIndex, false)
                        if (end) return true
                    }
                    else -> return false
                }
            }
        }

        codec.start()
        try {
            var frameIndex = 0
            var rejected = 0
            while (frameIndex < totalFrames) {
                val atMs = frameIndex * 1000L / FPS
                val sourceIndex = (atMs / holdMs).toInt().coerceIn(0, sources.size - 1)
                val lineIndex = subtitleIndexAt(subtitles, atMs)
                val key = sourceIndex * 100 + (lineIndex + 1)
                if (key != lastKey) {
                    compose(composed, sources[sourceIndex], subtitles.getOrNull(lineIndex)?.text)
                    lastKey = key
                }
                composed.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
                if (feedFrame(codec, colorFormat, pixels, frameIndex * 1_000_000L / FPS)) {
                    rejected = 0
                } else {
                    // An encoder that stops taking input would otherwise stall the whole clip.
                    rejected++
                    if (rejected >= MAX_REJECTED_FRAMES) error("The video encoder stopped accepting frames")
                }
                drainOutput()
                frameIndex++
                if (frameIndex % FPS == 0) onProgress?.invoke(frameIndex, totalFrames)
            }
            thumbnailBytes = thumbnail(sources.first(), subtitles.firstOrNull()?.text)
            queueEndOfStream(codec, totalFrames * 1_000_000L / FPS)
            var attempts = 0
            while (attempts < 400) {
                attempts++
                if (drainOutput(50_000L)) break
            }
            if (muxerStarted) runCatching { muxer.stop() }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { muxer.release() }
            runCatching { composed.recycle() }
            sources.forEach { runCatching { it.recycle() } }
        }

        val length = output.length()
        require(length > 0L) { "The encoder produced an empty file" }
        Log.i(TAG, "MP4 written $length bytes, $totalFrames frames, colourFormat=$colorFormat")
        return Rendered(
            file = output,
            totalFrames = totalFrames,
            durationMs = totalMs,
            thumbnailJpeg = thumbnailBytes,
        )
    }

    /** At most [max] frames, evenly spaced so a 60-frame buffer still covers the whole minute. */
    private fun sampleEvenly(frames: List<ByteArray>, max: Int): List<ByteArray> {
        if (frames.size <= max) return frames
        val step = frames.size.toDouble() / max
        return (0 until max).map { index -> frames[(index * step).toInt().coerceIn(0, frames.lastIndex)] }
    }

    /** A still of the clip (first scene with its first subtitle) for the folder list. */
    private fun thumbnail(scene: Bitmap, subtitle: String?): ByteArray {
        val copy = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        return runCatching {
            compose(copy, scene, subtitle)
            val out = ByteArrayOutputStream()
            copy.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray()
        }.getOrDefault(ByteArray(0)).also { runCatching { copy.recycle() } }
    }

    /** Draws one scene, center-cropped to 9:16, with a legible bottom subtitle pill. */
    private fun compose(target: Bitmap, source: Bitmap, subtitle: String?) {
        val canvas = Canvas(target)
        canvas.drawColor(Color.BLACK)
        val sourceRatio = source.width.toFloat() / source.height.toFloat()
        val targetRatio = WIDTH.toFloat() / HEIGHT.toFloat()
        val srcRect: Rect
        if (sourceRatio > targetRatio) {
            // Wider than 9:16: keep the full height, crop the sides.
            val cropWidth = (source.height * targetRatio).toInt().coerceIn(1, source.width)
            val left = (source.width - cropWidth) / 2
            srcRect = Rect(left, 0, left + cropWidth, source.height)
        } else {
            val cropHeight = (source.width / targetRatio).toInt().coerceIn(1, source.height)
            val top = (source.height - cropHeight) / 2
            srcRect = Rect(0, top, source.width, top + cropHeight)
        }
        canvas.drawBitmap(source, srcRect, Rect(0, 0, WIDTH, HEIGHT), drawPaint)

        // A soft dark band at the bottom keeps white text readable over any scene.
        canvas.drawRect(0f, HEIGHT * 0.62f, WIDTH.toFloat(), HEIGHT.toFloat(), gradientPaint)
        subtitle?.takeIf { it.isNotBlank() }?.let { drawSubtitle(canvas, it) }
    }

    private fun drawSubtitle(canvas: Canvas, text: String) {
        val lines = wrap(text, WIDTH - 96f, MAX_SUBTITLE_LINES)
        if (lines.isEmpty()) return
        val lineHeight = textPaint.textSize * 1.32f
        val blockHeight = lineHeight * lines.size
        val paddingH = 30f
        val paddingV = 18f
        val widest = lines.maxOf { textPaint.measureText(it) }
        val pillWidth = (widest + paddingH * 2).coerceAtMost(WIDTH - 40f)
        val pillHeight = blockHeight + paddingV * 2
        val bottom = HEIGHT - 96f
        val pill = RectF((WIDTH - pillWidth) / 2f, bottom - pillHeight, (WIDTH + pillWidth) / 2f, bottom)
        canvas.drawRoundRect(pill, 26f, 26f, pillPaint)
        val firstBaseline = pill.top + paddingV - textPaint.fontMetrics.ascent
        lines.forEachIndexed { index, line ->
            canvas.drawText(line, WIDTH / 2f, firstBaseline + index * lineHeight, textPaint)
        }
    }

    /** Greedy wrap to at most [maxLines]; the last line is ellipsized when the text is longer. */
    private fun wrap(text: String, maxWidth: Float, maxLines: Int): List<String> {
        val clean = text.replace('\n', ' ').trim()
        if (clean.isEmpty()) return emptyList()
        val lines = mutableListOf<String>()
        val current = StringBuilder()
        var lastBreak = -1
        for (char in clean) {
            current.append(char)
            if (char == ' ') lastBreak = current.length - 1
            if (current.length > 1 && textPaint.measureText(current.toString()) > maxWidth) {
                if (lastBreak > 0) {
                    lines += current.substring(0, lastBreak).trim()
                    val rest = current.substring(lastBreak + 1)
                    current.setLength(0)
                    current.append(rest)
                } else {
                    lines += current.substring(0, current.length - 1)
                    val last = current.last()
                    current.setLength(0)
                    current.append(last)
                }
                lastBreak = -1
            }
        }
        if (current.isNotBlank()) lines += current.toString().trim()
        if (lines.size <= maxLines) return lines
        val kept = lines.take(maxLines).toMutableList()
        val last = kept[maxLines - 1]
        kept[maxLines - 1] = if (last.length > 2) last.dropLast(2).trimEnd() + "…" else last
        return kept
    }

    /** The subtitle on screen at [atMs], or the previous one; -1 before the first line starts. */
    private fun subtitleIndexAt(lines: List<ShortsSubtitle>, atMs: Long): Int {
        if (lines.isEmpty()) return -1
        lines.forEachIndexed { index, line ->
            if (atMs >= line.startMs && atMs < line.endMs) return index
        }
        if (atMs < lines.first().startMs) return -1
        var previous = -1
        lines.forEachIndexed { index, line ->
            if (line.startMs <= atMs) previous = index
        }
        return previous
    }

    // ── encoder plumbing ────────────────────────────────────────────────────────────────────────

    private fun createEncoder(): Pair<MediaCodec, Int>? {
        val chosen = runCatching {
            val formats = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { info ->
                    info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
                }
                .mapNotNull { info ->
                    runCatching {
                        info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).colorFormats
                    }.getOrNull()
                }
                .firstOrNull()
                ?: intArrayOf()
            when {
                formats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) ->
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
                formats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) ->
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
                formats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) ->
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                else -> MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
            }
        }.getOrElse { error ->
            Log.w(TAG, "Colour format probe failed: ${error.javaClass.simpleName}")
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        }
        return runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, chosen)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec to chosen
        }.getOrElse { error ->
            Log.w(TAG, "Encoder configure failed: ${error.javaClass.simpleName}")
            null
        }
    }

    private fun feedFrame(codec: MediaCodec, colorFormat: Int, pixels: IntArray, presentationUs: Long): Boolean {
        var attempts = 0
        while (attempts < 60) {
            attempts++
            val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (index < 0) continue
            val flexible = colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            val image = if (flexible) runCatching { codec.getInputImage(index) }.getOrNull() else null
            if (image != null) {
                runCatching { fillImage(image, pixels) }
                codec.queueInputBuffer(index, 0, yuvSize(), presentationUs, 0)
                return true
            }
            val buffer = codec.getInputBuffer(index)
            if (buffer == null) {
                codec.queueInputBuffer(index, 0, 0, presentationUs, 0)
                return true
            }
            val bytes = if (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
                yuv420Planar(pixels)
            } else {
                yuv420SemiPlanar(pixels)
            }
            buffer.clear()
            val accepted = if (buffer.capacity() >= bytes.size) {
                buffer.put(bytes)
                bytes.size
            } else {
                Log.w(TAG, "Input buffer ${buffer.capacity()} < frame ${bytes.size}")
                buffer.capacity()
            }
            codec.queueInputBuffer(index, 0, accepted, presentationUs, 0)
            return true
        }
        Log.w(TAG, "Encoder did not accept a frame at ${presentationUs}us")
        return false
    }

    private fun queueEndOfStream(codec: MediaCodec, presentationUs: Long) {
        var attempts = 0
        while (attempts < 240) {
            attempts++
            val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (index < 0) continue
            codec.queueInputBuffer(index, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return
        }
    }

    // ── pixels → YUV420 ─────────────────────────────────────────────────────────────────────────

    private fun yuvSize(): Int = WIDTH * HEIGHT * 3 / 2

    /** YUV420 semi-planar (NV12): a full Y plane, then interleaved UV at half resolution. */
    private fun yuv420SemiPlanar(pixels: IntArray): ByteArray {
        val out = ByteArray(yuvSize())
        val frameSize = WIDTH * HEIGHT
        var uvIndex = frameSize
        for (y in 0 until HEIGHT) {
            val row = y * WIDTH
            for (x in 0 until WIDTH) {
                val color = pixels[row + x]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                out[row + x] = clampToByte(((66 * r + 129 * g + 25 * b + 128) shr 8) + 16)
                if ((y and 1) == 0 && (x and 1) == 0) {
                    out[uvIndex] = clampToByte(((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128)
                    out[uvIndex + 1] = clampToByte(((112 * r - 94 * g - 18 * b + 128) shr 8) + 128)
                    uvIndex += 2
                }
            }
        }
        return out
    }

    /** YUV420 planar (I420): Y, then U, then V, each at half resolution. */
    private fun yuv420Planar(pixels: IntArray): ByteArray {
        val out = ByteArray(yuvSize())
        val frameSize = WIDTH * HEIGHT
        val quarter = frameSize / 4
        var uIndex = frameSize
        var vIndex = frameSize + quarter
        for (y in 0 until HEIGHT) {
            val row = y * WIDTH
            for (x in 0 until WIDTH) {
                val color = pixels[row + x]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                out[row + x] = clampToByte(((66 * r + 129 * g + 25 * b + 128) shr 8) + 16)
                if ((y and 1) == 0 && (x and 1) == 0) {
                    out[uIndex++] = clampToByte(((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128)
                    out[vIndex++] = clampToByte(((112 * r - 94 * g - 18 * b + 128) shr 8) + 128)
                }
            }
        }
        return out
    }

    /** Fills the codec's flexible YUV image, honouring its own row and pixel strides. */
    private fun fillImage(image: Image, pixels: IntArray) {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yBase = yBuffer.position()
        val uBase = uBuffer.position()
        val vBase = vBuffer.position()
        val yRowStride = yPlane.rowStride
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val yPixelStride = yPlane.pixelStride.coerceAtLeast(1)
        val uPixelStride = uPlane.pixelStride.coerceAtLeast(1)
        val vPixelStride = vPlane.pixelStride.coerceAtLeast(1)
        for (y in 0 until HEIGHT) {
            val row = y * WIDTH
            for (x in 0 until WIDTH) {
                val color = pixels[row + x]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                yBuffer.put(
                    yBase + y * yRowStride + x * yPixelStride,
                    clampToByte(((66 * r + 129 * g + 25 * b + 128) shr 8) + 16),
                )
                if ((y and 1) == 0 && (x and 1) == 0) {
                    val chromaRow = y / 2
                    val chromaColumn = x / 2
                    uBuffer.put(
                        uBase + chromaRow * uRowStride + chromaColumn * uPixelStride,
                        clampToByte(((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128),
                    )
                    vBuffer.put(
                        vBase + chromaRow * vRowStride + chromaColumn * vPixelStride,
                        clampToByte(((112 * r - 94 * g - 18 * b + 128) shr 8) + 128),
                    )
                }
            }
        }
    }

    private fun clampToByte(value: Int): Byte = value.coerceIn(0, 255).toByte()

    private fun decodeFrame(jpeg: ByteArray): Bitmap? {
        if (jpeg.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds) }
        var sample = 1
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            while (bounds.outWidth / (sample * 2) >= WIDTH || bounds.outHeight / (sample * 2) >= HEIGHT) {
                sample *= 2
            }
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) }.getOrNull()
    }

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 42f
        typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        setShadowLayer(6f, 0f, 2f, Color.argb(200, 0, 0, 0))
    }

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(178, 0, 0, 0)
    }

    private val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f,
            HEIGHT * 0.62f,
            0f,
            HEIGHT.toFloat(),
            Color.argb(0, 0, 0, 0),
            Color.argb(150, 0, 0, 0),
            Shader.TileMode.CLAMP,
        )
    }
}
