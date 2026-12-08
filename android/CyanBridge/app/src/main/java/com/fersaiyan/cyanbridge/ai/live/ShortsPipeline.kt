package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Environment
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The whole "🎬 숏츠" job in one place: gather the scenes, write the Korean script with Gemini, render
 * the 9:16 MP4 with the subtitles burned in, and save the clip where the user can find it.
 *
 * What lands on the phone (per clip):
 * - `Movies/W630_Shorts/<시각>_<제목>/<시각>_<제목>.mp4` — playable in Samsung Gallery, subtitles in the picture
 * - `Documents/W630_Shorts/<시각>_<제목>/subtitles.srt` — the same lines as a real subtitle file
 * - `Documents/W630_Shorts/<시각>_<제목>/script.md` — title, hashtags, timed lines, frames (Obsidian opens it)
 * - `Documents/W630_Shorts/<시각>_<제목>/shorts.json` — the machine record
 * - `Documents/W630_Shorts/<시각>_<제목>/thumbnail.jpg` — the still shown in the folder list
 *
 * When the phone has no H.264 encoder the frames are still written to `frames/` so nothing is lost,
 * exactly the queue the handoff used to leave behind.
 */
object ShortsPipeline {

    private const val TAG = "ShortsPipeline"
    private const val MAX_FRAMES = 12
    private const val MAX_PHOTO_FRAMES = 8

    data class Outcome(
        val ok: Boolean,
        val message: String,
        val folderName: String = "",
        val mp4Path: String = "",
        val srtPath: String = "",
        val scriptPath: String = "",
        val title: String = "",
        val subtitleCount: Int = 0,
        val frameCount: Int = 0,
        val scriptSource: String = "",
        val durationSec: Int = 0,
        val error: String = "",
    )

    private class Gathered(
        val frames: List<ByteArray>,
        val offsetsMs: List<Long>,
        val source: String,
    )

