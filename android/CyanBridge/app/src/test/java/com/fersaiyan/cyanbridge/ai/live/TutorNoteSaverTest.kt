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
 * 🎓 고등학생 1:1 과외 (P15): one note per subject and day, and each explained word, sentence or math
 * correction appended under a `## [HH:mm:ss] <kind> · <term>` heading.
 */
@RunWith(RobolectricTestRunner::class)
class TutorNoteSaverTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")
    private val firstAt: Long = ZonedDateTime.of(2026, 12, 9, 19, 30, 12, 0, zone).toInstant().toEpochMilli()
    private val secondAt: Long = ZonedDateTime.of(2026, 12, 9, 19, 52, 40, 0, zone).toInstant().toEpochMilli()

    private fun time(atMs: Long): String = TutorNoteDocument.time(atMs, zone)

    @Test
    fun `subject, kind, folder and file names follow the brief`() {
        assertEquals("영어", TutorNoteDocument.subject("영어"))
        assertEquals("수학", TutorNoteDocument.subject("수학"))
        assertEquals("영어", TutorNoteDocument.subject("English reading"))
        assertEquals("수학", TutorNoteDocument.subject("math"))
        // Anything unrecognised still lands in a note instead of failing the save.
        assertEquals("수학", TutorNoteDocument.subject(""))

        assertEquals("단어", TutorNoteDocument.kind("단어"))
        assertEquals("구문", TutorNoteDocument.kind("구문"))
        assertEquals("오답코칭", TutorNoteDocument.kind("오답코칭"))
        // A model writing its own wording still lands in the nearest kind.
        assertEquals("단어", TutorNoteDocument.kind("어휘 정리"))
        assertEquals("오답코칭", TutorNoteDocument.kind("풀이 첨삭"))

        assertEquals("W630_Memos/TutorNotes/영어", TutorNoteDocument.folder("영어"))
        assertEquals("W630_Memos/TutorNotes/수학", TutorNoteDocument.folder("수학"))
        assertEquals("2026-12-09", TutorNoteDocument.date(firstAt, zone))
        assertEquals("2026-12-09.md", TutorNoteDocument.fileName(TutorNoteDocument.date(firstAt, zone)))
        assertEquals("tutor_20261209_193012.jpg", TutorNoteDocument.imageFileName(firstAt, zone))
    }

    @Test
    fun `a word note opens with the day header and the meaning, pronunciation and body`() {
        val markdown = TutorNoteDocument.append(
            existing = null,
            subject = "영어",
            kind = "단어",
            term = "regard",
            content = "동사로 '~을 ~로 여기다', 명사로 '관심·존중'. regardless(관계없이)도 같이 기억해 두자.",
            pronunciation = "/rɪˈɡɑːrd/",
            meaning = "~을 ~로 여기다 / 관심·존중",
            atMs = firstAt,
            zone = zone,
        )
        assertTrue(markdown.contains("# 🎓 2026-12-09 영어 과외 노트"))
        assertTrue(markdown.contains("## [${time(firstAt)}] 단어 · regard"))
        assertTrue(markdown.contains("**뜻**: ~을 ~로 여기다 / 관심·존중"))
        assertTrue(markdown.contains("**발음**: /rɪˈɡɑːrd/"))
        assertTrue(markdown.contains("regardless(관계없이)"))
    }

    @Test
    fun `a sentence and a math correction share the day without a second file`() = runBlocking {
        val saver = TutorNoteSaver(context)
        val first = saver.save(
            subject = "영어",
            kind = "구문",
            term = "The book which I bought yesterday",
            content = "The book / which I bought yesterday — 목적격 관계대명사 which가 생략 가능합니다.",
            atMs = firstAt,
        )
        val second = saver.save(
            subject = "영어",
            kind = "단어",
            term = "regard",
            content = "문맥 속 뜻은 '여기다'입니다.",
            meaning = "~을 ~로 여기다",
            atMs = secondAt,
        )

        assertEquals("영어", first.subject)
        assertEquals("구문", first.kind)
        assertEquals("2026-12-09", first.date)
        assertEquals("2026-12-09.md", first.markdownPath.substringAfterLast('/'))
        // The same day's second explanation goes into the same file, not a "… (1).md" copy.
        assertEquals(first.markdownPath, second.markdownPath)
        assertTrue(first.markdownPath.contains("TutorNotes/영어") || first.markdownPath.contains("TutorNotes/영어"))

        val store = W630DocumentStore(context)
        val text = store.readTextIn(TutorNoteDocument.folder("영어"), "2026-12-09.md")
        assertTrue(text != null)
        assertTrue(text!!.contains("## [${time(firstAt)}] 구문 · The book which I bought yesterday"))
        assertTrue(text.contains("## [${time(secondAt)}] 단어 · regard"))
        assertTrue(text.contains("목적격 관계대명사"))

        // The math note is a different file, so the two subjects never mix.
        val math = saver.save(
            subject = "수학",
            kind = "오답코칭",
            term = "이차방정식 3번",
            content = "세 번째 줄에서 이항할 때 -을 빠뜨렸어. 1단계부터 다시 가 보자.",
            atMs = secondAt,
        )
        assertTrue(math.markdownPath.contains("TutorNotes/수학"))
        val mathText = store.readTextIn(TutorNoteDocument.folder("수학"), "2026-12-09.md")
        assertTrue(mathText != null)
        assertFalse(mathText!!.contains("regard"))
        assertTrue(mathText.contains("오답코칭 · 이차방정식 3번"))

        // The memo viewer finds the notes: they live inside Documents/W630_Memos, and the 🎓 과외노트
        // chip recognises them by the TutorNotes sub-folder.
        val memoFiles = store.files(W630Folder.MEMOS)
        val tutorNotes = memoFiles.filter { it.pathLabel.contains("/TutorNotes/") }
        if (tutorNotes.isEmpty()) {
            // MediaStore is not populated under the test runner; the app-folder fallback still holds them.
            val fallback = File(context.getExternalFilesDir(null), TutorNoteDocument.folder("수학"))
            assertTrue(fallback.isDirectory)
        } else {
            assertTrue(tutorNotes.all { W630MemoFilter.kindOf(it) == W630MemoFilter.TUTOR })
        }
    }

    @Test
    fun `an empty body still keeps the note's shape`() {
        val markdown = TutorNoteDocument.append(
            existing = null,
            subject = "수학",
            kind = "오답코칭",
            term = "",
            content = "",
            pronunciation = "",
            meaning = "",
            atMs = firstAt,
            zone = zone,
        )
        assertTrue(markdown.contains("## [${time(firstAt)}] 오답코칭 · 표시한 부분"))
        assertTrue(markdown.contains("설명이 비어 있습니다"))
    }
}
