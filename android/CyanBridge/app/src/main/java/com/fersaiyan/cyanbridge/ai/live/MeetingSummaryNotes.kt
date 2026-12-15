package com.fersaiyan.cyanbridge.ai.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 📝 회의·칠판 요약 (P19, 2026-12-15) — what the wearer points the camera at (a meeting table, a
 * whiteboard, a printed agenda, a lecture slide) becomes a structured note the moment they ask for
 * it: 핵심 안건 · 결정사항 · 할 일(Action Items). The Markdown is the record; a plain-text twin is what
 * the share sheet hands to 삼성 노트 / 카카오톡 / 클립보드, because a messenger shows `###` and `**`
 * literally.
 *
 * The file layout follows the other W630 notes: one file per day under
 * `Documents/W630_Memos/MeetingNotes/<YYYY-MM-DD>.md`, each summary appended under a `## [HH:mm:ss]`
 * heading, with the camera snapshot of that moment beside it (`meeting_<날짜_시각>.jpg`) as an
 * Obsidian embed.
 */
enum class MeetingKind(val id: String, val label: String) {
    MEETING("회의", "회의"),
    WHITEBOARD("칠판", "칠판·보드"),
    LECTURE("강의", "강의"),
    DOCUMENT("문서", "문서·메모"),
    ;

    companion object {
        /** A tool argument or what the model wrote (`whiteboard`, `보드`, `회의록`). */
        fun fromId(raw: String?): MeetingKind {
            val text = raw?.trim().orEmpty()
            val upper = text.uppercase()
            values().firstOrNull { it.id == upper }?.let { return it }
            // The tool's enum sends Korean ids; an English name from an older prompt still lands right.
            values().firstOrNull { it.name == upper }?.let { return it }
            return when {
                text.contains("칠판") || text.contains("보드") || text.contains("화이트") -> WHITEBOARD
                text.contains("강의") || text.contains("수업") || text.contains("세미나") -> LECTURE
                text.contains("문서") || text.contains("메모") || text.contains("자료") -> DOCUMENT
                else -> MEETING
            }
        }
    }
}

/** Everything one summary holds, before it is written as Markdown or plain text. */
data class MeetingSummaryBody(
    val kind: MeetingKind = MeetingKind.MEETING,
    val title: String = "",
    val summary: String = "",
    val agenda: List<String> = emptyList(),
    val decisions: List<String> = emptyList(),
    val actionItems: List<String> = emptyList(),
    val followUps: List<String> = emptyList(),
    val participants: String = "",
)

/**
 * The note format, kept pure so the Markdown, the same-day append and the shared text can be tested
 * without Android.
 */
object MeetingSummaryDocument {
    /** Sub-folder of the memo folder that holds the meeting notes. */
    const val NOTES_FOLDER = "W630_Memos/MeetingNotes"

    const val FALLBACK_TITLE = "회의 요약"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    private const val MAX_HEADING_CHARS = 60

