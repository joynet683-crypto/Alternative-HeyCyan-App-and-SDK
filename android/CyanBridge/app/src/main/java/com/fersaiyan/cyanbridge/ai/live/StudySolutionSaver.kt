package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 📚 수학·영어 문제 풀이 (#2004): the Markdown a `save_study_solution` call becomes, kept pure so the
 * file format and the same-day append can be tested without Android.
 *
 * One file per subject and day — `Documents/W630_Memos/StudyNotes/<수학|영어>/<YYYY-MM-DD>.md` — and
 * every solved problem is appended under a `## [HH:mm:ss] <problem_summary>` heading, so a day's work
 * in one subject reads top to bottom. The 📝 메모 tile in the app lists it too, because the memo
 * viewer reads the whole `W630_Memos` tree.
 */
object StudySolutionDocument {
    const val SUBJECT_MATH = "수학"
    const val SUBJECT_ENGLISH = "영어"

    /** The two subjects the mode's function schema offers, in the order the chips show them. */
    val SUBJECTS: List<String> = listOf(SUBJECT_MATH, SUBJECT_ENGLISH)

    /** The sub-folder each subject keeps, inside the memo folder. */
    const val NOTES_FOLDER = "W630_Memos/StudyNotes"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    /**
     * "수학" or "영어" from whatever Gemini sent. The schema's enum already limits the value, but a
     * model that writes "English", "영어 독해" or "math" still lands in the right note.
     */
    fun subject(raw: String?): String {
        val text = raw?.trim().orEmpty()
        val isEnglish = text.contains("영") ||
            text.contains("eng", ignoreCase = true)
        return if (isEnglish) SUBJECT_ENGLISH else SUBJECT_MATH
    }

    /** The folder one subject's notes live in: `W630_Memos/StudyNotes/수학`. */
    fun folder(subject: String): String = "$NOTES_FOLDER/${StudySolutionDocument.subject(subject)}"

    fun date(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun time(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** `20261208_140312`, for the snapshot beside the note. */
    fun stamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** `2026-12-08.md`: one file per subject per day. */
    fun fileName(date: String): String = "$date.md"

    /** `study_20261208_140312.jpg`: that problem's camera snapshot. */
    fun imageFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "study_${stamp(atMs, zone)}.jpg"

    /** The head of a new subject-date note; nothing is written before the first problem. */
    fun header(subject: String, date: String): String = buildString {
        val cleanSubject = StudySolutionDocument.subject(subject)
        appendLine("---")
        appendLine("title: \"$date $cleanSubject 풀이 노트\"")
        appendLine("subject: \"$cleanSubject\"")
        appendLine("date: \"$date\"")
        appendLine("source: \"W630 AI 비서관 (Gemini Live)\"")
        appendLine("---")
        appendLine()
        appendLine("# 📚 $date $cleanSubject 풀이 노트")
        appendLine()
        appendLine("_2.5초 시선 고정으로 감지한 문제를 중위권 눈높이로 하나씩 이어 붙입니다._")
        appendLine()
    }

    /**
     * One solved problem the way #2098 asks for it: the heading (`## [HH:mm:ss] <problem_summary>`), the
     * answer, and then 출제 의도 · 생각의 중심 · 놓치면 안 되는 사항 · 쉬운 단계별 해설 · 핵심 정리.
     */
    fun section(
        subject: String,
        problemSummary: String,
        questionIntent: String,
        thinkingFocus: String,
        mustNotMiss: String,
        solutionSteps: String,
        keyTakeaways: String,
        answer: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        imageFileName: String? = null,
    ): String = buildString {
        val cleanSubject = StudySolutionDocument.subject(subject)
        val summary = problemSummary.trim().ifBlank { "문제" }
        val heading = summary.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "문제"
        appendLine("## [${time(atMs, zone)}] ${heading.take(MAX_HEADING_CHARS)}")
        appendLine()
        answer.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**정답**: $it")
            appendLine()
        }
        appendLine("### 문제 요약")
        appendLine(summary)
        appendLine()
        appendSection(HEADING_INTENT, questionIntent)
        appendSection(HEADING_FOCUS, thinkingFocus)
        appendLine("### $HEADING_MISS")
        appendLine(formatOrPlaceholder(mustNotMiss) { formatList(it) })
        appendLine()
        appendLine("### $HEADING_STEPS")
        appendLine(formatSteps(solutionSteps))
        appendLine()
        val takeaways = formatList(keyTakeaways)
        if (takeaways.isNotEmpty()) {
            appendLine("### $HEADING_TAKEAWAYS")
            appendLine(takeaways)
            appendLine()
        }
        imageFileName?.takeIf { it.isNotBlank() }?.let {
            appendLine("![[$it]]")
            appendLine()
        }
        appendLine("<sub>📚 $cleanSubject · ${date(atMs, zone)} ${time(atMs, zone)} · W630 문제 풀이</sub>")
        appendLine()
    }

    /** A prose section, or a place marker when the model left it empty. */
    private fun StringBuilder.appendSection(heading: String, body: String) {
        appendLine("### $heading")
        appendLine(formatOrPlaceholder(body) { it.trim() })
        appendLine()
    }

    private fun formatOrPlaceholder(raw: String, format: (String) -> String): String {
        val text = raw.trim()
        return if (text.isEmpty()) "_(${MISSING_SECTION})_" else format(text)
    }

    /**
     * The whole file after one more problem: the header when the day's note does not exist yet,
     * otherwise the existing text with the new section after it (no second file, no "… (1).md").
     */
    fun append(
        existing: String?,
        subject: String,
        problemSummary: String,
        questionIntent: String,
        thinkingFocus: String,
        mustNotMiss: String,
        solutionSteps: String,
        keyTakeaways: String,
        answer: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        imageFileName: String? = null,
    ): String {
        val date = date(atMs, zone)
        val section = section(
            subject = subject,
            problemSummary = problemSummary,
            questionIntent = questionIntent,
            thinkingFocus = thinkingFocus,
            mustNotMiss = mustNotMiss,
            solutionSteps = solutionSteps,
            keyTakeaways = keyTakeaways,
            answer = answer,
            atMs = atMs,
            zone = zone,
            imageFileName = imageFileName,
        )
        val before = existing?.trim()?.takeIf { it.isNotEmpty() }
        return if (before == null) {
            header(subject, date) + section
        } else {
            before + "\n\n" + section
        }
    }

    /** Steps stay numbered when Gemini already numbered them; a plain paragraph becomes a list. */
    internal fun formatSteps(raw: String): String {
        val lines = raw.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return "1. (풀이 단계가 비어 있습니다)"
        if (lines.size == 1) return "1. ${lines.first().removePrefix("1.").trim()}"
        val numbered = lines.count { NUMBERED.matches(it) } >= lines.size / 2
        return if (numbered) {
            lines.joinToString("\n")
        } else {
            lines.mapIndexed { index, line -> "${index + 1}. ${line.removePrefix("- ").trim()}" }.joinToString("\n")
        }
    }

    /** Takeaways become a bullet list, one per line. */
    internal fun formatList(raw: String): String = raw.trim()
        .lines()
        .map { it.trim().trimStart('-', '*', '•', '·').trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n") { "- $it" }

    private val NUMBERED = Regex("^(\\d+[.)]|[①-⑩])\\s*.*")
    private const val MAX_HEADING_CHARS = 60

    /** The five section headings #2098 asks for, verbatim. */
    const val HEADING_INTENT = "🎯 출제 의도 및 의미"
    const val HEADING_FOCUS = "🧭 생각의 중심"
    const val HEADING_MISS = "⚠️ 놓치면 안 되는 사항"
    const val HEADING_STEPS = "📝 쉬운 단계별 해설"
    const val HEADING_TAKEAWAYS = "💡 핵심 정리"

    /** What an empty section says instead of nothing, so the note's shape stays the same. */
    private const val MISSING_SECTION = "모델이 이 항목을 적지 않았습니다. \"다시 설명해 줘\"라고 하면 이어서 설명합니다."
}

/**
 * Writes one `save_study_solution` call into the subject's day note and stores the problem's
 * snapshot beside it (`study_<YYYYMMDD_HHmmss>.jpg`), the same frame the model read.
 */
class StudySolutionSaver(private val context: Context) {
    data class Saved(
        val markdownPath: String,
        val subject: String,
        val date: String,
        val imageName: String?,
    )

    suspend fun save(
        subject: String,
        problemSummary: String,
        questionIntent: String,
        thinkingFocus: String,
        mustNotMiss: String,
        solutionSteps: String,
        keyTakeaways: String,
        answer: String,
        atMs: Long = System.currentTimeMillis(),
    ): Saved = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = W630DocumentStore(appContext)
        val zone = ZoneId.systemDefault()
        val cleanSubject = StudySolutionDocument.subject(subject)
        val folder = StudySolutionDocument.folder(cleanSubject)
        val date = StudySolutionDocument.date(atMs, zone)
        val fileName = StudySolutionDocument.fileName(date)
        val imageName = attachFrame(store, folder, atMs, zone)
        val existing = store.readTextIn(folder, fileName)
        val markdown = StudySolutionDocument.append(
            existing = existing,
            subject = cleanSubject,
            problemSummary = problemSummary,
            questionIntent = questionIntent,
            thinkingFocus = thinkingFocus,
            mustNotMiss = mustNotMiss,
            solutionSteps = solutionSteps,
            keyTakeaways = keyTakeaways,
            answer = answer,
            atMs = atMs,
            zone = zone,
            imageFileName = imageName,
        )
        val path = store.replaceIn(
            folder = folder,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        Log.i(TAG, "Study solution saved subject=$cleanSubject appended=${existing != null} image=${imageName != null} path=$path")
        Saved(markdownPath = path, subject = cleanSubject, date = date, imageName = imageName)
    }

    /** The newest gated frame — the problem the wearer was looking at — as the note's snapshot. */
    private fun attachFrame(store: W630DocumentStore, folder: String, atMs: Long, zone: ZoneId): String? {
        val frame = GeminiLiveFrameArchive.shared.latest() ?: return null
        if (atMs - frame.capturedAtMs > FRAME_MAX_AGE_MS) return null
        val name = StudySolutionDocument.imageFileName(atMs, zone)
        return runCatching {
            store.write(
                folder = folder,
                displayName = name,
                mimeType = "image/jpeg",
                bytes = frame.jpeg,
            )
            name
        }.getOrElse { error ->
            Log.w(TAG, "Study snapshot could not be stored: ${error.javaClass.simpleName}")
            null
        }
    }

    private companion object {
        const val TAG = "StudySolutionSaver"

        /** A frame older than this no longer shows the problem on the page. */
        const val FRAME_MAX_AGE_MS = 30_000L
    }
}
