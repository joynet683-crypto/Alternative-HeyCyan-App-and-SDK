package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 🎓 고등학생 1:1 과외 (P15, 2026-12-09): the Markdown a `save_tutor_note` call becomes, kept pure so
 * the file format and the same-day append can be tested without Android.
 *
 * One file per subject and day — `Documents/W630_Memos/TutorNotes/<영어|수학>/<YYYY-MM-DD>.md` — and
 * every explained word, sentence or correction is appended under a `## [HH:mm:ss] <kind> · <term>`
 * heading, so a day of tutoring in one subject reads top to bottom. The 📝 메모 tile lists these
 * notes too (the 🎓 과외노트 chip), because the memo viewer reads the whole `W630_Memos` tree. The
 * problem/passage snapshot of the moment goes beside the note as `tutor_<YYYYMMDD_HHmmss>.jpg`.
 */
object TutorNoteDocument {
    const val SUBJECT_MATH = "수학"
    const val SUBJECT_ENGLISH = "영어"

    /** The two subjects the mode's function schema offers, in the order the chips show them. */
    val SUBJECTS: List<String> = listOf(SUBJECT_ENGLISH, SUBJECT_MATH)

    /** ① 영어 단어 — one word circled or underlined. */
    const val KIND_WORD = "단어"

    /** ② 영어 문장 — a sentence underlined or tapped twice. */
    const val KIND_PHRASE = "구문"

    /** ③ 수학 오답·풀이 코칭 — a problem or a notebook line that went wrong. */
    const val KIND_CORRECTION = "오답코칭"

    /** The three kinds the mode's function schema offers. */
    val KINDS: List<String> = listOf(KIND_WORD, KIND_PHRASE, KIND_CORRECTION)

    /** The sub-folder the tutor notes keep, inside the memo folder. */
    const val NOTES_FOLDER = "W630_Memos/TutorNotes"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    /**
     * "영어" or "수학" from whatever Gemini sent. The schema's enum already limits the value, but a
     * model writing "English", "영어 독해" or "math" still lands in the right note.
     */
    fun subject(raw: String?): String {
        val text = raw?.trim().orEmpty()
        val isEnglish = text.contains("영") ||
            text.contains("eng", ignoreCase = true)
        return if (isEnglish && !text.contains("수")) SUBJECT_ENGLISH else SUBJECT_MATH
    }

    /** "단어", "구문" or "오답코칭"; anything else becomes the kind its wording implies. */
    fun kind(raw: String?): String {
        val text = raw?.trim().orEmpty()
        return when {
            text.contains("단어") || text.contains("어휘") || text.contains("word", ignoreCase = true) ->
                KIND_WORD
            text.contains("오답") || text.contains("첨삭") || text.contains("풀이") || text.contains("코칭") ->
                KIND_CORRECTION
            else -> KIND_PHRASE
        }
    }

    /** The folder one subject's notes live in: `W630_Memos/TutorNotes/영어`. */
    fun folder(subject: String): String = "$NOTES_FOLDER/${TutorNoteDocument.subject(subject)}"

