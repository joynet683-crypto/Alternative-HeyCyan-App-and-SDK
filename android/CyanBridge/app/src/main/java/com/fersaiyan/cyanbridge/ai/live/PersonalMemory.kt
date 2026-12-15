package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import com.fersaiyan.cyanbridge.shared.prefs.PrefsFile
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 🧠 개인 기억 (Personal Intelligence, P19, 2026-12-15) — the notes this app already wrote (memos,
 * meeting summaries, study solutions, tutor corrections, interpreter summaries, lost-item records)
 * become something the assistant can answer from: "내가 아까 찍은 메모 뭐였지?", "지난 회의 결정사항
 * 알려줘".
 *
 * Two things reach the Live session:
 *
 * 1. a short digest of the newest records is sent once per session as a silent `[개인 기억]` turn —
 *    enough for the model to know what exists and how old it is, and
 * 2. the `search_my_notes` tool reads the actual files when the user asks about something specific.
 *
 * Everything stays on the phone: the digest and the search results are the only text that leaves,
 * and only through the user's own Gemini key while the toggle is on.
 */
private object PersonalMemoryPrefs : PrefsFile("w630_personal_memory") {
    /** 개인 기억: the digest turn and the `search_my_notes` tool. On unless the user turns it off. */
    val enabled = boolean("enabled", true)

    /** How many records the per-session digest lists. */
    val digestSize = int("digest_size", 8)

    /** How many search hits `search_my_notes` returns. */
    val maxSnippets = int("max_snippets", 5)
}

/** One stored note, as the memory index sees it. */
data class MemoryNote(
    val title: String,
    val category: String,
    val body: String,
    val dateLabel: String,
    val modifiedMs: Long,
    val pathLabel: String,
) {
    /** The one line the digest prints: `[회의] 사남면 개발 회의`. */
    val digestLine: String
        get() {
            val kind = category.ifBlank { "메모" }
            return if (title.isBlank()) "[$kind] $pathLabel" else "[$kind] $title"
        }
}

/** One search result: the note, the sentence that matched it and its score. */
data class MemoryHit(
    val note: MemoryNote,
    val excerpt: String,
    val score: Double,
)

/**
 * The note-memory index: which files exist, what they are about, and which one answers a question.
 * Reads the whole `W630_Memos` tree (its sub-folders included), newest first.
 */
object PersonalMemory {
    private const val TAG = "PersonalMemory"

    /** How many files are read into the index — the newest ones, which is what a person asks about. */
    private const val MAX_NOTES = 80

    /** The index is reused for this long, so several questions in one session read the disk once. */
    private const val CACHE_MS = 60_000L

    /** Nothing older than this is listed in a session digest. */
    private const val DIGEST_DAYS = 14

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    private data class Cache(val atMs: Long, val notes: List<MemoryNote>)

    @Volatile
    private var cache: Cache? = null

    fun isEnabled(context: Context): Boolean =
        runCatching { PersonalMemoryPrefs.enabled[context.applicationContext] }.getOrDefault(true)

    fun setEnabled(context: Context, enabled: Boolean) {
        runCatching { PersonalMemoryPrefs.enabled[context.applicationContext] = enabled }
        if (!enabled) clearCache()
    }

    fun digestSize(context: Context): Int =
        runCatching { PersonalMemoryPrefs.digestSize[context.applicationContext] }.getOrDefault(8)
            .coerceIn(3, 20)

    fun maxSnippets(context: Context): Int =
        runCatching { PersonalMemoryPrefs.maxSnippets[context.applicationContext] }.getOrDefault(5)
            .coerceIn(1, 10)

    fun clearCache() {
        cache = null
    }

