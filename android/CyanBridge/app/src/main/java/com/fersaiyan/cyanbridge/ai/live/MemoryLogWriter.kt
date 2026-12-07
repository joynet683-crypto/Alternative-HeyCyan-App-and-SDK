package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Phase 2 building blocks for `save_memory_log`: a Markdown body (pure, testable) and the writer that
 * pairs it with the newest glasses frame and stores both in `Documents/W630_Memos`.
 */
object MemoryLogDocument {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val HUMAN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z")

    fun stamp(atMs: Long, zone: ZoneId): String =
        STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun fileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String = "memo_${stamp(atMs, zone)}.md"

    fun imageFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String = "memo_${stamp(atMs, zone)}.jpg"

    /** The memo's title: the summary's first sentence, or [FALLBACK_TITLE]. */
    fun title(summary: String): String {
        val line = summary.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return FALLBACK_TITLE
        val cut = line.split('.', '。', '!', '?', '\n').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return (cut.ifBlank { line }).take(MAX_TITLE_CHARS)
    }

    /**
     * A memo Obsidian reads straight away: YAML front matter (title, time, category, place, frame),
     * the summary, the AI's key points, what the user wanted, the recent speech, and the image as an
     * Obsidian embed beside the file.
     */
    fun build(
        summary: String,
        keyPoints: List<String>,
        category: String,
        userIntent: String,
        transcript: String,
        location: String?,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        imageFileName: String? = null,
        modelReply: String = "",
    ): String {
        val title = title(summary)
        val cleanCategory = category.trim().ifBlank { DEFAULT_CATEGORY }
        return buildString {
            appendLine("---")
            appendLine("title: \"${title.yaml()}\"")
            appendLine("created: ${HUMAN.format(Instant.ofEpochMilli(atMs).atZone(zone))}")
            appendLine("category: \"${cleanCategory.yaml()}\"")
            location?.takeIf { it.isNotBlank() }?.let { appendLine("location: \"${it.yaml()}\"") }
            imageFileName?.takeIf { it.isNotBlank() }?.let { appendLine("image: \"${it.yaml()}\"") }
            appendLine("source: \"W630 AI 비서관 (Gemini Live)\"")
            appendLine("---")
            appendLine()
            appendLine("# $title")
            appendLine()
            if (summary.isNotBlank()) {
                appendLine("## 요약")
                appendLine(summary.trim())
                appendLine()
            }
            if (keyPoints.isNotEmpty()) {
                appendLine("## 핵심 정리")
                keyPoints.map { it.trim() }.filter { it.isNotEmpty() }.forEach { appendLine("- $it") }
                appendLine()
            }
            appendLine("## 사용자 의도")
            appendLine(userIntent.trim().ifBlank { "따로 밝히지 않음" })
            appendLine()
            if (transcript.isNotBlank()) {
                appendLine("## 대화 맥락 (사용자 발화)")
                appendLine("> " + transcript.trim().lineSequence().joinToString("\n> "))
                appendLine()
            }
            if (modelReply.isNotBlank()) {
                appendLine("## 비서관 응답")
                appendLine("> " + modelReply.trim().lineSequence().joinToString("\n> "))
                appendLine()
            }
            imageFileName?.takeIf { it.isNotBlank() }?.let {
                appendLine("## 시야 스냅샷")
                appendLine("![[$it]]")
                appendLine()
            }
            appendLine("---")
            appendLine("_W630 AI 비서관이 음성 명령으로 자동 저장했습니다. 같은 폴더의 .jpg가 그 순간의 시야입니다._")
        }
    }

    const val FALLBACK_TITLE = "시선 메모"
    const val DEFAULT_CATEGORY = "일반"
    private const val MAX_TITLE_CHARS = 60

    private fun String.yaml(): String = replace("\"", "'").replace("\n", " ").trim()
}

/** Writes one `save_memory_log` call to `Documents/W630_Memos`. */
class MemoryLogWriter(private val context: Context) {
    data class Saved(
        val markdownPath: String,
        val imageName: String?,
        val title: String,
        val folder: String,
    )

    suspend fun save(
        summary: String,
        keyPoints: List<String>,
        category: String,
        userIntent: String,
        transcript: String = AssistantTranscriptMemory.recentUserSpeech(),
        modelReply: String = AssistantTranscriptMemory.recentModelSpeech(),
        atMs: Long = System.currentTimeMillis(),
    ): Saved = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val zone = ZoneId.systemDefault()
        val store = W630DocumentStore(appContext)
        val imageName = attachFrame(store, atMs, zone)
        val markdown = MemoryLogDocument.build(
            summary = summary,
            keyPoints = keyPoints,
            category = category,
            userIntent = userIntent,
            transcript = transcript,
            location = AssistantLocation.snapshot(appContext),
            atMs = atMs,
            zone = zone,
            imageFileName = imageName,
            modelReply = modelReply,
        )
        val fileName = MemoryLogDocument.fileName(atMs, zone)
        val path = store.write(
            folder = W630DocumentStore.MEMO_FOLDER,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        Log.i(TAG, "Memo saved image=${imageName != null} path=$path")
        Saved(
            markdownPath = path,
            imageName = imageName,
            title = MemoryLogDocument.title(summary),
            folder = store.memoFolderLabel(),
        )
    }

    /** The newest gated frame, when it is recent enough to be what the user was looking at. */
    private fun attachFrame(store: W630DocumentStore, atMs: Long, zone: ZoneId): String? {
        val frame = GeminiLiveFrameArchive.shared.latest() ?: return null
        if (atMs - frame.capturedAtMs > FRAME_MAX_AGE_MS) return null
        val name = MemoryLogDocument.imageFileName(atMs, zone)
        return runCatching {
            store.write(
                folder = W630DocumentStore.MEMO_FOLDER,
                displayName = name,
                mimeType = "image/jpeg",
                bytes = frame.jpeg,
            )
            name
        }.getOrElse { error ->
            Log.w(TAG, "Frame could not be stored: ${error.javaClass.simpleName}")
            null
        }
    }

    private companion object {
        const val TAG = "MemoryLogWriter"
        /** An older frame no longer shows what the memo is about. */
        const val FRAME_MAX_AGE_MS = 15_000L
    }
}