    fun date(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun time(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** `20261209_193012`, for the snapshot beside the note. */
    fun stamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** `2026-12-09.md`: one file per subject per day. */
    fun fileName(date: String): String = "$date.md"

    /** `tutor_20261209_193012.jpg`: the page as it looked when the note was made. */
    fun imageFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "tutor_${stamp(atMs, zone)}.jpg"

    /** The head of a new subject-date note; nothing is written before the first explanation. */
    fun header(subject: String, date: String): String = buildString {
        val cleanSubject = TutorNoteDocument.subject(subject)
        appendLine("---")
        appendLine("title: \"$date $cleanSubject 과외 노트\"")
        appendLine("subject: \"$cleanSubject\"")
        appendLine("date: \"$date\"")
        appendLine("source: \"W630 AI 비서관 (Gemini Live) · 🎓 고등학생 1:1 과외\"")
        appendLine("---")
        appendLine()
        appendLine("# 🎓 $date $cleanSubject 과외 노트")
        appendLine()
        appendLine("_펜으로 밑줄·동그라미한 단어·문장과 오답 첨삭을 하나씩 이어 붙입니다._")
        appendLine()
    }

    /**
     * The heading a section starts with: `## [HH:mm:ss] <kind> · <term>`. The notebook finds a
     * section again by exactly this line when a record is reviewed or deleted.
     */
    fun heading(kind: String, term: String, atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val cleanKind = TutorNoteDocument.kind(kind)
        val cleanTerm = term.trim().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val headingTerm = cleanTerm.ifBlank { "표시한 부분" }.take(MAX_HEADING_CHARS)
        return "## [${time(atMs, zone)}] $cleanKind · $headingTerm"
    }

    /**
     * One explanation the way the mode asks for it: `## [HH:mm:ss] <kind> · <term>`, then the
     * pronunciation/meaning of a word, the unit and the mistake tag (P18), the explanation body and
     * — kept apart from the body — the answer, the snapshot of the page and the footer.
     */
    fun section(
        subject: String,
        kind: String,
        term: String,
        content: String,
        pronunciation: String,
        meaning: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        imageFileName: String? = null,
        unit: String = "",
        mistakeTag: String = "",
        answer: String = "",
    ): String = buildString {
        val cleanSubject = TutorNoteDocument.subject(subject)
        val cleanKind = TutorNoteDocument.kind(kind)
        appendLine(heading(cleanKind, term, atMs, zone))
        appendLine()
        meaning.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**뜻**: $it")
            appendLine()
        }
        pronunciation.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**발음**: $it")
            appendLine()
        }
        unit.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**단원**: $it")
            appendLine()
        }
        mistakeTag.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**오답 원인**: $it")
            appendLine()
        }
        appendLine(content.trim().ifEmpty { "_(${MISSING_CONTENT})_" })
        appendLine()
        answer.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("**정답·해설**: $it")
            appendLine()
        }
        imageFileName?.takeIf { it.isNotBlank() }?.let {
            appendLine("![[$it]]")
            appendLine()
        }
        appendLine("<sub>🎓 $cleanSubject · ${date(atMs, zone)} ${time(atMs, zone)} · W630 과외</sub>")
        appendLine()
    }

    /**
     * The whole file after one more explanation: the header when the day's note does not exist yet,
     * otherwise the existing text with the new section after it (no second file, no "… (1).md").
     */
    fun append(
        existing: String?,
        subject: String,
        kind: String,
        term: String,
        content: String,
        pronunciation: String,
        meaning: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        imageFileName: String? = null,
        unit: String = "",
        mistakeTag: String = "",
        answer: String = "",
    ): String {
        val date = date(atMs, zone)
        val one = section(
            subject = subject,
            kind = kind,
            term = term,
            content = content,
            pronunciation = pronunciation,
            meaning = meaning,
            atMs = atMs,
            zone = zone,
            imageFileName = imageFileName,
            unit = unit,
            mistakeTag = mistakeTag,
            answer = answer,
        )
        val before = existing?.trim()?.takeIf { it.isNotEmpty() }
        return if (before == null) header(subject, date) + one else before + "\n\n" + one
    }

    /**
     * The note after one section was cut out by the notebook's 🗑️. A section runs from its
     * `## [HH:mm:ss] <kind> · <term>` heading to the next heading, so the other explanations of the
     * same day survive untouched. An unknown section returns the text unchanged.
     */
    fun withoutSection(
        markdown: String,
        kind: String,
        term: String,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val target = heading(kind, term, atMs, zone).trimEnd()
        val lines = markdown.lines()
        val start = lines.indexOfFirst { it.trimEnd() == target }
        if (start < 0) return markdown
        var end = start + 1
        while (end < lines.size && !lines[end].trimStart().startsWith("## [")) end++
        val kept = (lines.subList(0, start) + lines.subList(end, lines.size)).toMutableList()
        while (kept.isNotEmpty() && kept.last().isBlank()) kept.removeAt(kept.size - 1)
        while (kept.size > 1 && kept[kept.size - 1].isNotBlank() && kept[kept.size - 2].isBlank()) {
            kept.removeAt(kept.size - 1)
        }
        return kept.joinToString("\n") + "\n"
    }

    private const val MAX_HEADING_CHARS = 60

    /** What an empty body says instead of nothing, so the note's shape stays the same. */
    private const val MISSING_CONTENT = "설명이 비어 있습니다. 학생이 \"다시 설명해 줘\"라고 하면 이어서 설명합니다."
}

