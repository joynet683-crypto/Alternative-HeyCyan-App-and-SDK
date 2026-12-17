package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.util.Log
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 📄 시험지 통째 스캔 · 🧪 내 오답 미니 모의고사 (v5, 2026-12-17) — 성종님 요청: "시험지·문제집 전체 페이지를
 * 찍으면 틀린 문제·체크된 문제만 추려 오답 노트에 쌓아 두고, 쌓인 내 오답들로만 5문항 실전 미니 모의고사를
 * 문제 + 정답/해설을 나눠 PDF로 만들기".
 *
 * Three pieces:
 *
 * 1. [ExamScanDocument] — the Markdown of one scanned page: `Documents/W630_Memos/ExamNotes/<날짜>.md`,
 *    a `## [HH:mm:ss] 📄 <과목> · <제목>` section listing only the wrong/checked problems.
 * 2. [ExamScanSaver] — writes that Markdown **and** adds every problem to the existing 🎓 과외 노트
 *    ([TutorNotebookStore], kind `오답코칭`), so the +3/+7/+14일 review clock, the notebook screen and the
 *    📻 5분 복습 라디오 all use the same wrong answers.
 * 3. [ExamMock] — draws 5 questions from those accumulated wrong answers (문제 먼저, 정답·해설은 뒤) with
 *    Android's own [PdfDocument] and saves the PDF to `Documents/W630_Memos/ExamMocks/` for viewing or
 *    sharing. No new permission: MediaStore/Documents the app already writes to, and a FileProvider
 *    attachment for the share sheet.
 *
 * The mode side is the existing 🎓 과외 (`TUTOR_COACH`) with an `[EXAM_SCAN]` request, so the exam page is
 * read with the same camera frames the tutor already uses.
 */
