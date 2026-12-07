package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase 3 handoff for `trigger_shorts_pipeline`: the recent frames of the gated ring buffer plus a
 * script/summary bundle land in `Documents/W630_ShortsQueue/<timestamp>_<title>/`, ready for the
 * second-stage editor.
 *
 * Honest limit: this buffers the JPEG frames Gemini received, not glasses video. The W630's own video
 * ring buffer needs the physical glasses and their stream format (W630_GEMINI_PLAN.md, P6).
 */
object ShortsHandoffDocument {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun slug(title: String): String {
        val folded = title.trim().lowercase().map { ch ->
            if (ch.isLetterOrDigit()) ch else '-'
        }.joinToString("")
        val collapsed = folded.split('-').filter { it.isNotBlank() }.joinToString("-")
        return collapsed.take(MAX_SLUG_CHARS).trim('-').ifBlank { "clip" }
    }

    fun folderName(atMs: Long, title: String, zone: ZoneId = ZoneId.systemDefault()): String =
        "${STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))}_${slug(title)}"

    fun createdAt(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        ISO.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun buildScript(
        title: String,
        highlightSummary: String,
        durationSec: Int,
        createdAt: String,
        frameOffsetsMs: List<Long>,
    ): String = buildString {
        appendLine("# ${title.trim().ifBlank { "W630 하이라이트" }}")
        appendLine()
        appendLine("- 촬영 시각: $createdAt")
        appendLine("- 목표 길이: ${durationSec.coerceAtLeast(5)}초")
        appendLine("- 소스: W630 AI 비서관 시야 프레임 ${frameOffsetsMs.size}장 (4초 간격, 발화 중 1초 간격)")
        appendLine("- 상태: 2단계 편집 파이프라인 대기 (handoff.json 참고)")
        appendLine()
        appendLine("## 하이라이트 요약")
        appendLine(highlightSummary.trim().ifBlank { "요약이 비어 있습니다. 프레임을 보고 장면을 정하세요." })
        appendLine()
        appendLine("## 편집 메모")
        appendLine("1. 프레임을 시간 순서대로 이어 3~5초 단위 컷으로 나눕니다.")
        appendLine("2. 발화가 있던 구간(1초 간격 프레임)을 하이라이트로 씁니다.")
        appendLine("3. 자막은 짧은 명령형 한 줄로, 첫 2초에 핵심 장면을 배치합니다.")
        appendLine()
        if (frameOffsetsMs.isNotEmpty()) {
            appendLine("## 프레임 목록")
            frameOffsetsMs.forEachIndexed { index, offset ->
                appendLine("- frames/frame_${"%02d".format(index)}.jpg — ${offset / 1000.0}초 지점")
            }
        }
    }

    private const val MAX_SLUG_CHARS = 24
}

/** Writes one `trigger_shorts_pipeline` call to `Documents/W630_ShortsQueue`. */
class ShortsHandoffWriter(private val context: Context) {
    data class Queued(
        val folderPath: String,
        val handoffPath: String,
        val scriptPath: String,
        val frameCount: Int,
    )

    suspend fun write(
        title: String,
        highlightSummary: String,
        durationSec: Int,
        atMs: Long = System.currentTimeMillis(),
    ): Queued = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = W630DocumentStore(appContext)
        val zone = ZoneId.systemDefault()
        val folder = W630DocumentStore.SHORTS_FOLDER + "/" + ShortsHandoffDocument.folderName(atMs, title, zone)
        val createdAt = ShortsHandoffDocument.createdAt(atMs, zone)
        val frames = GeminiLiveFrameArchive.shared.recent(withinMs = RING_BUFFER_MS, nowMs = atMs)
        val frameOffsets = frames.map { it.capturedAtMs - frames.first().capturedAtMs }

        var storedFrames = 0
        frames.forEachIndexed { index, frame ->
            val name = "frame_${"%02d".format(index)}.jpg"
            runCatching {
                store.write("$folder/frames", name, "image/jpeg", frame.jpeg)
                storedFrames++
            }.onFailure { Log.w(TAG, "Frame $index not stored: ${it.javaClass.simpleName}") }
        }

        val script = ShortsHandoffDocument.buildScript(
            title = title,
            highlightSummary = highlightSummary,
            durationSec = durationSec,
            createdAt = createdAt,
            frameOffsetsMs = frameOffsets.take(storedFrames),
        )
        val scriptPath = store.write("$folder", "script.md", "text/markdown", script.toByteArray(Charsets.UTF_8))

        val handoff = handoffJson(
            title = title,
            highlightSummary = highlightSummary,
            durationSec = durationSec,
            createdAt = createdAt,
            frames = frames.take(storedFrames),
            baseMs = frames.firstOrNull()?.capturedAtMs ?: atMs,
        )
        val handoffPath = store.write("$folder", "handoff.json", "application/json", handoff.toByteArray(Charsets.UTF_8))
        Log.i(TAG, "Shorts package queued frames=$storedFrames folder=$folder")

        Queued(
            folderPath = folder,
            handoffPath = handoffPath,
            scriptPath = scriptPath,
            frameCount = storedFrames,
        )
    }

    private fun handoffJson(
        title: String,
        highlightSummary: String,
        durationSec: Int,
        createdAt: String,
        frames: List<GeminiLiveFrameArchive.Entry>,
        baseMs: Long,
    ): String {
        val frameArray = JSONArray()
        frames.forEachIndexed { index, frame ->
            frameArray.put(
                JSONObject()
                    .put("file", "frames/frame_${"%02d".format(index)}.jpg")
                    .put("offset_ms", frame.capturedAtMs - baseMs)
                    .put("at", ShortsHandoffDocument.createdAt(frame.capturedAtMs)),
            )
        }
        return JSONObject()
            .put("schema", "w630.shorts.handoff.v1")
            .put("title", title)
            .put("highlight_summary", highlightSummary)
            .put("duration_sec", durationSec.coerceAtLeast(5))
            .put("created_at", createdAt)
            .put("source", "W630 AI 비서관 (Gemini Live)")
            .put("frame_count", frames.size)
            .put("frames", frameArray)
            .put(
                "notes",
                JSONArray()
                    .put("프레임은 Gemini Live가 받은 시야 JPEG입니다(4초 간격, 발화 중 1초 간격).")
                    .put("안경 실기 영상 순환 버퍼는 W630 수령 후 연결합니다.")
                    .put("2단계 편집 파이프라인이 이 폴더를 읽어 쇼츠를 만듭니다."),
            )
            .toString(2)
    }

    private companion object {
        const val TAG = "ShortsHandoffWriter"
        /** The ring buffer the brief asks for: the last 30~60 s of gated frames. */
        const val RING_BUFFER_MS = 60_000L
    }
}
