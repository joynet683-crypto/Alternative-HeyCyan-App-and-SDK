package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🎓 고등학생 1:1 과외 (P18, 2026-12-10) — the structured side of the tutor notes.
 *
 * P15 wrote one Markdown file per subject and day (`Documents/W630_Memos/TutorNotes/<영어|수학>/<날짜>.md`).
 * That file stays exactly as it was (Obsidian still opens it), and every `save_tutor_note` also lands
 * here as a record in `Documents/W630_Memos/TutorNotes/tutor_records.json`, which carries what the
 * Markdown headings cannot hold as data:
 *
 * - `mistake_tag` (개념부족·조건누락·식세우기·계산실수·시간부족·어휘·구문) and `unit` (단원·유형),
 * - `answer` (정답·핵심 해설) kept apart from the explanation body, so the notebook can hide it
 *   behind a `[정답·해설 보기]` spoiler,
 * - the spaced-review clock: `reviewStage` 0~3 and `lastReviewedAtMs`, with intervals
 *   +3일 → +7일 → +14일 → 완료,
 * - the page snapshot's file name, so the card and the deletion know which `.jpg` belongs to it.
 *
 * Markdown files written by P15 (or edited by hand) are read back as *legacy* records: parsed from
 * their `## [HH:mm:ss] <유형> · <term>` sections and shown together with the JSON records, without
 * rewriting the user's files. Reviewing a legacy record materialises it into the JSON file, and
 * deleting one removes only its section (and the section's snapshot) from the Markdown.
 */
object TutorNotebook {
    /** The folder both formats live in, under `W630_Memos`. */
    const val FOLDER = "W630_Memos/TutorNotes"

    /** The app's structured index beside the day notes. */
    const val RECORDS_FILE = "tutor_records.json"

    /** Bumped when the record shape changes; an unknown file version is still read field by field. */
    const val RECORDS_VERSION = 1

    /** At most this many records are kept; the oldest reviewed records fall off first. */
    const val MAX_RECORDS = 800

    /** The 오답 원인 tags the tool and the notebook offer, in chip order. */
    val MISTAKE_TAGS: List<String> = listOf(
        "개념부족",
        "조건누락",
        "식세우기",
        "계산실수",
        "시간부족",
        "어휘·구문",
    )

    /** How many days after the previous review each stage is due. */
    val REVIEW_INTERVAL_DAYS: List<Long> = listOf(3L, 7L, 14L)

    const val STAGE_DONE = 3

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** `3일 뒤`, `7일 뒤`, `14일 뒤`, `완료`. */
    fun intervalLabel(stage: Int): String = when {
        stage >= STAGE_DONE -> "완료"
        stage < 0 -> "${REVIEW_INTERVAL_DAYS.first()}일 뒤"
        else -> "${REVIEW_INTERVAL_DAYS[stage]}일 뒤"
    }

    fun intervalMs(stage: Int): Long? = REVIEW_INTERVAL_DAYS.getOrNull(stage)?.let { it * DAY_MS }
}

/**
 * One explained word, sentence or correction as the notebook shows it.
 *
 * [legacy] is true for a record read from a P15 Markdown file that the JSON index does not hold yet;
 * the notebook writes such a record into the JSON the moment it is reviewed or edited, and keeps the
 * Markdown as the human-readable original.
 */
data class TutorRecord(
    val id: String,
    val subject: String,
    val kind: String,
    val term: String,
    val content: String,
    val pronunciation: String = "",
    val meaning: String = "",
    val answer: String = "",
    val mistakeTag: String = "",
    val unit: String = "",
    val createdAtMs: Long,
    val reviewStage: Int = 0,
    val lastReviewedAtMs: Long = 0L,
    val imageName: String = "",
    val date: String = "",
    val legacy: Boolean = false,
) {
    /** The clock the next review counts from: the last review, or the moment it was saved. */
    val reviewBaseMs: Long get() = if (lastReviewedAtMs > 0L) lastReviewedAtMs else createdAtMs

    /** When this record is due again, or null once the 14-day review is done. */
    fun nextReviewAtMs(): Long? = TutorNotebook.intervalMs(reviewStage)?.let { reviewBaseMs + it }

    fun isDue(nowMs: Long): Boolean = nextReviewAtMs()?.let { nowMs >= it } ?: false

    /** `D+3 · 오늘 복습`, `D+7 · 2일 남음`, `복습 완료`. */
    fun reviewLabel(nowMs: Long): String {
        val next = nextReviewAtMs() ?: return "복습 완료"
        val days = Math.ceil((next - nowMs).toDouble() / (24.0 * 60.0 * 60.0 * 1000.0)).toInt()
        val stage = "D+${TutorNotebook.REVIEW_INTERVAL_DAYS.getOrElse(reviewStage) { 14 }}"
        return when {
            days <= 0 -> "$stage · 오늘 복습"
            days == 1 -> "$stage · 내일"
            else -> "$stage · ${days}일 남음"
        }
    }

    /** The heading term the Markdown uses, so a section can be found again for deletion. */
    val headingTerm: String
        get() = term.trim().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?.take(60) ?: "표시한 부분"

    /** A stable key for de-duplicating a JSON record against the same Markdown section. */
    val key: String get() = "$date|$subject|$kind|${headingTerm.lowercase()}"
}

/** Reads, merges and rewrites the tutor notebook. Every call is safe to make from a coroutine. */
class TutorNotebookStore(context: Context) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()

    /** Every record, newest first: the JSON index plus any Markdown-only sections. */
    suspend fun load(nowMs: Long = System.currentTimeMillis()): List<TutorRecord> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { readAll(nowMs) }.getOrElse { error ->
                Log.w(TAG, "tutor notebook could not be read: ${error.javaClass.simpleName}")
                emptyList()
            }
        }
    }

    /** Adds (or replaces by [TutorRecord.key]) one record and rewrites the JSON index. */
    suspend fun add(record: TutorRecord): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val stored = readStored()
                val existing = stored.firstOrNull { it.key == record.key }
                // A record saved again (the same word explained twice in one day) keeps the review
                // stage the student already reached instead of restarting the clock at D+3.
                val merged = record.copy(
                    legacy = false,
                    reviewStage = maxOf(record.reviewStage, existing?.reviewStage ?: 0),
                    lastReviewedAtMs = maxOf(record.lastReviewedAtMs, existing?.lastReviewedAtMs ?: 0L),
                )
                writeStored(stored.filterNot { it.key == record.key } + merged)
                true
            }.getOrElse { error ->
                Log.w(TAG, "tutor record could not be stored: ${error.javaClass.simpleName}")
                false
            }
        }
    }

    /**
     * `[복습 완료 ✓]`: the record moves to the next interval (+3 → +7 → +14 → 완료). A legacy record
     * is first written into the JSON index, so its stage survives the Markdown file being edited.
     */
    suspend fun markReviewed(record: TutorRecord, nowMs: Long = System.currentTimeMillis()): TutorRecord? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val advanced = record.copy(
                        reviewStage = (record.reviewStage + 1).coerceAtMost(TutorNotebook.STAGE_DONE),
                        lastReviewedAtMs = nowMs,
                        legacy = false,
                    )
                    val stored = readStored().filterNot { it.key == record.key }
                    writeStored(stored + advanced)
                    advanced
                }.getOrElse { error ->
                    Log.w(TAG, "tutor review could not be stored: ${error.javaClass.simpleName}")
                    null
                }
            }
        }

    /**
     * `[🗑️ 삭제]`: the record leaves the JSON index, its Markdown section (if the note still has one)
     * is cut out of the day file, and the page snapshot the section embedded is removed. The
     * Markdown file of other sections on the same day stays untouched.
     */
    suspend fun delete(record: TutorRecord): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val store = W630DocumentStore(appContext)
            var removed = false
            runCatching {
                val stored = readStored().filterNot { it.key == record.key }
                writeStored(stored)
                removed = true
            }.onFailure { error -> Log.w(TAG, "tutor record could not be removed: ${error.javaClass.simpleName}") }

            runCatching {
                if (record.date.isNotBlank()) {
                    val folder = TutorNoteDocument.folder(record.subject)
                    val fileName = TutorNoteDocument.fileName(record.date)
                    val existing = store.readTextIn(folder, fileName)
                    if (existing != null) {
                        val rewritten = TutorNoteDocument.withoutSection(
                            markdown = existing,
                            kind = record.kind,
                            term = record.term,
                            atMs = record.createdAtMs,
                        )
                        if (rewritten != existing) {
                            if (rewritten.contains("## [")) {
                                store.replaceIn(folder, fileName, "text/markdown", rewritten.toByteArray(Charsets.UTF_8))
                            } else {
                                // The day's last section went: the header-only file goes with it, so the
                                // folder does not collect empty notes (the record is in the JSON index).
                                val wanted = "/TutorNotes/${record.subject}/$fileName"
                                store.files(W630Folder.MEMOS)
                                    .firstOrNull { it.pathLabel.replace('\\', '/').endsWith(wanted) }
                                    ?.let { store.deleteFile(it) }
                            }
                            removed = true
                        }
                    }
                }
            }.onFailure { error -> Log.w(TAG, "tutor note section could not be removed: ${error.javaClass.simpleName}") }

            runCatching {
                if (record.imageName.isNotBlank()) {
                    store.files(W630Folder.MEMOS)
                        .firstOrNull { it.name == record.imageName }
                        ?.let { store.deleteFile(it) }
                }
            }.onFailure { error -> Log.w(TAG, "tutor snapshot could not be removed: ${error.javaClass.simpleName}") }
            removed
        }
    }

    // ── reading ───────────────────────────────────────────────────────────────────────

    private fun readAll(nowMs: Long): List<TutorRecord> {
        val stored = readStored()
        val keys = stored.map { it.key }.toMutableSet()
        val legacy = readMarkdownRecords().filter { keys.add(it.key) }
        return (stored + legacy).sortedByDescending { it.createdAtMs }
    }

    private fun readStored(): List<TutorRecord> {
        val store = W630DocumentStore(appContext)
        val raw = store.readTutorRecords() ?: return emptyList()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val array = root.optJSONArray(JSON_KEY_RECORDS) ?: return emptyList()
        val records = mutableListOf<TutorRecord>()
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            runCatching { parseRecord(row) }.getOrNull()?.let { records += it }
        }
        return records
    }

    private fun parseRecord(row: JSONObject): TutorRecord {
        val createdAt = row.optLong("createdAtMs", 0L)
        val subject = TutorNoteDocument.subject(row.optString("subject"))
        val kind = TutorNoteDocument.kind(row.optString("kind"))
        val term = row.optString("term")
        return TutorRecord(
            id = row.optString("id").ifBlank { fallbackId(createdAt, subject, kind, term) },
            subject = subject,
            kind = kind,
            term = term,
            content = row.optString("content"),
            pronunciation = row.optString("pronunciation"),
            meaning = row.optString("meaning"),
            answer = row.optString("answer"),
            mistakeTag = row.optString("mistakeTag"),
            unit = row.optString("unit"),
            createdAtMs = createdAt,
            reviewStage = row.optInt("reviewStage", 0).coerceIn(0, TutorNotebook.STAGE_DONE),
            lastReviewedAtMs = row.optLong("lastReviewedAtMs", 0L),
            imageName = row.optString("imageName"),
            date = row.optString("date").ifBlank { TutorNoteDocument.date(createdAt) },
            legacy = false,
        )
    }

    private fun writeStored(records: List<TutorRecord>) {
        val trimmed = records
            .sortedByDescending { it.createdAtMs }
            .take(TutorNotebook.MAX_RECORDS)
        val array = JSONArray()
        trimmed.forEach { record ->
            array.put(
                JSONObject()
                    .put("id", record.id)
                    .put("subject", record.subject)
                    .put("kind", record.kind)
                    .put("term", record.term)
                    .put("content", record.content)
                    .put("pronunciation", record.pronunciation)
                    .put("meaning", record.meaning)
                    .put("answer", record.answer)
                    .put("mistakeTag", record.mistakeTag)
                    .put("unit", record.unit)
                    .put("createdAtMs", record.createdAtMs)
                    .put("reviewStage", record.reviewStage)
                    .put("lastReviewedAtMs", record.lastReviewedAtMs)
                    .put("imageName", record.imageName)
                    .put("date", record.date),
            )
        }
        val root = JSONObject()
            .put("version", TutorNotebook.RECORDS_VERSION)
            .put("updatedAtMs", System.currentTimeMillis())
            .put(JSON_KEY_RECORDS, array)
        W630DocumentStore(appContext).writeTutorRecords(root.toString())
    }

    /** P15 (and hand-edited) Markdown day notes, read back as records. */
    private fun readMarkdownRecords(): List<TutorRecord> {
        val store = W630DocumentStore(appContext)
        val files = store.files(W630Folder.MEMOS).filter {
            W630MemoFilter.kindOf(it) == W630MemoFilter.TUTOR && it.name.endsWith(".md", ignoreCase = true)
        }
        return files.flatMap { file ->
            runCatching {
                val text = store.readText(file) ?: return@runCatching emptyList()
                val path = file.pathLabel.replace('\\', '/')
                // `…/TutorNotes/영어/2026-12-09.md` → the folder segment is the subject.
                val folderSegment = path.substringAfter("/TutorNotes/", "").substringBefore('/')
                val subject = TutorNoteDocument.subject(folderSegment.ifBlank { file.name })
                val date = file.name.removeSuffix(".md")
                parseMarkdown(text, subject, date)
            }.getOrElse { error ->
                Log.w(TAG, "tutor markdown could not be read (${file.name}): ${error.javaClass.simpleName}")
                emptyList()
            }
        }
    }

    private fun parseMarkdown(markdown: String, subject: String, date: String): List<TutorRecord> {
        val zone = ZoneId.systemDefault()
        val records = mutableListOf<TutorRecord>()
        val heading = Regex("^## \\[(\\d{2}:\\d{2}:\\d{2})\\] (.+)$")
        val lines = markdown.lineSequence().toList()
        var index = 0
        while (index < lines.size) {
            val match = heading.find(lines[index].trim())
            if (match == null) {
                index++
                continue
            }
            val time = match.groupValues[1]
            val rest = match.groupValues[2]
            val kind = TutorNoteDocument.kind(rest.substringBefore(" · ").trim())
            val term = rest.substringAfter(" · ", "").trim()
            var end = index + 1
            while (end < lines.size && !heading.containsMatchIn(lines[end].trim())) end++
            val body = lines.subList(index + 1, end)
            records += parseSection(
                subject = subject,
                kind = kind,
                term = term,
                body = body,
                date = date,
                time = time,
                zone = zone,
            )
            index = end
        }
        return records
    }

    private fun parseSection(
        subject: String,
        kind: String,
        term: String,
        body: List<String>,
        date: String,
        time: String,
        zone: ZoneId,
    ): TutorRecord {
        var meaning = ""
        var pronunciation = ""
        var unit = ""
        var mistakeTag = ""
        val answer = StringBuilder()
        val content = StringBuilder()
        var inAnswer = false
        body.forEach { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> {
                    if (inAnswer) answer.appendLine()
                    content.appendLine()
                }
                line.startsWith("<sub>") -> inAnswer = false
                line.startsWith("![[") -> {
                    inAnswer = false
                }
                line.startsWith("**뜻**:") -> { meaning = line.removePrefix("**뜻**:").trim(); inAnswer = false }
                line.startsWith("**발음**:") -> { pronunciation = line.removePrefix("**발음**:").trim(); inAnswer = false }
                line.startsWith("**단원**:") -> { unit = line.removePrefix("**단원**:").trim(); inAnswer = false }
                line.startsWith("**오답 원인**:") -> { mistakeTag = line.removePrefix("**오답 원인**:").trim(); inAnswer = false }
                line.startsWith("**정답·해설**:") -> {
                    answer.appendLine(line.removePrefix("**정답·해설**:").trim())
                    inAnswer = true
                }
                inAnswer -> answer.appendLine(line)
                else -> content.appendLine(line)
            }
        }
        val createdAt = parseInstantMs(date, time, zone)
        val imageName = body.firstOrNull { it.trim().startsWith("![[") }
            ?.trim()?.removePrefix("![[")?.removeSuffix("]]")?.trim().orEmpty()
        return TutorRecord(
            id = fallbackId(createdAt, subject, kind, term),
            subject = subject,
            kind = kind,
            term = term,
            content = content.toString().trim(),
            pronunciation = pronunciation,
            meaning = meaning,
            answer = answer.toString().trim(),
            mistakeTag = mistakeTag,
            unit = unit,
            createdAtMs = createdAt,
            imageName = imageName,
            date = date,
            legacy = true,
        )
    }

    private fun parseInstantMs(date: String, time: String, zone: ZoneId): Long = runCatching {
        LocalDate.parse(date, DATE).atTime(LocalTime.parse(time, TIME)).atZone(zone).toInstant().toEpochMilli()
    }.getOrDefault(System.currentTimeMillis())

    private fun fallbackId(atMs: Long, subject: String, kind: String, term: String): String {
        val clean = term.trim().lowercase()
        val subjectHash = Math.abs(subject.hashCode())
        val kindHash = Math.abs(kind.hashCode())
        val termHash = Math.abs(clean.hashCode())
        return "t$atMs-$subjectHash-$kindHash-$termHash"
    }

    private companion object {
        const val TAG = "TutorNotebookStore"
        const val JSON_KEY_RECORDS = "records"

        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
