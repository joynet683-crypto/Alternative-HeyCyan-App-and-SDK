package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.fersaiyan.cyanbridge.ai.direct.DirectGeminiClient

/**
 * 🎓 고등학생 1:1 과외 (P18) — what the notebook does with the records after the lesson.
 *
 * Three follow-up materials, all built from the student's own saved notes and generated with the
 * personal Gemini API key through the ordinary REST `generateContent` path ([DirectGeminiClient]) —
 * never through a Live session, so it works hours after the Live screen is closed:
 *
 * 1. `📝 변형문제 5문항` — 내신 서술형/수학 동일유형 변형문제 5개 with hints and answers (each answer
 *    hidden behind the notebook's `[정답·해설 보기]` spoiler).
 * 2. `📖 3·7·14일 단어장` — the saved English words and phrases grouped into a 3일/7일/14일 memorisation
 *    sheet, so a word is met again exactly when the review clock says it is due.
 * 3. `📊 주간 학부모 리포트` — this week's study counts, the top 오답 원인 tags and next week's two
 *    fixes, written to be sent as it is (`[공유하기]` → 카카오톡·문자).
 *
 * The model is asked for a stable, line-based format (`[문항 1]`, `[단어]`, `[3일]`) and the parser
 * keeps the raw answer as a fallback, so a reply that drifts from the format is still shown rather
 * than lost.
 */
object TutorReportGenerator {

    /** How many recent records are handed to the model; more context costs tokens without helping. */
    private const val MAX_SOURCE_RECORDS = 14

    /** Characters of one record's explanation used as context. */
    private const val CONTENT_EXCERPT = 240

    data class VariantQuestion(
        val number: Int,
        val type: String,
        val question: String,
        val hint: String,
        val answer: String,
    )

    data class VariantSet(
        val questions: List<VariantQuestion>,
        val raw: String,
    )

    data class VocabItem(
        val section: String,
        val word: String,
        val meaning: String,
        val pronunciation: String,
        val example: String,
    )

    data class VocabSheet(
        val items: List<VocabItem>,
        val raw: String,
    )

    // ── 1) 📝 변형문제 5문항 ─────────────────────────────────────────────────────────────

    suspend fun variantQuestions(context: Context, records: List<TutorRecord>): Result<VariantSet> =
        withContext(Dispatchers.IO) {
            if (records.isEmpty()) {
                return@withContext Result.failure(IllegalStateException(NO_RECORDS))
            }
            val source = sourceLines(records)
            val prompt = buildString {
                appendLine("아래는 고등학생이 1:1 과외에서 저장한 오답·구문 기록입니다.")
                appendLine(source)
                appendLine()
                appendLine("이 기록들의 오답 원인과 단원을 바탕으로, 내신 서술형과 모의고사에 실제로 나올 변형문제 5문항을 만드세요.")
                appendLine("- 영어 기록이 있으면 어법·어휘·빈칸·순서·서술형(영작) 중 2~3문항, 수학 기록이 있으면 같은 유형의 숫자만 바꾼 문제 2~3문항으로 구성합니다.")
                appendLine("- 난이도는 고등학생 2~3등급, 한 문항은 3등급이 틀리기 쉬운 함정을 포함합니다.")
                appendLine("- 각 문항은 아래 형식만 사용하고, 다른 머리말·설명·번호 매기기는 쓰지 마세요.")
                appendLine()
                appendLine("[문항 1] 유형: 어법")
                appendLine("문제: (문제 지문 전체)")
                appendLine("힌트: (정답을 직접 말하지 않는 한 줄 힌트)")
                appendLine("정답: (정답과 짧은 해설)")
                appendLine()
                appendLine("[문항 2] …")
            }
            DirectGeminiClient.text(
                context = context,
                prompt = prompt.toString(),
                systemInstruction = "당신은 대한민국 고등학생 내신·모의고사 출제 경험이 많은 과외 선생님입니다. " +
                    "학생이 틀린 지점을 같은 유형으로 다시 만나게 하는 변형문제를 만듭니다.",
                maxOutputTokens = 2_400,
                temperature = 0.6,
            ).map { raw -> VariantSet(questions = parseVariants(raw), raw = raw) }
        }

    private fun parseVariants(raw: String): List<VariantQuestion> {
        val heading = Regex("\\[문항\\s*(\\d+)]")
        val matches = heading.findAll(raw).toList()
        if (matches.isEmpty()) return emptyList()
        return matches.mapIndexedNotNull { index, match ->
            val start = match.range.last + 1
            val end = matches.getOrNull(index + 1)?.range?.first ?: raw.length
            val block = raw.substring(start, end)
            val type = field(block, "유형")
            val question = field(block, "문제")
            if (question.isBlank()) return@mapIndexedNotNull null
            VariantQuestion(
                number = match.groupValues[1].toIntOrNull() ?: (index + 1),
                type = type,
                question = question,
                hint = field(block, "힌트"),
                answer = field(block, "정답"),
            )
        }
    }