    fun date(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun time(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun stamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** `2026-12-15.md`: one meeting-note file per day. */
    fun fileName(date: String): String = "$date.md"

    /** `meeting_20261215_143200.jpg`: the frame the summary was read from. */
    fun imageFileName(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "meeting_${stamp(atMs, zone)}.jpg"

    /** The head of a new day's note; nothing is written before the first summary. */
    fun header(date: String): String = buildString {
        appendLine("---")
        appendLine("title: \"${date} 회의 요약 노트\"")
        appendLine("date: \"$date\"")
        appendLine("source: \"W630 AI 비서관 (Gemini Live)\"")
        appendLine("---")
        appendLine()
        appendLine("# 📝 $date 회의 요약 노트")
        appendLine()
        appendLine("_카메라로 비춘 회의·칠판·문서를 핵심 안건·결정사항·할 일로 정리해 이어 붙입니다._")
        appendLine()
    }

    /** One summary as the day note holds it: heading, summary, agenda, decisions, action items. */
    fun section(
        body: MeetingSummaryBody,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        imageFileName: String? = null,
    ): String = buildString {
        val title = heading(body.title)
        appendLine("## [${time(atMs, zone)}] $title")
        appendLine()
        val meta = buildList {
            add("**종류**: ${body.kind.label}")
            body.participants.trim().takeIf { it.isNotEmpty() }?.let { add("**참석**: $it") }
        }
        appendLine(meta.joinToString(" · "))
        appendLine()
        body.summary.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine("### 한 줄 요약")
            appendLine(it)
            appendLine()
        }
        appendList("### 핵심 안건", body.agenda, bullet = "- ")
        appendList("### 결정사항", body.decisions, bullet = "- ")
        appendList("### 할 일 (Action Items)", body.actionItems, bullet = "- [ ] ")
        appendList("### 후속·비고", body.followUps, bullet = "- ")
        imageFileName?.takeIf { it.isNotBlank() }?.let {
            appendLine("![[$it]]")
            appendLine()
        }
    }

    /**
     * The same summary as plain text, for the Android share sheet: 삼성 노트, 카카오톡, 문자, 클립보드
     * all show it as it is, without Markdown marks.
     */
    fun plainText(
        body: MeetingSummaryBody,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        location: String? = null,
    ): String = buildString {
        appendLine("📝 ${heading(body.title)}")
        val meta = buildList {
            add("${date(atMs, zone)} ${time(atMs, zone)}")
            add(body.kind.label)
            body.participants.trim().takeIf { it.isNotEmpty() }?.let { add("참석 $it") }
            location?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        appendLine(meta.joinToString(" · "))
        appendLine()
        body.summary.trim().takeIf { it.isNotEmpty() }?.let {
            appendLine(it)
            appendLine()
        }
        appendPlain("■ 핵심 안건", body.agenda, bullet = "• ")
        appendPlain("■ 결정사항", body.decisions, bullet = "• ")
        appendPlain("■ 할 일", body.actionItems, bullet = "□ ")
        appendPlain("■ 후속·비고", body.followUps, bullet = "• ")
        appendLine("— W630 AI 비서관이 정리했습니다.")
    }

    /** The first line of the title, trimmed to a heading's length. */
    fun heading(raw: String): String {
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: FALLBACK_TITLE
        return line.take(MAX_HEADING_CHARS)
    }

    private fun StringBuilder.appendList(heading: String, items: List<String>, bullet: String) {
        val clean = items.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        appendLine(heading)
        clean.forEach { appendLine("$bullet$it") }
        appendLine()
    }

    private fun StringBuilder.appendPlain(heading: String, items: List<String>, bullet: String) {
        val clean = items.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        appendLine(heading)
        clean.forEach { appendLine("$bullet$it") }
        appendLine()
    }
}

/** Writes one `save_meeting_summary` call into `Documents/W630_Memos/MeetingNotes`. */
class MeetingSummarySaver(private val context: Context) {
    data class Saved(
        val markdownPath: String,
        val title: String,
        val date: String,
        val imageName: String?,
        val markdown: String,
        val plainText: String,
    )

    suspend fun save(
        body: MeetingSummaryBody,
        atMs: Long = System.currentTimeMillis(),
    ): Saved = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val zone = ZoneId.systemDefault()
        val store = W630DocumentStore(appContext)
        val imageName = attachFrame(store, atMs, zone)
        val date = MeetingSummaryDocument.date(atMs, zone)
        val fileName = MeetingSummaryDocument.fileName(date)
        val existing = store.readTextIn(MeetingSummaryDocument.NOTES_FOLDER, fileName)
            ?: MeetingSummaryDocument.header(date)
        val section = MeetingSummaryDocument.section(body, atMs, zone, imageName)
        val markdown = existing.trimEnd() + "\n\n" + section
        val path = store.replaceIn(
            folder = MeetingSummaryDocument.NOTES_FOLDER,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        Log.i(TAG, "Meeting summary saved image=${imageName != null} path=$path")
        Saved(
            markdownPath = path,
            title = MeetingSummaryDocument.heading(body.title),
            date = date,
            imageName = imageName,
            markdown = section.trim(),
            plainText = MeetingSummaryDocument.plainText(body, atMs, zone, AssistantLocation.snapshot(appContext)),
        )
    }

    /** The newest camera frame, when it is recent enough to be what the user showed. */
    private fun attachFrame(store: W630DocumentStore, atMs: Long, zone: ZoneId): String? {
        val frame = GeminiLiveFrameArchive.shared.latest() ?: return null
        if (atMs - frame.capturedAtMs > FRAME_MAX_AGE_MS) return null
        val name = MeetingSummaryDocument.imageFileName(atMs, zone)
        return runCatching {
            store.write(
                folder = MeetingSummaryDocument.NOTES_FOLDER,
                displayName = name,
                mimeType = "image/jpeg",
                bytes = frame.jpeg,
            )
            name
        }.getOrElse { error ->
            Log.w(TAG, "Meeting frame could not be stored: ${error.javaClass.simpleName}")
            null
        }
    }

    private companion object {
        const val TAG = "MeetingSummarySaver"
        const val FRAME_MAX_AGE_MS = 20_000L
    }
}

/** What the Live screen's 📝 회의 요약 panel shows: the summary just saved, ready to send. */
data class MeetingSummaryUi(
    val title: String = "",
    val kind: MeetingKind = MeetingKind.MEETING,
    val path: String = "",
    val markdown: String = "",
    val plainText: String = "",
    val atMs: Long = 0L,
    val saved: Boolean = false,
) {
    val ready: Boolean get() = saved && plainText.isNotBlank()

    /** `📝 주간 회의`, or the hint the panel shows before the first summary. */
    val badge: String get() = if (ready) "📝 ${title.ifBlank { MeetingSummaryDocument.FALLBACK_TITLE }}" else "📝 회의 요약 · 대기"
}

/**
 * The last meeting summary of this process, so the Live screen can offer 📤 공유 / 📋 복사 without
 * opening the memo folder. Not persisted: the Markdown file is the record.
 */
object MeetingSummaryState {
    private val _state = MutableStateFlow(MeetingSummaryUi())
    val state: StateFlow<MeetingSummaryUi> = _state.asStateFlow()

    fun onSaved(ui: MeetingSummaryUi) {
        _state.value = ui.copy(saved = true)
    }

    fun clear() {
        _state.value = MeetingSummaryUi()
    }
}

/**
 * One-tap sending of a note: the Android share sheet (`ACTION_SEND`, `text/plain`) where 삼성 노트,
 * 카카오톡, 문자 and every other app that takes text appears, and the clipboard for pasting
 * anywhere. Nothing is sent automatically — the sheet is the user's choice.
 */
object W630NoteShare {

    /** Opens the share sheet with [text] as plain text; false when no sheet could be shown. */
    fun shareText(context: Context, subject: String, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, clean)
        }
        return launchChooser(context, Intent.createChooser(send, subject.ifBlank { "공유" }))
    }

    /** Puts [text] on the clipboard (a plain-text clip), so it can be pasted into any app. */
    fun copyText(context: Context, text: String): Boolean = runCatching {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText("W630 메모", clean))
        true
    }.getOrDefault(false)

    /**
     * Reads a stored memo and shares its text — what the in-app memo viewer's `📤 텍스트 공유` does.
     * The file itself can still be sent with the existing `공유` (a file attachment).
     */
    fun shareNoteFile(context: Context, store: W630DocumentStore, file: W630File): Boolean {
        val text = runCatching { store.readText(file) }.getOrNull().orEmpty()
        val subject = file.name.substringBeforeLast('.').ifBlank { file.name }
        return shareText(context, subject, text)
    }

    private fun launchChooser(context: Context, chooser: Intent): Boolean = runCatching {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}
