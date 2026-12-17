package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 📻 5분 복습 라디오 (v5, 2026-12-17) — the material the radio host reads, gathered from what the phone
 * already stored:
 *
 * - 🎓 과외 노트 ([TutorNotebookStore]): the records whose +3/+7/+14일 review is due today, plus the
 *   newest mistakes when nothing is due,
 * - 🎙️ 스피킹 노트 (`W630_Memos/SpeakingNotes/<날짜>.md`): the last few corrected expressions,
 * - 🧠 개인 기억 ([PersonalMemory]): the newest memos / meeting summaries of the last days.
 *
 * The digest is a compact list of "· 날짜 · 종류 · 무엇" lines, which becomes the opening turn
 * ([SpecializedModePrompts.reviewRadioPrompt]) — no camera, no screen: one tap on the earphones and the
 * user hears a 3~5 minute review while walking.
 */
object ReviewRadio {
    /** How many lines of each source the radio may read: a 5-minute show, not a dump. */
    const val MAX_TUTOR_LINES = 8
    const val MAX_SPEAKING_LINES = 4
    const val MAX_MEMORY_LINES = 4

    private val DATE = DateTimeFormatter.ofPattern("MM/dd")

    /**
     * Today's review list. [nowMs] is injectable so the "오늘 복습" rule can be unit-tested. An empty
     * string means there is nothing stored yet; the prompt then asks the user what to review.
     */
    suspend fun digest(context: Context, nowMs: Long = System.currentTimeMillis()): String =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            val zone = ZoneId.systemDefault()
            val lines = mutableListOf<String>()

            val due = runCatching {
                TutorNotebookStore(appContext).load(nowMs)
            }.getOrDefault(emptyList())
            val dueToday = due.filter { it.isDue(nowMs) }
            val tutorPicks = (if (dueToday.isNotEmpty()) dueToday else due)
                .sortedWith(compareByDescending<TutorRecord> { it.isDue(nowMs) }.thenByDescending { it.createdAtMs })
                .take(MAX_TUTOR_LINES)
            if (dueToday.isNotEmpty()) {
                lines += "· 오늘 복습 대상 ${dueToday.size}건 중 ${tutorPicks.size}건 (과외 노트 +3/+7/+14일)"
            }
            tutorPicks.forEach { record ->
                val subject = record.subject.ifBlank { "과외" }
                val label = record.kind.ifBlank { "오답" }
                val answer = record.answer.ifBlank { record.content }.trim().lineSequence().firstOrNull().orEmpty()
                lines += "· $subject $label · ${record.term.trim().take(40)}" +
                    (if (answer.isBlank()) "" else " → ${answer.take(60)}")
            }

            val speaking = speakingLines(appContext, limit = MAX_SPEAKING_LINES)
            if (speaking.isNotEmpty()) {
                lines += ""
                lines += "· 최근 교정 표현 (스피킹 노트)"
                speaking.forEach { lines += it }
            }

            val memory = runCatching { PersonalMemory.digest(appContext, nowMs) }.getOrDefault("")
                .lineSequence()
                .filter { it.startsWith("·") }
                .take(MAX_MEMORY_LINES)
                .toList()
            if (memory.isNotEmpty()) {
                lines += ""
                lines += "· 최근 기록 (메모·회의·요약)"
                memory.forEach { lines += it }
            }

            if (lines.isEmpty()) return@withContext ""
            buildString {
                append("복습일 ${DATE.format(Instant.ofEpochMilli(nowMs).atZone(zone))} ")
                append("· 총 ${lines.count { it.startsWith("·") }}건\n")
                lines.forEach { appendLine(it) }
            }
        }

    /**
     * The last corrected expressions of the speaking notes: the newest files first, each
     * `## [HH:mm:ss] 표현 · <phrase>` section turned into `· <phrase> → <더 자연스러운 표현>`.
     */
    private fun speakingLines(context: Context, limit: Int): List<String> {
        val store = W630DocumentStore(context)
        val files = runCatching { store.files(W630Folder.MEMOS) }
            .getOrDefault(emptyList())
            .filter { it.name.endsWith(".md") }
            .sortedByDescending { it.modifiedMs }
            .filter { file ->
                // The speaking notes carry their own folder name in the path label.
                file.pathLabel.contains(SpeakingNoteDocument.NOTES_FOLDER.substringAfterLast('/'))
            }
            .take(2)
        val out = mutableListOf<String>()
        for (file in files) {
            val text = runCatching { store.readTextIn(SpeakingNoteDocument.NOTES_FOLDER, file.name) }
                .getOrNull()
                ?: continue
            val sections = text.split("\n## [").drop(1)
            sections.reversed().forEach { section ->
                if (out.size >= limit) return@forEach
                val heading = section.lineSequence().firstOrNull().orEmpty()
                val phrase = heading.substringAfter("·", "").trim().take(40)
                val better = section.lineSequence()
                    .firstOrNull { it.startsWith("**더 자연스러운 표현**:") }
                    ?.substringAfter("**:")
                    ?.trim()
                    ?.take(60)
                    .orEmpty()
                if (phrase.isNotBlank()) {
                    out += "· $phrase" + (if (better.isBlank()) "" else " → $better")
                }
            }
            if (out.size >= limit) break
        }
        return out.take(limit)
    }

    /** `📻 5분 복습 라디오`, for the status line while the digest is being gathered. */
    const val PREPARING: String = "📻 5분 복습 라디오: 오늘 복습할 기록을 모으는 중…"

    /** The status line once the radio starts. */
    fun readyLine(items: Int): String = if (items <= 0) {
        "📻 복습할 기록이 아직 없습니다 · 오늘 배운 것을 말로 정리해 봅시다"
    } else {
        "📻 5분 복습 라디오 · ${String.format(Locale.KOREA, "%,d", items)}건으로 시작합니다"
    }
}