    // ── 2) 📖 3·7·14일 단어장 ───────────────────────────────────────────────────────────

    suspend fun vocabularySheet(context: Context, records: List<TutorRecord>): Result<VocabSheet> =
        withContext(Dispatchers.IO) {
            val english = records.filter {
                it.subject == TutorNoteDocument.SUBJECT_ENGLISH &&
                    (it.kind == TutorNoteDocument.KIND_WORD || it.kind == TutorNoteDocument.KIND_PHRASE)
            }
            if (english.isEmpty()) {
                return@withContext Result.failure(IllegalStateException(NO_ENGLISH))
            }
            val prompt = buildString {
                appendLine("아래는 고등학생이 영어 과외에서 저장한 단어·구문 기록입니다.")
                appendLine(sourceLines(english, limit = 20))
                appendLine()
                appendLine("이 단어·구문을 3일·7일·14일 복습 주기에 맞춰 암기장으로 정리하세요.")
                appendLine("- [3일]에는 가장 자주 틀리거나 방금 저장된 것 3~5개, [7일]에는 3~5개, [14일]에는 나머지 2~4개를 둡니다.")
                appendLine("- 각 항목은 아래 형식만 사용하고 표나 머리말을 쓰지 마세요.")
                appendLine()
                appendLine("[3일]")
                appendLine("[단어] regard")
                appendLine("뜻: ~을 ~로 여기다 / 관심·존중")
                appendLine("발음: /rɪˈɡɑːrd/")
                appendLine("예문: She regards him as a mentor.")
                appendLine()
                appendLine("[7일]")
                appendLine("[단어] …")
            }
            DirectGeminiClient.text(
                context = context,
                prompt = prompt.toString(),
                systemInstruction = "당신은 고등학생 영어 단어·구문을 망각곡선(3일·7일·14일)에 맞춰 정리해 주는 과외 선생님입니다.",
                maxOutputTokens = 1_800,
                temperature = 0.45,
            ).map { raw -> VocabSheet(items = parseVocab(raw), raw = raw) }
        }

    private fun parseVocab(raw: String): List<VocabItem> {
        val sectionRegex = Regex("\\[(3일|7일|14일)]")
        val wordRegex = Regex("\\[단어]\\s*(.+)")
        val items = mutableListOf<VocabItem>()
        var section = "3일"
        var current: MutableMap<String, String>? = null
        var word = ""

        fun flush() {
            val map = current ?: return
            if (word.isBlank()) return
            items += VocabItem(
                section = section,
                word = word,
                meaning = map["뜻"].orEmpty(),
                pronunciation = map["발음"].orEmpty(),
                example = map["예문"].orEmpty(),
            )
        }

        raw.lines().forEach { line ->
            val text = line.trim()
            when {
                text.isEmpty() -> Unit
                sectionRegex.matches(text) -> {
                    flush()
                    section = sectionRegex.find(text)?.groupValues?.get(1) ?: section
                    current = null
                    word = ""
                }
                wordRegex.matches(text) -> {
                    flush()
                    word = wordRegex.find(text)?.groupValues?.get(1)?.trim().orEmpty()
                    current = mutableMapOf()
                }
                current != null -> {
                    val map = current ?: return@forEach
                    val key = text.substringBefore(':').trim()
                    if (key in listOf("뜻", "발음", "예문")) {
                        map[key] = text.substringAfter(':').trim()
                    }
                }
            }
        }
        flush()
        return items
    }

    // ── 3) 📊 주간 학부모 리포트 ────────────────────────────────────────────────────────

    /**
     * This week's numbers (7 days back from [nowMs]) plus the model's 5-minute report. The numbers
     * are computed here, not by the model, so a parent reads facts and only the coaching is written.
     */
    suspend fun weeklyReport(
        context: Context,
        records: List<TutorRecord>,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<String> = withContext(Dispatchers.IO) {
        val weekMs = 7L * 24L * 60L * 60L * 1000L
        val recent = records.filter { it.createdAtMs >= nowMs - weekMs }
        val due = records.count { it.isDue(nowMs) }
        val english = recent.count { it.subject == TutorNoteDocument.SUBJECT_ENGLISH }
        val math = recent.count { it.subject == TutorNoteDocument.SUBJECT_MATH }
        val topTags = recent.map { it.mistakeTag }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3)
        val topUnits = recent.map { it.unit }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3)
        val period = "${formatDay(nowMs - weekMs)} ~ ${formatDay(nowMs)}"