    /**
     * Builds one clip. Runs on [Dispatchers.IO]; [onStage] is called from that thread, so a UI caller
     * has to hop back to the main thread itself.
     */
    suspend fun build(
        context: Context,
        title: String = "",
        summary: String = "",
        durationSec: Int = 15,
        mood: ShortsMood? = null,
        onStage: ((String) -> Unit)? = null,
    ): Outcome = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val seconds = durationSec.coerceIn(ShortsVideoRenderer.MIN_SEC, ShortsVideoRenderer.MAX_SEC)
        val store = W630DocumentStore(appContext)
        val atMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        var gathered = Gathered(emptyList(), emptyList(), "")
        try {
            onStage?.invoke("장면을 모으는 중…")
            gathered = gatherFrames(store)
            onStage?.invoke("AI가 제목과 자막을 쓰는 중…")
            val script = ShortsScriptPlanner.plan(
                context = appContext,
                frames = gathered.frames,
                title = title,
                summary = summary,
                durationSec = seconds,
                mood = mood,
            )
            val folderName = ShortsHandoffDocument.folderName(atMs, script.title, zone)
            val createdAt = ShortsHandoffDocument.createdAt(atMs, zone)
            val mp4Name = "$folderName.mp4"
            val temp = File(appContext.cacheDir, "$folderName.tmp.mp4")
            try {
                onStage?.invoke("영상으로 묶는 중…")
                val rendered = ShortsVideoRenderer.render(
                    frames = gathered.frames,
                    subtitles = script.subtitles,
                    durationSec = seconds,
                    output = temp,
                ) { done, total ->
                    onStage?.invoke("영상 만드는 중 ${(done * 100 / total.coerceAtLeast(1))}%")
                }
                onStage?.invoke("저장하는 중…")
                val mp4Bytes = temp.readBytes()
                val mp4Path = store.write(
                    folder = "${W630DocumentStore.SHORTS_FOLDER}/$folderName",
                    displayName = mp4Name,
                    mimeType = "video/mp4",
                    bytes = mp4Bytes,
                    baseDir = Environment.DIRECTORY_MOVIES,
                )
                val base = "${W630DocumentStore.SHORTS_FOLDER}/$folderName"
                val srtPath = store.write(
                    folder = base,
                    displayName = "subtitles.srt",
                    mimeType = "application/x-subrip",
                    bytes = script.srt().toByteArray(Charsets.UTF_8),
                    baseDir = Environment.DIRECTORY_DOCUMENTS,
                )
                val scriptPath = store.write(
                    folder = base,
                    displayName = "script.md",
                    mimeType = "text/markdown",
                    bytes = script.markdown(
                        createdAt = createdAt,
                        durationSec = seconds,
                        frameOffsetsMs = gathered.offsetsMs,
                        frameSource = gathered.source,
                        mp4Name = mp4Name,
                        moodLabel = mood?.label.orEmpty(),
                    ).toByteArray(Charsets.UTF_8),
                    baseDir = Environment.DIRECTORY_DOCUMENTS,
                )
                runCatching {
                    store.write(
                        folder = base,
                        displayName = "shorts.json",
                        mimeType = "application/json",
                        bytes = script.json(
                            createdAt = createdAt,
                            durationSec = seconds,
                            folderName = folderName,
                            mp4Name = mp4Name,
                            frameOffsetsMs = gathered.offsetsMs,
                            frameSource = gathered.source,
                            mood = mood?.id.orEmpty(),
                        ).toByteArray(Charsets.UTF_8),
                        baseDir = Environment.DIRECTORY_DOCUMENTS,
                    )
                }
                if (rendered.thumbnailJpeg.isNotEmpty()) {
                    runCatching {
                        store.write(
                            folder = base,
                            displayName = "thumbnail.jpg",
                            mimeType = "image/jpeg",
                            bytes = rendered.thumbnailJpeg,
                            baseDir = Environment.DIRECTORY_DOCUMENTS,
                        )
                    }
                }
                Log.i(TAG, "Shorts done: $folderName frames=${gathered.frames.size} lines=${script.subtitles.size}")
                Outcome(
                    ok = true,
                    message = buildString {
                        append("🎬 쇼츠 완성 · ${seconds}초 · 자막 ${script.subtitles.size}줄")
                        append(if (script.source == "gemini") " (Gemini 자동 자막)" else " (기본 대본)")
                        append("\n영상: Movies/${W630DocumentStore.SHORTS_FOLDER}/$folderName/$mp4Name")
                    },
                    folderName = folderName,
                    mp4Path = mp4Path,
                    srtPath = srtPath,
                    scriptPath = scriptPath,
                    title = script.title,
                    subtitleCount = script.subtitles.size,
                    frameCount = gathered.frames.size,
                    scriptSource = script.source,
                    durationSec = seconds,
                )
            } finally {
                runCatching { temp.delete() }
            }
        } catch (error: Throwable) {
            Log.w(TAG, "Shorts build failed: ${error.javaClass.simpleName}: ${error.message}")
            val keptFrames = keepFrames(store, atMs, title, gathered, zone)
            Outcome(
                ok = false,
                message = buildString {
                    append("쇼츠를 만들지 못했습니다: ")
                    append(error.message?.take(120) ?: error.javaClass.simpleName)
                    if (keptFrames > 0) append("\n장면 ${keptFrames}장은 Documents/${W630DocumentStore.SHORTS_FOLDER}에 보관했습니다.")
                },
                error = error.message.orEmpty(),
                frameCount = gathered.frames.size,
                durationSec = seconds,
            )
        }
    }

    /** The gated Live frames first, then saved phone-camera photos, then a sample so the button works. */
    private fun gatherFrames(store: W630DocumentStore): Gathered {
        val archived = GeminiLiveFrameArchive.shared.recent(withinMs = 60_000L)
        if (archived.isNotEmpty()) {
            val frames = sampleEvenly(archived.map { it.jpeg }, MAX_FRAMES)
            val base = archived.first().capturedAtMs
            val offsets = frames.mapIndexed { index, _ ->
                val ratio = if (archived.size <= MAX_FRAMES) index else (index * archived.size / MAX_FRAMES)
                ((archived.getOrNull(ratio)?.capturedAtMs ?: base) - base)
            }
            return Gathered(frames, offsets, "W630 AI 비서관 시야 프레임 ${frames.size}장 (Live 60초 버퍼)")
        }
        val photos = runCatching {
            store.files(W630Folder.PHOTOS)
                .filter { it.name.endsWith(".jpg", true) || it.name.endsWith(".jpeg", true) }
                .take(MAX_PHOTO_FRAMES)
                .mapNotNull { file -> store.readBytes(file)?.takeIf { it.isNotEmpty() } }
        }.getOrDefault(emptyList())
        if (photos.isNotEmpty()) {
            return Gathered(
                photos,
                photos.indices.map { it * 1_500L },
                "휴대전화 카메라로 저장한 사진 ${photos.size}장",
            )
        }
        val samples = placeholderFrames()
        return Gathered(samples, samples.indices.map { it * 1_500L }, "샘플 장면 ${samples.size}장 (실제 촬영 아님)")
    }

    private fun keepFrames(
        store: W630DocumentStore,
        atMs: Long,
        title: String,
        gathered: Gathered,
        zone: ZoneId,
    ): Int {
        if (gathered.frames.isEmpty()) return 0
        var stored = 0
        runCatching {
            val folder = "${W630DocumentStore.SHORTS_FOLDER}/" +
                ShortsHandoffDocument.folderName(atMs, title.ifBlank { "W630 하이라이트" }, zone)
            gathered.frames.forEachIndexed { index, jpeg ->
                runCatching {
                    store.write(
                        folder = "$folder/frames",
                        displayName = "frame_${"%02d".format(index)}.jpg",
                        mimeType = "image/jpeg",
                        bytes = jpeg,
                        baseDir = Environment.DIRECTORY_DOCUMENTS,
                    )
                    stored++
                }
            }
        }
        return stored
    }

    private fun sampleEvenly(frames: List<ByteArray>, max: Int): List<ByteArray> {
        if (frames.size <= max) return frames
        val step = frames.size.toDouble() / max
        return (0 until max).map { index -> frames[(index * step).toInt().coerceIn(0, frames.lastIndex)] }
    }

    /** Three legible sample scenes, so "🎬 숏츠 만들기" proves the whole pipeline before any glasses. */
    private fun placeholderFrames(): List<ByteArray> {
        val captions = listOf("W630", "AI 안경", "숏츠")
        val colors = listOf(Color.rgb(12, 28, 44), Color.rgb(24, 12, 46), Color.rgb(8, 36, 32))
        return captions.mapIndexedNotNull { index, caption ->
            runCatching {
                val bitmap = Bitmap.createBitmap(ShortsVideoRenderer.WIDTH, ShortsVideoRenderer.HEIGHT, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f,
                        0f,
                        ShortsVideoRenderer.WIDTH.toFloat(),
                        ShortsVideoRenderer.HEIGHT.toFloat(),
                        colors[index],
                        Color.rgb(4, 6, 10),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(0f, 0f, ShortsVideoRenderer.WIDTH.toFloat(), ShortsVideoRenderer.HEIGHT.toFloat(), paint)
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 96f
                    typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText(caption, ShortsVideoRenderer.WIDTH / 2f, ShortsVideoRenderer.HEIGHT / 2f, textPaint)
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
                bitmap.recycle()
                out.toByteArray()
            }.getOrNull()
        }
    }
}
