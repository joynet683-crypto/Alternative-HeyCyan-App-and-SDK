package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import com.fersaiyan.cyanbridge.ai.direct.DirectGeminiClient
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 🎙️ 저장된 녹음 파일 요약 (v5, 2026-12-17) — 성종님 요청: "시스템 파일 선택기(OpenDocument, 오디오 MIME)로 .m4a/.mp3/.wav를
 * 고르면 Gemini로 보내 핵심 요약·결정사항·할 일을 뽑아 W630_Memos 마크다운 노트로 저장".
 *
 * The picker gives a content URI, so no storage permission is needed. The file is read (up to
 * [MAX_BYTES]), sent as one `inlineData` audio part through [DirectGeminiClient.analyzeAudio] — the same
 * personal-key REST path the photo questions and the shorts script writer already use — and the answer
 * becomes `Documents/W630_Memos/AudioNotes/<날짜>_<이름>.md`.
 */
object AudioImport {
    /** Where the notes live, inside the memo folder the archives and 🧠 개인 기억 already read. */
    const val FOLDER = "W630_Memos/AudioNotes"

    /** A single inline request is comfortable up to this size; longer recordings still need the Files API. */
    const val MAX_BYTES = 18 * 1024 * 1024

    private const val TAG = "AudioImport"
    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val STAMP = DateTimeFormatter.ofPattern("HHmmss")

    /** The instruction the recording is summarized with. */
    const val PROMPT: String =
        "이 녹음 파일을 한국어로 정리해 주세요. 아래 다섯 항목을 마크다운으로 쓰고, 녹음에 없는 내용은 지어내지 마세요.\n" +
            "1. 한 줄 요약 (무엇에 대한 녹음인지)\n" +
            "2. 핵심 요약 (불릿 5~8개, 중요한 숫자·이름·날짜 포함)\n" +
            "3. 결정사항 (확정된 것만, 없으면 \"없음\")\n" +
            "4. 할 일 (누가 · 무엇을 · 언제까지, 들린 것만)\n" +
            "5. 다시 들을 구간 (중요한 부분 2~3개, 대략적인 시점과 이유)\n" +
            "마지막에 한 줄로 \"녹음 길이 추정\"을 적어 주세요. 알아듣기 어려운 부분은 (불명확)으로 표시하세요."

    data class Saved(
        val title: String,
        val markdownPath: String,
        val markdown: String,
        val characters: Int,
    )

    /** Summarizes [bytes] and stores the note; the Result carries Google's own message on failure. */
    suspend fun summarize(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        atMs: Long = System.currentTimeMillis(),
    ): Result<Saved> = withContext(Dispatchers.IO) {
        runCatching {
            require(bytes.isNotEmpty()) { "녹음 파일이 비어 있습니다" }
            require(bytes.size <= MAX_BYTES) { "파일이 너무 큽니다(약 18MB까지)" }
            val direct = DirectGeminiClient.analyzeAudio(
                context = context.applicationContext,
                prompt = PROMPT,
                audio = bytes,
                mimeType = mimeType.ifBlank { DirectGeminiClient.audioMimeTypeOf(fileName) },
                maxOutputTokens = 2_400,
            )
            val answer = direct.getOrThrow().trim()
            require(answer.isNotBlank()) { "요약 결과가 비어 있습니다" }
            val saved = save(context.applicationContext, fileName, answer, atMs)
            Log.i(TAG, "Audio summary saved ${saved.markdownPath} (${answer.length} chars)")
            saved
        }
    }

    /** Writes the summary as one note; the file name carries the date and the recording's name. */
    suspend fun save(context: Context, fileName: String, markdown: String, atMs: Long): Saved =
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val date = DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))
            val time = TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))
            val stamp = STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))
            val title = fileName.substringBeforeLast('.').ifBlank { "녹음" }.take(40)
            val body = buildString {
                appendLine("---")
                appendLine("title: \"$title 요약\"")
                appendLine("date: \"$date\"")
                appendLine("source: \"제미나이 포켓 (Gemini) · 🎙️ 녹음 파일 요약\"")
                appendLine("file: \"$fileName\"")
                appendLine("---")
                appendLine()
                appendLine("# 🎙️ $title 요약")
                appendLine()
                appendLine("_원본: $fileName · $date $time · 제미나이 포켓_")
                appendLine()
                appendLine(markdown.trim())
                appendLine()
            }
            val name = "${date}_${stamp}_${title.replace(Regex("[^0-9A-Za-z가-힣 _-]"), "_").trim()}.md"
            val path = W630DocumentStore(context.applicationContext).write(
                folder = FOLDER,
                displayName = name,
                mimeType = "text/markdown",
                bytes = body.toByteArray(Charsets.UTF_8),
            )
            Saved(title = title, markdownPath = path, markdown = markdown.trim(), characters = markdown.length)
        }

    /** `🎙️ 회의 녹음.m4a · 8,420자 요약 → Documents/W630_Memos/AudioNotes/…` */
    fun savedLine(saved: Saved): String = String.format(
        Locale.KOREA,
        "🎙️ %s 요약 완료 · %,d자 · %s",
        saved.title,
        saved.characters,
        saved.markdownPath,
    )

    /** The 오디오 MIME filter the picker opens with. */
    val PICKER_MIME: Array<String> = arrayOf("audio/*")
}