        val prompt = buildString {
            appendLine("고등학생 자녀의 1:1 과외 학습 기록을 학부모님께 보내는 주간 리포트로 정리하세요.")
            appendLine("기간: $period")
            appendLine("이번 주 저장된 학습 기록: ${recent.size}건 (영어 ${english}건, 수학 ${math}건)")
            appendLine("복습 예정: ${due}건")
            appendLine("주요 오답 원인: " + topTags.joinToString(", ") { "${it.key} ${it.value}건" }.ifBlank { "기록 없음" })
            appendLine("자주 나온 단원·유형: " + topUnits.joinToString(", ") { "${it.key} ${it.value}건" }.ifBlank { "기록 없음" })
            appendLine()
            appendLine("최근 기록:")
            appendLine(sourceLines(recent.sortedByDescending { it.createdAtMs }, limit = MAX_SOURCE_RECORDS))
            appendLine()
            appendLine("조건:")
            appendLine("- 5분 안에 읽는 분량(약 500~700자)으로, 존댓말로 씁니다.")
            appendLine("- 순서: ① 이번 주 요약 한 문단 ② 잘한 점 1~2가지 ③ 보완할 점 2가지 ④ 다음 주 과외 계획 ⑤ 학부모님께 한마디.")
            appendLine("- 숫자는 위에 주어진 값만 쓰고 새로 만들지 않습니다. 학생을 비교하거나 평가절하하는 표현은 쓰지 않습니다.")
            appendLine("- 제목 줄(‘주간 학습 리포트’)로 시작하고, 마크다운 표나 이모지는 쓰지 않습니다.")
            appendLine("- 기록이 적은 주에는 ‘기록이 적어 아쉽다’는 사실을 담백하게 쓰고, 격려로 마무리합니다.")
        }
        DirectGeminiClient.text(
            context = context,
            prompt = prompt.toString(),
            systemInstruction = "당신은 고등학생 자녀를 가르치는 1:1 과외 선생님이며, 학부모님께 사실에 근거해 담백하고 격려하는 " +
                "주간 리포트를 씁니다. 과장하거나 없는 성과를 만들지 않습니다.",
            maxOutputTokens = 1_400,
            temperature = 0.5,
        )
    }

    /** Shares a generated text through the phone's chooser (카카오톡·문자·메일 등). */
    fun share(context: Context, title: String, text: String): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, title))
        true
    }.getOrDefault(false)

    // ── shared ────────────────────────────────────────────────────────────────────────

    /** `- [영어/구문] regard (오답 원인: 어휘·구문 · 단원: 관계대명사) :: 뜻…` one record per line. */
    private fun sourceLines(records: List<TutorRecord>, limit: Int = MAX_SOURCE_RECORDS): String =
        records.sortedByDescending { it.createdAtMs }.take(limit).joinToString("\n") { record ->
            buildString {
                append("- [${record.subject}/${record.kind}] ")
                append(record.term.replace('\n', ' ').take(120))
                val tags = buildList {
                    if (record.mistakeTag.isNotBlank()) add("오답 원인: ${record.mistakeTag}")
                    if (record.unit.isNotBlank()) add("단원: ${record.unit}")
                }
                if (tags.isNotEmpty()) append(" (").append(tags.joinToString(" · ")).append(")")
                val body = record.meaning.ifBlank { record.content }
                if (body.isNotBlank()) {
                    append(" :: ")
                    append(body.replace('\n', ' ').take(CONTENT_EXCERPT))
                }
            }
        }.ifBlank { "- (기록 없음)" }

    /** The `키: 값` line of one variant block, keeping following lines that continue the value. */
    private fun field(block: String, name: String): String {
        val keys = listOf("유형", "문제", "힌트", "정답")
        val lines = block.lines()
        val start = lines.indexOfFirst { it.trim().startsWith("$name:") }
        if (start < 0) return ""
        val collected = mutableListOf<String>()
        collected += lines[start].trim().substringAfter(':').trim()
        var index = start + 1
        while (index < lines.size) {
            val line = lines[index].trim()
            if (keys.any { line.startsWith("$it:") }) break
            // A problem passage keeps its paragraph breaks; the other fields end at a blank line.
            if (line.isEmpty() && name != "문제") break
            collected += line
            index++
        }
        return collected.joinToString("\n").trim()
    }

    private fun formatDay(atMs: Long): String =
        SimpleDateFormat("M월 d일", Locale.getDefault()).format(Date(atMs))

    private const val NO_RECORDS = "저장된 과외 노트가 없습니다. Live의 🎓 과외에서 몇 개를 저장한 뒤 다시 시도해 주세요."
    private const val NO_ENGLISH = "저장된 영어 단어·구문 기록이 없습니다. 영어 단어를 하나 저장한 뒤 다시 시도해 주세요."
}