object ExamScanDocument {
    /** The sub-folder of the memo folder the scanned pages keep. */
    const val FOLDER = "W630_Memos/ExamNotes"

    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun date(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DATE.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun time(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun fileName(date: String): String = "$date.md"

    fun header(date: String): String = buildString {
        appendLine("---")
        appendLine("title: \"$date 시험 오답 스캔\"")
        appendLine("date: \"$date\"")
        appendLine("source: \"제미나이 포켓 (Gemini Live) · 📄 시험지 오답 스캔\"")
        appendLine("---")
        appendLine()
        appendLine("# 📄 $date 시험 오답 스캔")
        appendLine()
        appendLine("_시험지·문제집에서 틀렸거나 체크된 문제만 추려 기록합니다._")
        appendLine()
    }

    /** `## [HH:mm:ss] 📄 <과목> · <제목>` */
    fun heading(subject: String, title: String, atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val cleanSubject = subject.trim().ifBlank { "시험" }
        val cleanTitle = title.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            .ifBlank { "오답 스캔" }.take(50)
        return "## [${time(atMs, zone)}] 📄 $cleanSubject · $cleanTitle"
    }

    /** One scanned page: the wrong problems, each with my answer, the right answer, why and a short solve. */
    fun section(
        subject: String,
        title: String,
        problems: List<ExamProblem>,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = buildString {
        appendLine(heading(subject, title, atMs, zone))
        appendLine()
        if (problems.isEmpty()) {
            appendLine("_틀린 문제를 찾지 못했습니다. 화면이 흐렸거나 표시가 없었습니다._")
            appendLine()
        }
        appendLine("**틀린 문제**: ${problems.joinToString(", ") { "${it.number}번" }}")
        appendLine()
        problems.forEach { problem ->
            appendLine("### ${problem.number}번 — ${problem.summary.trim().ifBlank { "요약 없음" }}")
            appendLine()
            if (problem.myAnswer.isNotBlank()) appendLine("- **내 답**: ${problem.myAnswer.trim()}")
            if (problem.answer.isNotBlank()) appendLine("- **정답**: ${problem.answer.trim()}")
            if (problem.reason.isNotBlank()) appendLine("- **오답 원인**: ${problem.reason.trim()}")
            if (problem.unit.isNotBlank()) appendLine("- **단원**: ${problem.unit.trim()}")
            if (problem.solution.isNotBlank()) {
                appendLine()
                appendLine(problem.solution.trim())
            }
            appendLine()
        }
        appendLine("<sub>📄 $subject · ${date(atMs, zone)} ${time(atMs, zone)} · 제미나이 포켓</sub>")
        appendLine()
    }

    fun append(
        existing: String?,
        subject: String,
        title: String,
        problems: List<ExamProblem>,
        atMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val one = section(subject, title, problems, atMs, zone)
        val before = existing?.trim()?.takeIf { it.isNotEmpty() }
        return if (before == null) header(date(atMs, zone)) + one else before + "\n\n" + one
    }
}

/** One wrong problem read from a scanned test page. */
data class ExamProblem(
    /** `3` or `3-1` — the number printed on the page. */
    val number: String,
    /** One line of what the problem asks, in the student's language. */
    val summary: String,
    val myAnswer: String = "",
    val answer: String = "",
    /** One of [TutorNotebook.MISTAKE_TAGS], when the model can tell. */
    val reason: String = "",
    /** Two or three lines of how to solve it again. */
    val solution: String = "",
    val unit: String = "",
)

/**
 * Writes one `save_exam_scan` call: the page's Markdown plus one 🎓 과외 노트 record per wrong problem,
 * so the accumulator the mock exam and the review radio read is the same notebook the user already
 * knows.
 */
class ExamScanSaver(private val context: Context) {
    data class Saved(
        val markdownPath: String,
        val subject: String,
        val date: String,
        val problems: Int,
    )

    suspend fun save(
        subject: String,
        title: String,
        problems: List<ExamProblem>,
        atMs: Long = System.currentTimeMillis(),
    ): Saved = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val store = W630DocumentStore(appContext)
        val zone = ZoneId.systemDefault()
        val cleanSubject = subject.trim().ifBlank { "시험" }
        val date = ExamScanDocument.date(atMs, zone)
        val fileName = ExamScanDocument.fileName(date)
        val folder = ExamScanDocument.FOLDER
        val existing = store.readTextIn(folder, fileName)
        val markdown = ExamScanDocument.append(
            existing = existing,
            subject = cleanSubject,
            title = title,
            problems = problems,
            atMs = atMs,
            zone = zone,
        )
        val path = store.replaceIn(
            folder = folder,
            displayName = fileName,
            mimeType = "text/markdown",
            bytes = markdown.toByteArray(Charsets.UTF_8),
        )
        // The same problems join the tutor notebook, which is what the review clock, the notebook
        // screen and the mock exam's 5 questions are drawn from.
        val notebook = TutorNotebookStore(appContext)
        problems.forEach { problem ->
            notebook.add(
                TutorRecord(
                    id = "exam-${ExamScanDocument.time(atMs, zone)}-${problem.number}-$cleanSubject",
                    subject = cleanSubject,
                    kind = TutorNoteDocument.KIND_CORRECTION,
                    term = "시험 ${problem.number}번 · ${problem.summary.trim().take(40)}",
                    content = problem.solution.trim().ifBlank { problem.summary.trim() },
                    answer = problem.answer.trim().ifBlank { problem.myAnswer.trim() },
                    mistakeTag = problem.reason.trim(),
                    unit = problem.unit.trim(),
                    createdAtMs = atMs,
                    date = date,
                ),
            )
        }
        Log.i(TAG, "Exam scan saved subject=$cleanSubject problems=${problems.size} path=$path")
        Saved(markdownPath = path, subject = cleanSubject, date = date, problems = problems.size)
    }

    private companion object {
        const val TAG = "ExamScanSaver"
    }
}

/** One question of the generated mini mock exam; [answer] and [solution] are printed on the answer page. */
data class MockQuestion(
    val number: Int,
    val subject: String,
    val prompt: String,
    val answer: String,
    val solution: String,
)

/** The PDF just written: the public Documents copy and the cache copy the share sheet attaches. */
data class MockPdf(
    val title: String,
    val fileName: String,
    val documentPath: String,
    val cachePath: String,
    val questions: Int,
    val bytes: Int,
)

/**
 * 🧪 내 오답 미니 모의고사: 5 questions built **only** from the accumulated wrong answers, laid out
 * with 문제 first and 정답·해설 after, and saved as a real PDF on the phone.
 */
object ExamMock {
    private const val TAG = "ExamMock"
    const val FOLDER = "W630_Memos/ExamMocks"
    const val QUESTION_COUNT = 5

    /** A4 at 72 dpi, which is what [PdfDocument] pages are measured in. */
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 44f

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    /**
     * The 5 questions: today's due reviews first, then the records that carry a mistake tag, then the
     * newest — de-duplicated by term so the same word is not asked twice.
     */
    suspend fun questions(
        context: Context,
        limit: Int = QUESTION_COUNT,
        nowMs: Long = System.currentTimeMillis(),
    ): List<MockQuestion> = withContext(Dispatchers.IO) {
        val records = runCatching { TutorNotebookStore(context.applicationContext).load(nowMs) }
            .getOrDefault(emptyList())
        val ranked = records.sortedWith(
            compareByDescending<TutorRecord> { it.isDue(nowMs) }
                .thenByDescending { it.mistakeTag.isNotBlank() }
                .thenByDescending { it.createdAtMs },
        )
        val seen = mutableSetOf<String>()
        val picked = ranked.filter { record ->
            val key = record.term.trim().lowercase()
            if (key.isBlank() || !seen.add(key)) return@filter false
            record.answer.isNotBlank() || record.meaning.isNotBlank() || record.content.isNotBlank()
        }.take(limit)
        picked.mapIndexed { index, record -> toQuestion(index + 1, record) }
    }

    /** One record as a question: a word to explain, a sentence to translate, or a problem to re-solve. */
    fun toQuestion(number: Int, record: TutorRecord): MockQuestion {
        val subject = record.subject.ifBlank { "오답" }
        val term = record.term.trim().ifBlank { record.content.trim().take(80) }
        val prompt = when (record.kind) {
            TutorNoteDocument.KIND_WORD ->
                "[$subject] 다음 단어의 뜻·품사와 문장 속 쓰임을 쓰시오.\n• $term"
            TutorNoteDocument.KIND_PHRASE ->
                "[$subject] 다음 문장을 우리말로 옮기고, 밑줄 친 핵심 구문을 짚으시오.\n• $term"
            else ->
                "[$subject] 다음 문제를 다시 풀고 답을 쓰시오.\n• $term"
        }
        val answer = record.answer.trim().ifBlank { record.meaning.trim() }
        return MockQuestion(
            number = number,
            subject = subject,
            prompt = prompt,
            answer = answer,
            solution = record.content.trim(),
        )
    }

    /** Draws the PDF and stores it: Documents copy for the phone, cache copy for the share sheet. */
    suspend fun writePdf(
        context: Context,
        questions: List<MockQuestion>,
        atMs: Long = System.currentTimeMillis(),
    ): MockPdf? = withContext(Dispatchers.IO) {
        if (questions.isEmpty()) return@withContext null
        val zone = ZoneId.systemDefault()
        val date = ExamScanDocument.date(atMs, zone)
        val stamp = STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))
        val title = "내 오답 ${questions.size}문항 미니 모의고사"
        val fileName = "mock_${stamp}.pdf"
        val bytes = runCatching { render(title, date, questions) }
            .onFailure { Log.w(TAG, "PDF render failed: ${it.javaClass.simpleName}") }
            .getOrNull() ?: return@withContext null

        val documentPath = runCatching {
            W630DocumentStore(context.applicationContext).write(
                folder = FOLDER,
                displayName = fileName,
                mimeType = "application/pdf",
                bytes = bytes,
            )
        }.getOrElse { error ->
            Log.w(TAG, "PDF could not be stored in Documents: ${error.javaClass.simpleName}")
            ""
        }
        val cacheDir = File(context.applicationContext.cacheDir, "exam_mocks").apply { mkdirs() }
        val cacheFile = File(cacheDir, fileName)
        runCatching { cacheFile.writeBytes(bytes) }
            .onFailure { Log.w(TAG, "PDF cache copy failed: ${it.javaClass.simpleName}") }
        Log.i(TAG, "Mock exam PDF $fileName (${bytes.size} bytes, ${questions.size} questions)")
        MockPdf(
            title = title,
            fileName = fileName,
            documentPath = documentPath,
            cachePath = cacheFile.absolutePath,
            questions = questions.size,
            bytes = bytes.size,
        )
    }