/**
 * Writes one `save_tutor_note` call into the subject's day note and stores the page snapshot beside
 * it (`tutor_<YYYYMMDD_HHmmss>.jpg`), the same frame the tutor read the mark from.
 */
class TutorNoteSaver(private val context: Context) {
    data class Saved(
        val markdownPath: String,
        val subject: String,
        val kind: String,
        val date: String,
        val imageName: String?,
    )

    suspend fun save(
        subject: String,
        kind: String,
        term: String,
        content: String,
        pronunciation: String = "",
        meaning: String = "",
        atMs: Long = System.currentTimeMillis(),
        unit: String = "",
        mistakeTag: String = "",
        answer: String = "",
    ): Saved = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = W630DocumentStore(appContext)
        val zone = ZoneId.systemDefault()
        val cleanSubject = TutorNoteDocument.subject(subject)
        val cleanKind = TutorNoteDocument.kind(kind)
        val folder = TutorNoteDocument.folder(cleanSubject)
        val date = TutorNoteDocument.date(atMs, zone)
        val fileName = TutorNoteDocument.fileName(date)
        val imageName = attachFrame(store, folder, atMs, zone)
        val existing = store.readTextIn(folder, fileName)
        val markdown = TutorNoteDocument.append(
            existing = existing,
            subject = cleanSubject,
            kind = cleanKind,
            term = term,
            content = content,
            pronunciation = pronunciation,
            meaning = meaning,
            atMs = atMs,
            zone = zone,
            imageFileName = imageName,
            unit = unit,
            mistakeTag = mistakeTag,
            answer = answer,
        )
        val path = store.replaceIn(
            folder = folder,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        // P18: the same explanation also becomes a record in TutorNotes/tutor_records.json, which
        // carries the mistake tag, the unit, the answer (hidden behind the notebook's spoiler) and
        // the +3/+7/+14일 review clock. The Markdown above stays the human-readable original.
        val record = TutorRecord(
            id = "${TutorNoteDocument.stamp(atMs, zone)}-$cleanSubject",
            subject = cleanSubject,
            kind = cleanKind,
            term = term,
            content = content,
            pronunciation = pronunciation,
            meaning = meaning,
            answer = answer,
            mistakeTag = mistakeTag,
            unit = unit,
            createdAtMs = atMs,
            imageName = imageName.orEmpty(),
            date = date,
        )
        TutorNotebookStore(appContext).add(record)
        Log.i(TAG, "Tutor note saved subject=$cleanSubject kind=$cleanKind appended=${existing != null} image=${imageName != null} path=$path")
        Saved(markdownPath = path, subject = cleanSubject, kind = cleanKind, date = date, imageName = imageName)
    }

    /** The newest gated frame — the page with the pen mark — as the note's snapshot. */
    private fun attachFrame(store: W630DocumentStore, folder: String, atMs: Long, zone: ZoneId): String? {
        val frame = GeminiLiveFrameArchive.shared.latest() ?: return null
        if (atMs - frame.capturedAtMs > FRAME_MAX_AGE_MS) return null
        val name = TutorNoteDocument.imageFileName(atMs, zone)
        return runCatching {
            store.write(
                folder = folder,
                displayName = name,
                mimeType = "image/jpeg",
                bytes = frame.jpeg,
            )
            name
        }.getOrElse { error ->
            Log.w(TAG, "Tutor snapshot could not be stored: ${error.javaClass.simpleName}")
            null
        }
    }

    private companion object {
        const val TAG = "TutorNoteSaver"

        /** A frame older than this no longer shows the page being asked about. */
        const val FRAME_MAX_AGE_MS = 30_000L
    }
}
