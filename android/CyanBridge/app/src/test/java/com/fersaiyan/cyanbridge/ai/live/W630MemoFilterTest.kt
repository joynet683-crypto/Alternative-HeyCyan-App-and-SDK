package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 📝 메모 종류 필터 (#2098): the memo viewer's chips recognise each kind of note by where the app
 * wrote it — 음성 북마크 file names, the ItemLocations, StudyNotes and TutorNotes sub-folders, plain memos.
 */
class W630MemoFilterTest {

    private fun file(name: String, path: String): W630File = W630File(
        name = name,
        pathLabel = path,
        sizeBytes = 1_024,
        modifiedMs = 0L,
        mimeType = "text/markdown",
        contentUri = null,
        filePath = null,
    )

    private val memo = file("memo_20261208_090000.md", "Documents/W630_Memos/memo_20261208_090000.md")
    private val choseo = file("2026-12-08_100000_초서.md", "Documents/W630_Memos/2026-12-08_100000_초서.md")
    private val bookmarkMd = file(
        "2026-12-08_101500_음성북마크.md",
        "Documents/W630_Memos/2026-12-08_101500_음성북마크.md",
    )
    private val bookmarkWav = file("북마크_20261208_101500.wav", "Documents/W630_Memos/북마크_20261208_101500.wav")
    private val itemIndex = file(
        "item_locations.json",
        "Documents/W630_Memos/ItemLocations/item_locations.json",
    )
    private val itemPhoto = file(
        "item_20261208_물병.jpg",
        "Documents/W630_Memos/ItemLocations/item_20261208_물병.jpg",
    )
    private val studyMath = file(
        "2026-12-08.md",
        "Documents/W630_Memos/StudyNotes/수학/2026-12-08.md",
    )
    private val studyEnglishPhoto = file(
        "study_20261208_140312.jpg",
        "Documents/W630_Memos/StudyNotes/영어/study_20261208_140312.jpg",
    )
    private val tutorEnglish = file(
        "2026-12-09.md",
        "Documents/W630_Memos/TutorNotes/영어/2026-12-09.md",
    )
    private val tutorMathPhoto = file(
        "tutor_20261209_193012.jpg",
        "Documents/W630_Memos/TutorNotes/수학/tutor_20261209_193012.jpg",
    )
    private val meetingNote = file(
        "2026-12-15.md",
        "Documents/W630_Memos/MeetingNotes/2026-12-15.md",
    )

    private val all = listOf(
        memo, choseo, bookmarkMd, bookmarkWav, itemIndex, itemPhoto, studyMath, studyEnglishPhoto,
        tutorEnglish, tutorMathPhoto, meetingNote,
    )

    @Test
    fun `the chips are the six the brief asks for`() {
        assertEquals(
            listOf("전체", "일반 메모", "📝 회의노트", "🎙️ 북마크", "🔍 분실물", "📚 풀이노트", "🎓 과외노트"),
            W630MemoFilter.CHIPS.map { it.label },
        )
    }

    @Test
    fun `each kind of note is recognised by its file or folder`() {
        assertEquals(W630MemoFilter.MEMO, W630MemoFilter.kindOf(memo))
        assertEquals(W630MemoFilter.MEMO, W630MemoFilter.kindOf(choseo))
        assertEquals(W630MemoFilter.BOOKMARK, W630MemoFilter.kindOf(bookmarkMd))
        assertEquals(W630MemoFilter.BOOKMARK, W630MemoFilter.kindOf(bookmarkWav))
        assertEquals(W630MemoFilter.ITEM_LOCATION, W630MemoFilter.kindOf(itemIndex))
        assertEquals(W630MemoFilter.ITEM_LOCATION, W630MemoFilter.kindOf(itemPhoto))
        assertEquals(W630MemoFilter.STUDY, W630MemoFilter.kindOf(studyMath))
        assertEquals(W630MemoFilter.STUDY, W630MemoFilter.kindOf(studyEnglishPhoto))
        // 🎓 과외 (P15): the TutorNotes sub-folder is its own kind, so the 과외노트 chip finds it.
        assertEquals(W630MemoFilter.TUTOR, W630MemoFilter.kindOf(tutorEnglish))
        assertEquals(W630MemoFilter.TUTOR, W630MemoFilter.kindOf(tutorMathPhoto))
        assertEquals(W630MemoFilter.MEETING, W630MemoFilter.kindOf(meetingNote))
        assertTrue(W630MemoFilter.TUTOR.matches(tutorEnglish))
    }

    @Test
    fun `applying a chip narrows the list and keeps the newest-first order`() {
        assertEquals(all, W630MemoFilter.apply(all, W630MemoFilter.ALL))

        assertEquals(listOf(memo, choseo), W630MemoFilter.apply(all, W630MemoFilter.MEMO))
        assertEquals(listOf(bookmarkMd, bookmarkWav), W630MemoFilter.apply(all, W630MemoFilter.BOOKMARK))
        assertEquals(listOf(itemIndex, itemPhoto), W630MemoFilter.apply(all, W630MemoFilter.ITEM_LOCATION))
        assertEquals(listOf(studyMath, studyEnglishPhoto), W630MemoFilter.apply(all, W630MemoFilter.STUDY))
        assertEquals(listOf(tutorEnglish, tutorMathPhoto), W630MemoFilter.apply(all, W630MemoFilter.TUTOR))
        assertEquals(listOf(meetingNote), W630MemoFilter.apply(all, W630MemoFilter.MEETING))
    }

    @Test
    fun `the app-folder fallback path is classified the same way`() {
        val fallback = file(
            "2026-12-08.md",
            "/storage/emulated/0/Android/data/com.joynet.w630gemini/files/W630_Memos/StudyNotes/수학/2026-12-08.md",
        )
        assertEquals(W630MemoFilter.STUDY, W630MemoFilter.kindOf(fallback))
        assertTrue(W630MemoFilter.STUDY.matches(fallback))
    }

    @Test
    fun `an art_docent memo stays a plain memo the 일반 메모 chip shows`() {
        // 🎨 그림 도슨트 (P13): save_memory_log writes category "art_docent" as a normal memo_*.md in
        // the memo folder, so it is neither hidden nor misfiled by the chips.
        val docent = file("memo_20261209_140000.md", "Documents/W630_Memos/memo_20261209_140000.md")
        assertEquals(W630MemoFilter.MEMO, W630MemoFilter.kindOf(docent))
        assertTrue(W630MemoFilter.MEMO.matches(docent))
        assertTrue(W630MemoFilter.ALL.matches(docent))
    }

    @Test
    fun `a memo folder with nothing of one kind filters to an empty list`() {
        assertEquals(
            emptyList<W630File>(),
            W630MemoFilter.apply(listOf(memo, choseo), W630MemoFilter.STUDY),
        )
    }
}