    /** The whole document: cover + questions, then a page break and the answer/해설 section. */
    private fun render(title: String, date: String, questions: List<MockQuestion>): ByteArray {
        val document = PdfDocument()
        val ink = Paint().apply { color = android.graphics.Color.BLACK; isAntiAlias = true }
        val muted = Paint().apply { color = android.graphics.Color.rgb(90, 90, 90); isAntiAlias = true }
        val textWidth = PAGE_WIDTH - MARGIN * 2

        var pageNumber = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
        var canvas = page.canvas
        var y = MARGIN + 18f

        fun newPage() {
            document.finishPage(page)
            pageNumber += 1
            page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            canvas = page.canvas
            y = MARGIN
        }

        fun line(text: String, size: Float, paint: Paint = ink, gap: Float = 4f) {
            paint.textSize = size
            wrap(text, paint, textWidth).forEach { row ->
                if (y > PAGE_HEIGHT - MARGIN) newPage()
                canvas.drawText(row, MARGIN, y, paint)
                y += size * 1.45f + gap
            }
        }

        line("🧪 $title", 20f)
        line("$date · 제미나이 포켓 🎓 과외 노트의 오답만 모아 만든 시험지", 10f, muted)
        y += 8f
        line("문제지는 ${questions.size}문항입니다. 먼저 문제지만 풀고, 뒤의 「정답·해설」로 채점하세요.", 11f, muted)
        y += 14f

        questions.forEach { question ->
            if (y > PAGE_HEIGHT - MARGIN - 90f) newPage()
            line("${question.number}. [${question.subject}]", 12f)
            line(question.prompt, 12f)
            line("답: ______________________________________________", 11f, muted)
            y += 10f
        }

        // 정답·해설은 항상 새 장에서 시작한다: 문제만 보고 풀 수 있게.
        newPage()
        line("정답 · 해설", 18f)
        line("먼저 스스로 답을 쓴 뒤에 읽어 보세요.", 10f, muted)
        y += 12f
        questions.forEach { question ->
            if (y > PAGE_HEIGHT - MARGIN - 70f) newPage()
            line("${question.number}. [${question.subject}]", 12f)
            line("정답: ${question.answer.ifBlank { "핵심 해설을 참고하세요" }}", 12f)
            if (question.solution.isNotBlank()) line("해설: ${question.solution}", 11f, muted)
            y += 10f
        }

        document.finishPage(page)
        val out = ByteArrayOutputStream()
        document.writeTo(out)
        document.close()
        return out.toByteArray()
    }