    /**
     * The newest notes of the last [DIGEST_DAYS] days as a compact list — what the session is told
     * once. Empty when the memory is off or there is nothing to remember.
     */
    suspend fun digest(context: Context, nowMs: Long = System.currentTimeMillis()): String =
        withContext(Dispatchers.IO) {
            if (!isEnabled(context)) return@withContext ""
            val notes = notes(context).filter { nowMs - it.modifiedMs <= DIGEST_DAYS * DAY_MS }
            if (notes.isEmpty()) return@withContext ""
            val zone = ZoneId.systemDefault()
            val lines = notes.take(digestSize(context)).map { note ->
                val at = runCatching { TIME.format(Instant.ofEpochMilli(note.modifiedMs).atZone(zone)) }
                    .getOrDefault("")
                val date = note.dateLabel.ifBlank { timeLabel(note.modifiedMs, zone) }
                "· $date $at ${note.digestLine}"
            }
            buildString {
                append("최근 ${notes.size}건 중 ${lines.size}건")
                notes.firstOrNull()?.category?.takeIf { it.isNotBlank() }?.let { append(" · 가장 최근 종류 $it") }
                append('\n')
                lines.forEach { appendLine(it) }
            }
        }

    /** Records that answer [query], best first. Empty when nothing matches or the memory is off. */
    suspend fun search(
        context: Context,
        query: String,
        limit: Int = maxSnippets(context),
    ): List<MemoryHit> = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext emptyList()
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        searchNotes(notes(context), clean, limit, System.currentTimeMillis())
    }

    /** How many notes the index holds, for the settings line. */
    suspend fun count(context: Context): Int = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) 0 else notes(context).size
    }

    /** The silent turn a session receives once it is set up: what the assistant may remember. */
    fun digestTurn(digest: String): String = buildString {
        append("[시스템 지시 · 🧠 개인 기억] 이 휴대전화에 저장된 사용자의 기록 일부입니다. 이 지시에는 답하지 마십시오.\n")
        append(digest.trim())
        append('\n')
        append("사용자가 \"내가 아까 찍은 메모\", \"지난 회의 결정사항\", \"저번에 정리한 오답\"처럼 자기 기록을 물으면 ")
        append("search_my_notes 도구로 실제 기록을 찾아 그 내용으로만 답하십시오. 기록에 없으면 지어내지 말고 ")
        append("\"기록에서 찾지 못했어요\"라고 한 문장으로 말하십시오.\n")
    }

    /** The rule line every assistant instruction carries (`AssistantPrompt.APP_TOOL_RULES`). */
    const val RULES: String =
        "[개인 기억 · search_my_notes]\n" +
            "- 사용자가 자기 기록을 물으면(\"내가 아까 찍은 메모 뭐였지\", \"지난 회의 결정사항 알려 줘\", " +
            "\"저번에 정리한 오답\", \"내가 어디 뒀다고 했지\") search_my_notes 도구로 저장된 메모·회의 요약·풀이 " +
            "노트·과외 노트·분실물 기록을 먼저 찾아보십시오.\n" +
            "- 답은 찾은 기록의 날짜와 내용에 근거해 1~2문장으로 하고, 기록에 없는 것은 지어내지 말고 " +
            "\"기록에서 찾지 못했어요\"라고 말하십시오.\n" +
            "- 묻지 않았는데 지난 기록을 먼저 꺼내 읽지 마십시오(대화가 산만해집니다)."

    /** Reads and caches the note index. Runs on IO; never touches the main thread's files. */
    private fun notes(context: Context): List<MemoryNote> {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        cache?.takeIf { now - it.atMs < CACHE_MS }?.let { return it.notes }
        synchronized(this) {
            cache?.takeIf { now - it.atMs < CACHE_MS }?.let { return it.notes }
            val built = runCatching { readNotes(appContext, now) }
                .onFailure { error -> Log.w(TAG, "Note index failed: ${error.javaClass.simpleName}") }
                .getOrDefault(emptyList())
            cache = Cache(now, built)
            return built
        }
    }

    private fun readNotes(context: Context, nowMs: Long): List<MemoryNote> {
        val store = W630DocumentStore(context)
        val files = store.files(W630Folder.MEMOS)
            .filter { it.name.endsWith(".md", ignoreCase = true) }
            .sortedByDescending { it.modifiedMs }
            .take(MAX_NOTES)
        return files.mapNotNull { file ->
            val text = runCatching { store.readText(file, MAX_NOTE_BYTES) }.getOrNull() ?: return@mapNotNull null
            MemoryNoteParser.parse(
                name = file.name,
                pathLabel = file.pathLabel,
                text = text,
                modifiedMs = file.modifiedMs.takeIf { it > 0L } ?: nowMs,
            )
        }
    }

    /** Scoring, kept apart so it can be tested without a phone. */
    internal fun searchNotes(
        notes: List<MemoryNote>,
        query: String,
        limit: Int,
        nowMs: Long,
    ): List<MemoryHit> {
        val tokens = MemoryQuery.tokens(query)
        if (tokens.isEmpty()) return notes.take(limit).map { note ->
            MemoryHit(note, MemoryNoteParser.excerpt(note.body, emptyList()), 0.0)
        }
        return notes.map { note ->
            val score = MemoryQuery.score(note, tokens, nowMs)
            MemoryHit(note, MemoryNoteParser.excerpt(note.body, tokens), score)
        }
            .filter { it.score > 0.0 }
            .sortedWith(compareByDescending<MemoryHit> { it.score }.thenByDescending { it.note.modifiedMs })
            .take(limit.coerceIn(1, 10))
    }

    private fun timeLabel(atMs: Long, zone: ZoneId): String =
        runCatching { DATE.format(Instant.ofEpochMilli(atMs).atZone(zone)) }.getOrDefault("")

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val MAX_NOTE_BYTES = 64 * 1024
}

