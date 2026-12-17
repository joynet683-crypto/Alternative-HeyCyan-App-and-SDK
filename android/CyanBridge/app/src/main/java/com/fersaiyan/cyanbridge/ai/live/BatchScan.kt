package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import com.fersaiyan.cyanbridge.ai.direct.DirectGeminiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 📚 연속 다중 촬영 → 한 번에 통째 요약 (v5, 2026-12-17) — 성종님 요청: "여러 장(2~10장)을 연속으로 셔터 촬영해
 * 임시 버퍼에 모은 뒤 '한 번에 요약'을 누르면 모인 모든 이미지를 한 번에 보내 목차별·핵심 요약을 받아
 * W630_Memos에 저장".
 *
 * The Live screen's newest camera frame is what gets buffered ([BatchScanState.add]), the summary is one
 * multi-image `generateContent` request ([DirectGeminiClient.analyze]) so the pages are read together
 * rather than one at a time, and the answer is kept as `Documents/W630_Memos/BatchNotes/<날짜>.md`.
 */
object BatchScanState {
    /** The most pages one summary may carry; a whole chapter, not a whole book. */
    const val MAX_PAGES = 10

    private val _frames = MutableStateFlow<List<ByteArray>>(emptyList())

    /** The buffered pages, oldest first. */
    val frames: StateFlow<List<ByteArray>> = _frames.asStateFlow()

    /** Adds one JPEG; false when the buffer is full. */
    fun add(jpeg: ByteArray): Boolean {
        if (jpeg.isEmpty()) return false
        val current = _frames.value
        if (current.size >= MAX_PAGES) return false
        _frames.value = current + jpeg
        return true
    }

    fun clear() {
        _frames.value = emptyList()
    }

    fun count(): Int = _frames.value.size
}

/** What one batch summary produced: the note's path and the text the user can also share. */
data class BatchSummary(
    val title: String,
    val markdown: String,
    val markdownPath: String,
    val pages: Int,
)

object BatchScan {
    const val FOLDER = "W630_Memos/BatchNotes"
    private const val TAG = "BatchScan"

    /** The instruction: table of contents first, then the essentials of each page. */
    const val PROMPT: String =
        "첨부한 사진들은 같은 문서·책·칠판을 연속으로 찍은 페이지들입니다. 한국어로 아래 순서대로 정리해 주세요.\n" +
            "1. 한 줄 요약 (무엇에 대한 자료인지)\n" +
            "2. 목차별 정리 — 페이지 순서대로 `### 1p · <소제목>` 아래 핵심 2~4줄\n" +
            "3. 꼭 외울 것 (정의·공식·숫자·날짜·인물)\n" +
            "4. 시험·업무에서 놓치기 쉬운 포인트 3개\n" +
            "사진에서 읽히지 않는 부분은 지어내지 말고 (판독 불가)로 표시하세요."

    /** Sends every buffered page in one request and stores the note. */
    suspend fun summarize(
        context: Context,
        pages: List<ByteArray>,
        title: String = "",
        atMs: Long = System.currentTimeMillis(),
    ): Result<BatchSummary> = withContext(Dispatchers.IO) {
        runCatching {
            require(pages.isNotEmpty()) { "모인 사진이 없습니다" }
            val answer = DirectGeminiClient.analyze(
                context = context.applicationContext,
                prompt = PROMPT,
                images = pages.take(BatchScanState.MAX_PAGES),
                maxOutputTokens = 2_600,
            ).getOrThrow().trim()
            require(answer.isNotBlank()) { "요약 결과가 비어 있습니다" }
            val saved = save(context.applicationContext, title, answer, pages.size, atMs)
            Log.i(TAG, "Batch summary saved ${saved.markdownPath} (${pages.size} pages)")
            saved
        }
    }

    /** Writes the summary into `W630_Memos/BatchNotes/<날짜>.md`, appending to the day's file. */
    suspend fun save(
        context: Context,
        title: String,
        markdown: String,
        pages: Int,
        atMs: Long,
    ): BatchSummary = withContext(Dispatchers.IO) {
        val store = W630DocumentStore(context.applicationContext)
        val date = ExamScanDocument.date(atMs)
        val time = ExamScanDocument.time(atMs)
        val cleanTitle = title.trim().ifBlank { "연속 촬영 요약" }.take(60)
        val fileName = "$date.md"
        val existing = store.readTextIn(FOLDER, fileName)
        val section = buildString {
            appendLine("## [$time] 📚 $cleanTitle · ${pages}장")
            appendLine()
            appendLine(markdown.trim())
            appendLine()
            appendLine("<sub>📚 연속 촬영 ${pages}장 · $date $time · 제미나이 포켓</sub>")
            appendLine()
        }
        val body = if (existing.isNullOrBlank()) {
            buildString {
                appendLine("---")
                appendLine("title: \"$date 연속 촬영 요약\"")
                appendLine("date: \"$date\"")
                appendLine("source: \"제미나이 포켓 (Gemini) · 📚 연속 다중 촬영 요약\"")
                appendLine("---")
                appendLine()
                appendLine("# 📚 $date 연속 촬영 요약")
                appendLine()
                appendLine(section)
            }
        } else {
            existing.trimEnd() + "\n\n" + section
        }
        val path = store.replaceIn(
            folder = FOLDER,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = body.toByteArray(Charsets.UTF_8),
        )
        BatchSummary(title = cleanTitle, markdown = markdown.trim(), markdownPath = path, pages = pages)
    }
}