    /** Greedy character wrap — Hangul has no spaces at word ends to rely on, so measure every glyph. */
    private fun wrap(text: String, paint: Paint, width: Float): List<String> {
        val rows = mutableListOf<String>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd()
            if (line.isBlank()) {
                rows += ""
                return@forEach
            }
            var current = StringBuilder()
            line.forEach { ch ->
                val candidate = current.toString() + ch
                if (current.isNotEmpty() && paint.measureText(candidate) > width) {
                    rows += current.toString()
                    current = StringBuilder()
                }
                current.append(ch)
            }
            if (current.isNotEmpty()) rows += current.toString()
        }
        return rows
    }

    /**
     * Opens the worth-keeping copy: [open] true shows the PDF in the phone's viewer, false opens the
     * share sheet with the file attached (카카오톡·메일·드라이브 등).
     */
    fun share(context: Context, pdf: MockPdf, open: Boolean): Boolean {
        val file = File(pdf.cachePath)
        if (!file.exists()) return false
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return false
        val intent = if (open) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, pdf.title)
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val chooser = if (open) intent else Intent.createChooser(intent, pdf.fileName)
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    /** `🧪 내 오답 5문항 모의고사` — the button label on the Live screen and in the settings screen. */
    fun buttonLabel(count: Int = QUESTION_COUNT): String = "🧪 내 오답 ${count}문항 모의고사 PDF"

    /** `mock_20261217_081500.pdf · 익명` — what the toast says after writing. */
    fun savedLine(pdf: MockPdf): String = String.format(
        Locale.KOREA,
        "%s · %d문항 · %.0fKB · %s",
        pdf.fileName,
        pdf.questions,
        pdf.bytes / 1024.0,
        pdf.documentPath.ifBlank { "캐시" },
    )
}
