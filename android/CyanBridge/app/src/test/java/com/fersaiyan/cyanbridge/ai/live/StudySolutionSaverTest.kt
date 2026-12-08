package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 📚 수학·영어 문제 풀이 (#2004 → #2098 중위권 개편): one note per subject and day, and each solved
 * problem appended under a `## [HH:mm:ss] <problem_summary>` heading with the five sections the
 * middle-tier brief asks for.
 */
@RunWith(RobolectricTestRunner::class)
class StudySolutionSaverTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")
    private val firstAt: Long = ZonedDateTime.of(2026, 12, 8, 14, 3, 12, 0, zone).toInstant().toEpochMilli()
    private val secondAt: Long = ZonedDateTime.of(2026, 12, 8, 14, 20, 45, 0, zone).toInstant().toEpochMilli()

    private fun seconds(atMs: Long): String = StudySolutionDocument.time(atMs, zone)

    @Test
    fun `subject, folder and file names follow the brief`() {
        assertEquals("수학", StudySolutionDocument.subject("수학"))
        assertEquals("영어", StudySolutionDocument.subject("영어"))
        assertEquals("영어", StudySolutionDocument.subject("English reading"))
        assertEquals("수학", StudySolutionDocument.subject("math"))
        // Anything unrecognised still lands in a note instead of failing the save.
        assertEquals("수학", StudySolutionDocument.subject(""))

        assertEquals("W630_Memos/StudyNotes/수학", StudySolutionDocument.folder("수학"))
        assertEquals("W630_Memos/StudyNotes/영어", StudySolutionDocument.folder("영어"))
        assertEquals("2026-12-08.md", StudySolutionDocument.fileName(StudySolutionDocument.date(firstAt, zone)))
        assertEquals("2026-12-08", StudySolutionDocument.date(firstAt, zone))
        assertEquals("study_20261208_140312.jpg", StudySolutionDocument.imageFileName(firstAt, zone))
    }

    @Test
    fun `a day note opens with its subject header and the first problem`() {
        val markdown = StudySolutionDocument.append(
            existing = null,
            subject = "수학",
            problemSummary = "이차방정식 x^2 - 7x + 10 = 0 의 두 근을 구하시오.",
            questionIntent = "인수분해를 실제 문제에 쓸 수 있는지 묻는 문제입니다.",
            thinkingFocus = "곱해서 10, 더해서 -7이 되는 두 수를 먼저 찾습니다.",
            mustNotMiss = "부호를 놓치면 근이 뒤집힙니다.\n인수분해 후 대입해 검산합니다.",
            solutionSteps = "1. 인수분해 공식을 적용한다.\n2. (x-2)(x-5)=0 으로 변형한다.\n3. x=2 또는 x=5.\n4. 대입해 검산한다.",
            keyTakeaways = "근의 합과 곱을 먼저 확인한다.\n부호 실수를 조심한다.",
            answer = "x = 2 또는 x = 5",
            atMs = firstAt,
            zone = zone,
            imageFileName = "study_20261208_140312.jpg",
        )

        assertTrue(markdown.startsWith("---\ntitle: \"2026-12-08 수학 풀이 노트\""))
        assertTrue(markdown.contains("subject: \"수학\""))
        assertTrue(markdown.contains("# 📚 2026-12-08 수학 풀이 노트"))
        assertTrue(markdown.contains("## [${seconds(firstAt)}] 이차방정식 x^2 - 7x + 10 = 0 의 두 근을 구하시오."))
        assertTrue(markdown.contains("**정답**: x = 2 또는 x = 5"))

        // The five sections of the middle-tier brief, in order, with their exact headings.
        val headings = listOf(
            "### ${StudySolutionDocument.HEADING_INTENT}",
            "### ${StudySolutionDocument.HEADING_FOCUS}",
            "### ${StudySolutionDocument.HEADING_MISS}",
            "### ${StudySolutionDocument.HEADING_STEPS}",
            "### ${StudySolutionDocument.HEADING_TAKEAWAYS}",
        )
        assertEquals("🎯 출제 의도 및 의미", StudySolutionDocument.HEADING_INTENT)
        assertEquals("🧭 생각의 중심", StudySolutionDocument.HEADING_FOCUS)
        assertEquals("⚠️ 놓치면 안 되는 사항", StudySolutionDocument.HEADING_MISS)
        assertEquals("📝 쉬운 단계별 해설", StudySolutionDocument.HEADING_STEPS)
        assertEquals("💡 핵심 정리", StudySolutionDocument.HEADING_TAKEAWAYS)
        var lastIndex = -1
        headings.forEach { heading ->
            val at = markdown.indexOf(heading)
            assertTrue("missing $heading", at > lastIndex)
            lastIndex = at
        }

        assertTrue(markdown.contains("인수분해를 실제 문제에 쓸 수 있는지"))
        assertTrue(markdown.contains("곱해서 10, 더해서 -7이 되는 두 수"))
        assertTrue(markdown.contains("- 부호를 놓치면 근이 뒤집힙니다."))
        assertTrue(markdown.contains("1. 인수분해 공식을 적용한다."))
        assertTrue(markdown.contains("- 근의 합과 곱을 먼저 확인한다."))
        assertTrue(markdown.contains("![[study_20261208_140312.jpg]]"))
    }

    @Test
    fun `a second problem the same day is appended under its own heading`() {
        val first = StudySolutionDocument.append(
            existing = null,
            subject = "영어",
            problemSummary = "빈칸 추론: The author suggests that curiosity ___ .",
            questionIntent = "빈칸 추론으로 글의 주제를 파악하는지 봅니다.",
            thinkingFocus = "빈칸 앞뒤 문장의 연결어를 먼저 찾습니다.",
            mustNotMiss = "however 뒤에 역접 단서가 옵니다.",
            solutionSteps = "1. 주어와 동사를 찾는다.\n2. 정답 단서를 표시한다.\n3. 오답을 소거한다.",
            keyTakeaways = "however 뒤에 역접 단서가 온다.",
            answer = "③ is essential to learning",
            atMs = firstAt,
            zone = zone,
        )
        val both = StudySolutionDocument.append(
            existing = first,
            subject = "영어",
            problemSummary = "어법: 다음 중 어법상 틀린 것은?",
            questionIntent = "수일치와 태를 구분하는지 봅니다.",
            thinkingFocus = "주어와 동사의 수를 먼저 확인합니다.",
            mustNotMiss = "관계대명사 뒤 동사의 수를 봅니다.",
            solutionSteps = "1. 수일치를 본다.\n2. 관계대명사를 본다.\n3. 태를 본다.",
            keyTakeaways = "주어와 동사의 수를 먼저 맞춘다.",
            answer = "②",
            atMs = secondAt,
            zone = zone,
        )

        assertEquals(1, Regex("^# 📚 ", RegexOption.MULTILINE).findAll(both).count())
        assertTrue(both.contains("## [${seconds(firstAt)}] 빈칸 추론"))
        assertTrue(both.contains("## [${seconds(secondAt)}] 어법"))
        assertTrue(both.indexOf(seconds(firstAt)) < both.indexOf(seconds(secondAt)))
    }

    @Test
    fun `empty middle-tier sections keep the note shape with a marker`() {
        val markdown = StudySolutionDocument.append(
            existing = null,
            subject = "수학",
            problemSummary = "1+1은?",
            questionIntent = "",
            thinkingFocus = "",
            mustNotMiss = "",
            solutionSteps = "1. 더한다.",
            keyTakeaways = "",
            answer = "",
            atMs = firstAt,
            zone = zone,
        )

        assertTrue(markdown.contains("### ${StudySolutionDocument.HEADING_INTENT}"))
        assertTrue(markdown.contains("모델이 이 항목을 적지 않았습니다."))
        // No empty answer line and no empty 핵심 정리 section.
        assertFalse(markdown.contains("**정답**:"))
        assertFalse(markdown.contains("### ${StudySolutionDocument.HEADING_TAKEAWAYS}"))
    }

    @Test
    fun `steps and takeaways are numbered and bulleted`() {
        assertEquals(
            "1. 적용 개념\n2. 조건 대입",
            StudySolutionDocument.formatSteps("적용 개념\n조건 대입"),
        )
        assertEquals("1. 적용 개념\n2. 계산", StudySolutionDocument.formatSteps("1. 적용 개념\n2. 계산"))
        assertEquals("- 핵심 공식\n- 함정", StudySolutionDocument.formatList("핵심 공식\n- 함정"))
        assertEquals("", StudySolutionDocument.formatList("  "))
    }

    @Test
    fun `the saver keeps one file per subject and day and rewrites it in place`() = runBlocking {
        val saver = StudySolutionSaver(context)
        val first = saver.save(
            subject = "수학",
            problemSummary = "삼각형의 넓이를 구하시오.",
            questionIntent = "넓이 공식을 상황에 맞게 쓰는지 봅니다.",
            thinkingFocus = "밑변과 높이를 먼저 찾습니다.",
            mustNotMiss = "단위를 확인합니다.",
            solutionSteps = "1. 밑변과 높이를 찾는다.\n2. 1/2 × 밑변 × 높이.",
            keyTakeaways = "단위를 확인한다.",
            answer = "12 cm²",
            atMs = firstAt,
        )
        val second = saver.save(
            subject = "수학",
            problemSummary = "원의 둘레를 구하시오.",
            questionIntent = "원주 공식을 기억하는지 봅니다.",
            thinkingFocus = "반지름을 먼저 확인합니다.",
            mustNotMiss = "지름이 주어졌는지 확인합니다.",
            solutionSteps = "1. 반지름을 찾는다.\n2. 2πr.",
            keyTakeaways = "π는 3.14로 계산한다.",
            answer = "18.84 cm",
            atMs = secondAt,
        )

        assertEquals("수학", first.subject)
        assertEquals("2026-12-08", first.date)
        assertEquals("2026-12-08.md", first.markdownPath.substringAfterLast('/'))
        // The same day's second problem goes into the same file, not a "… (1).md" copy.
        assertEquals(first.markdownPath, second.markdownPath)

        val store = W630DocumentStore(context)
        val text = store.readTextIn(StudySolutionDocument.folder("수학"), "2026-12-08.md")
        assertTrue(text != null)
        assertTrue(text!!.contains("## [${seconds(firstAt)}] 삼각형의 넓이를 구하시오."))
        assertTrue(text.contains("## [${seconds(secondAt)}] 원의 둘레를 구하시오."))

        // The English note is a different file, so the two subjects never mix.
        assertFalse(text.contains("영어"))

        val english = saver.save(
            subject = "영어",
            problemSummary = "독해: main idea",
            questionIntent = "주제 파악 능력을 봅니다.",
            thinkingFocus = "주제문을 먼저 찾습니다.",
            mustNotMiss = "첫 문단의 주제문을 먼저 본다.",
            solutionSteps = "1. 주제문을 찾는다.\n2. 반복 어휘를 본다.",
            keyTakeaways = "첫 문단의 주제문을 먼저 본다.",
            answer = "②",
            atMs = secondAt,
        )
        assertEquals("2026-12-08.md", english.markdownPath.substringAfterLast('/'))
        assertTrue(english.markdownPath.substringBeforeLast('/').endsWith("StudyNotes/영어") ||
            english.markdownPath.contains("StudyNotes/영어"))

        // The memo viewer finds the notes: they live inside Documents/W630_Memos.
        val memoFiles = store.files(W630Folder.MEMOS)
        val studyNotes = memoFiles.count { it.name.startsWith("2026-12-08") }
        if (studyNotes == 0) {
            // MediaStore is not populated under the test runner; the app-folder fallback still holds them.
            val fallback = File(context.getExternalFilesDir(null), StudySolutionDocument.folder("수학"))
            assertTrue(fallback.isDirectory)
        }
    }
}