/** Turns one stored `.md` file into a [MemoryNote]: title and category from its front matter. */
object MemoryNoteParser {

    /** The body without the YAML front matter and the BOM. */
    fun body(text: String): String {
        val clean = text.removePrefix("\uFEFF").replace("\r\n", "\n")
        if (!clean.startsWith("---")) return clean.trim()
        val end = clean.indexOf("\n---", startIndex = 3)
        if (end < 0) return clean.trim()
        val after = clean.indexOf('\n', startIndex = end + 4)
        return if (after < 0) "" else clean.substring(after + 1).trim()
    }

    /** `title:` from the front matter, else the first `# ` heading, else blank. */
    fun title(text: String): String {
        frontMatterValue(text, "title")?.takeIf { it.isNotBlank() }?.let { return it }
        return text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")
            ?.trim()
            .orEmpty()
    }

    fun category(text: String): String {
        frontMatterValue(text, "category")?.takeIf { it.isNotBlank() }?.let { return it }
        val body = body(text)
        return when {
            body.contains("## 핵심 안건") || body.contains("## 결정사항") -> "회의"
            body.contains("## 출제 의도") || body.contains("## 쉬운 단계별 해설") -> "풀이"
            body.contains("## 오답") || body.contains("mistake") -> "과외"
            else -> "메모"
        }
    }

    fun parse(name: String, pathLabel: String, text: String, modifiedMs: Long): MemoryNote? {
        val body = body(text)
        if (body.isBlank()) return null
        val title = title(text).ifBlank { name.substringBeforeLast('.').ifBlank { name } }
        return MemoryNote(
            title = title.take(80),
            category = category(text),
            body = body,
            dateLabel = frontMatterValue(text, "date")?.takeIf { it.isNotBlank() }
                ?: frontMatterValue(text, "created")?.take(10).orEmpty(),
            modifiedMs = modifiedMs,
            pathLabel = pathLabel,
        )
    }

    private fun frontMatterValue(text: String, key: String): String? {
        val clean = text.removePrefix("\uFEFF").replace("\r\n", "\n")
        if (!clean.startsWith("---")) return null
        val end = clean.indexOf("\n---", startIndex = 3)
        if (end < 0) return null
        val head = clean.substring(3, end)
        head.lineSequence().forEach { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@forEach
            if (!line.substring(0, colon).trim().equals(key, ignoreCase = true)) return@forEach
            return line.substring(colon + 1).trim().trim('"', '\'').ifBlank { null }
        }
        return null
    }

