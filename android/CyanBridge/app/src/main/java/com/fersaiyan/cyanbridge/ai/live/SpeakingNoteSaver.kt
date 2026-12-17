package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 🎙️ 영어·면접 스피킹 코치 (v5, 2026-12-17): the Markdown one `save_speaking_note` call becomes.
 *
 * One file per day — `Documents/W630_Memos/SpeakingNotes/<YYYY-MM-DD>.md` — and every correction,
 * expression or mock-interview feedback is appended under a `## [HH:mm:ss] <kind>` heading with the
 * user's own sentence, the more natural expression, why it is better and an example. The 📝 메모 tile
 * lists these notes too (the memo viewer reads the whole `W630_Memos` tree), so a day of speaking
 * practice can be reviewed from the phone without another screen.
 *
 * The format is kept free of Android so it can be unit-tested; [SpeakingNoteSaver] does the writing.
 */
object SpeakingNoteDocument {
    /** ① 표현 — a phrase worth keeping. */
    const val KIND_EXPRESSION = "표현"

    /** ② 교정 — a correction of what the user actually said. */
    const val KIND_CORRECTION = "교정"

    /** ③ 면접피드백 — what the examiner said about one answer. */
    const val KIND_INTERVIEW = "면접피드백"

    /** The three kinds the mode's function schema offers. */
    val KINDS: List<String> = listOf(KIND_EXPRESSION, KIND_CORRECTION, KIND_INTERVIEW)

    /** The sub-folder the speaking notes keep, inside the memo folder. */
    const val NOTES_FOLDER = "W630_Memos/SpeakingNotes"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

    /** "표현", "교정" or "면접피드백" from whatever Gemini sent. */
    fun kind(raw: String?): String {
        val text = raw?.trim().orEmpty()
        return when {
            text.contains("면접") || text.contains("interview", ignoreCase = true) -> KIND_INTERVIEW
            text.contains("교정") || text.contains("고침") || text.contains("correction", ignoreCase = true) ->
                KIND_CORRECTION
            text.contains("표현") || text.contains("phrase", ignoreCase = true) -> KIND_EXPRESSION
            else -> KINDS.firstOrNull { it == text } ?: KIND_EXPRESSION
        }
    }

    fun date(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun time(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** `2026-12-17.md`: one file per day. */
    fun fileName(date: String): String = "$date.md"

    /** The head of a new day's note; nothing is written before the first correction. */
    fun header(date: String): String = buildString {
        appendLine("---")
        appendLine("title: \"$date 스피킹 노트\"")
        appendLine("date: \"$date\"")
        appendLine("source: \"제미나이 포켓 (Gemini Live) · 🎙️ 영어·면접 스피킹 코치\"")
        appendLine("---")
        appendLine()
        appendLine("# 🎙️ $date 스피킹 노트")
        appendLine()
        appendLine("_영어 프리토킹·모의면접에서 교정한 표현과 피드백을 하나씩 이어 붙입니다._")
        appendLine()
    }

    /** `## [HH:mm:ss] <kind> · <phrase>` — the line the note is found by again. */
    fun heading(kind: String, phrase: String, atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val cleanKind = kind(kind)
        val cleanPhrase = phrase.trim().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val headingPhrase = cleanPhrase.ifBlank { "방금 표현" }.take(MAX_HEADING_CHARS)
        return "## [${time(atMs, zone)}] $cleanKind · $headingPhrase"
    }

    /** One record: the user's sentence, the better expression, why, and an example. */
    fun section(
        kind: String,
        phrase: String,
        better: String,
        tip: String,
        example: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        val cleanKind = kind(kind)
        appendLine(heading(cleanKind, phrase, atMs, zone))
        appendLine()
        phrase.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**내가 한 말**: $it")
            appendLine()
        }
        better.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**더 자연스러운 표현**: $it")
            appendLine()
        }
        tip.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**왜**: $it")
            appendLine()
        }
        example.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**예문**: $it")
            appendLine()
        }
        appendLine("<sub>🎙️ $cleanKind · ${date(atMs, zone)} ${time(atMs, zone)} · 제미나이 포켓</sub>")
        appendLine()
    }

    /**
     * The whole file after one more record: the header when the day's note does not exist yet,
     * otherwise the existing text with the new section after it.
     */
    fun append(
        existing: String?,
        kind: String,
        phrase: String,
        better: String,
        tip: String,
        example: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val one = section(kind, phrase, better, tip, example, atMs, zone)
        val before = existing?.trim()?.takeIf { it.isNotEmpty() }
        return if (before == null) header(date(atMs, zone)) + one else before + "\n\n" + one
    }

    private const val MAX_HEADING_CHARS = 60
}

/** Writes one `save_speaking_note` call into the day's note (no snapshot: this mode has no camera). */
class SpeakingNoteSaver(private val context: Context) {
    data class Saved(
        val markdownPath: String,
        val kind: String,
        val date: String,
    )

    suspend fun save(
        kind: String,
        phrase: String,
        better: String,
        tip: String = "",
        example: String = "",
        atMs: Long = System.currentTimeMillis(),
    ): Saved = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = W630DocumentStore(appContext)
        val zone = ZoneId.systemDefault()
        val cleanKind = SpeakingNoteDocument.kind(kind)
        val date = SpeakingNoteDocument.date(atMs, zone)
        val fileName = SpeakingNoteDocument.fileName(date)
        val folder = SpeakingNoteDocument.NOTES_FOLDER
        val existing = store.readTextIn(folder, fileName)
        val markdown = SpeakingNoteDocument.append(
            existing = existing,
            kind = cleanKind,
            phrase = phrase,
            better = better,
            tip = tip,
            example = example,
            atMs = atMs,
            zone = zone,
        )
        val path = store.replaceIn(
            folder = folder,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        Log.i(TAG, "Speaking note saved kind=$cleanKind appended=${existing != null} path=$path")
        Saved(markdownPath = path, kind = cleanKind, date = date)
    }

    private companion object {
        const val TAG = "SpeakingNoteSaver"
    }
}