    /** The sentence around the first matching token, at most [maxChars] long. */
    fun excerpt(body: String, tokens: List<String>, maxChars: Int = 220): String {
        val text = body.replace(Regex("\n{2,}"), "\n").trim()
        if (text.isEmpty()) return ""
        if (tokens.isEmpty()) return text.take(maxChars)
        val lower = text.lowercase()
        val at = tokens.mapNotNull { token -> lower.indexOf(token.lowercase()).takeIf { it >= 0 } }.minOrNull()
            ?: return text.take(maxChars)
        val start = (at - 60).coerceAtLeast(0)
        val end = (start + maxChars).coerceAtMost(text.length)
        return (if (start > 0) "…" else "") + text.substring(start, end).trim() + (if (end < text.length) "…" else "")
    }
}

/** Query tokenising and scoring for Korean and English notes. */
object MemoryQuery {
    /** Tokens that carry no subject on their own, so they never decide a match. */
    private val STOPWORDS = setOf(
        "내가", "나는", "내", "나", "아까", "방금", "조금", "좀", "그거", "그것", "이거", "저거", "뭐", "뭐지",
        "뭐였지", "뭐였더라", "무엇", "알려", "알려줘", "보여줘", "말해줘", "해줘", "줘", "있어", "있었지",
        "어디", "언제", "어떻게", "지난", "최근", "저번", "전에", "그때", "관련", "대해", "대한", "좀더",
        "the", "a", "an", "of", "and", "what", "did", "was", "my", "me", "about",
    )

    const val MAX_TOKENS = 8

    /** Meaningful words of [query], lower-cased, longest first so `결정사항` beats `결정`. */
    fun tokens(query: String): List<String> {
        val cleaned = query.lowercase()
            .replace(Regex("[\\p{Punct}·…“”‘’《》〈〉【】]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return emptyList()
        val words = cleaned.split(' ').map { it.trim() }.filter { it.length >= 2 && it !in STOPWORDS }
        return (words + words.mapNotNull { word -> koStem(word) })
            .distinct()
            .sortedByDescending { it.length }
            .take(MAX_TOKENS)
    }

    /** `결정사항을` → `결정사항`, `회의에서` → `회의`: drops the common Korean particles. */
    private fun koStem(word: String): String? {
        val suffixes = listOf("에서는", "에서", "에게", "으로", "로는", "까지", "부터", "보다", "처럼", "라고",
            "이라는", "라는", "이란", "란", "을", "를", "이", "가", "은", "는", "의", "에", "도", "와", "과", "로")
        val suffix = suffixes.firstOrNull { word.length - it.length >= 2 && word.endsWith(it) } ?: return null
        return word.dropLast(suffix.length)
    }

    /** Title matches count most, then body matches, and a newer note wins a tie. */
    fun score(note: MemoryNote, tokens: List<String>, nowMs: Long): Double {
        if (tokens.isEmpty()) return 0.0
        val title = note.title.lowercase()
        val category = note.category.lowercase()
        val body = note.body.lowercase()
        var score = 0.0
        tokens.forEach { token ->
            if (title.contains(token)) score += 6.0
            if (category.contains(token)) score += 2.0
            val hits = occurrences(body, token)
            if (hits > 0) score += minOf(hits, 5) * 1.5
        }
        if (score <= 0.0) return 0.0
        val age = nowMs - note.modifiedMs
        score += when {
            age < 0L -> 0.0
            age <= DAY_MS -> 3.0
            age <= 7 * DAY_MS -> 1.5
            age <= 30 * DAY_MS -> 0.5
            else -> 0.0
        }
        return score
    }

    /** How many times [token] appears in [text], capped so a long note cannot run away. */
    private fun occurrences(text: String, token: String): Int {
        if (token.isEmpty()) return 0
        var count = 0
        var from = 0
        while (count < 5) {
            val at = text.indexOf(token, from)
            if (at < 0) break
            count++
            from = at + token.length
        }
        return count
    }

    private const val DAY_MS = 24L * 60L * 60L * 1000L
}
