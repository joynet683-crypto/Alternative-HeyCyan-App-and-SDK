package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 🎧 동시통역 듣기(v10)의 순수 로직: 출력 라우팅(이어폰만·자막만·명시적 스피커)과 자막 문장 조립,
 * 보관함 저장 파일 형식. CI 는 `assembleDebug` 만 돌리므로 여기 테스트는 CI 에서 실행되지 않지만,
 * 로직 계약(특히 "폰 스피커로 절대 새지 않는다")을 코드에 못박아 둔다.
 */
class ListenModeTest {
    @Test
    fun `earphone is the only output and silence is the default without one`() {
        // 이어폰이 있으면 스피커 허용 여부와 무관하게 이어폰.
        assertEquals(ListenOutput.EARPHONE, ListenAudioRouting.target(headsetConnected = true, speakerAllowed = false))
        assertEquals(ListenOutput.EARPHONE, ListenAudioRouting.target(headsetConnected = true, speakerAllowed = true))
        // 이어폰이 없으면 기본은 침묵(자막만) — 폰 스피커로 통역이 새지 않는다.
        assertEquals(ListenOutput.SILENT, ListenAudioRouting.target(headsetConnected = false, speakerAllowed = false))
        // 사용자가 직접 허용했을 때만 스피커.
        assertEquals(ListenOutput.SPEAKER, ListenAudioRouting.target(headsetConnected = false, speakerAllowed = true))
    }

    @Test
    fun `foreign input and korean translation are kept as one line`() {
        val turns = ListenTurns()
        turns.onInputDelta("Today I will talk about")
        turns.onInputDelta("the future of batteries.")
        turns.onOutputDelta("오늘은 배터리의")
        turns.onOutputDelta("미래에 대해 말씀드리겠습니다.")

        val live = turns.snapshot()
        assertEquals("Today I will talk about the future of batteries.", live.foreign)
        assertEquals("오늘은 배터리의 미래에 대해 말씀드리겠습니다.", live.korean)

        val line = turns.complete()
        assertNotNull(line)
        assertEquals("Today I will talk about the future of batteries.", line?.foreign)
        // 문장이 목록으로 내려가고 지금 문장은 비워진다.
        assertEquals(1, turns.lines().size)
        assertEquals("", turns.snapshot().korean)
    }

    @Test
    fun `an input-only turn waits for its translation and applause leaves nothing`() {
        val turns = ListenTurns()
        // 원문만 왔고 번역은 다음 턴에 온다: 아직 목록에 넣지 않는다.
        turns.onInputDelta("Thank you for coming.")
        assertNull(turns.complete())
        assertEquals(0, turns.lines().size)
        turns.onOutputDelta("와 주셔서 감사합니다.")
        assertNotNull(turns.complete())
        assertEquals(1, turns.lines().size)

        // 박수·배경음만 들려 아무 말도 없던 턴은 아무것도 남기지 않는다.
        assertNull(turns.complete())
        assertEquals(1, turns.lines().size)
    }

    @Test
    fun `old lines are dropped once the panel is full`() {
        val turns = ListenTurns(maxLines = 3)
        repeat(5) { index ->
            turns.onInputDelta("line $index")
            turns.onOutputDelta("줄 $index")
            turns.complete()
        }
        val lines = turns.lines()
        assertEquals(3, lines.size)
        assertEquals("line 2", lines.first().foreign)
        assertEquals("line 4", lines.last().foreign)
    }

    @Test
    fun `the saved note carries the original and the korean line`() {
        val markdown = ListenTranscript.markdown(
            language = InterpreterLanguage.ENGLISH,
            startedAtMs = 1_700_000_000_000L,
            endedAtMs = 1_700_003_600_000L,
            lines = listOf(
                ListenLine("Welcome to the seminar.", "세미나에 오신 것을 환영합니다."),
                ListenLine("Let's begin.", "시작하겠습니다."),
            ),
        )
        assertTrue(markdown.startsWith("# 🎧 동시통역 듣기 · 영어 → 한국어"))
        assertTrue(markdown.contains("Welcome to the seminar."))
        assertTrue(markdown.contains("세미나에 오신 것을 환영합니다."))
        assertTrue(markdown.contains("2문장"))
    }

    @Test
    fun `the instruction asks for korean translation only and silence otherwise`() {
        val prompt = ListenPrompt.instruction(InterpreterLanguage.ENGLISH)
        // v11: "망설이지 말고 즉시" 통역 · 한국어로만 · 해설 금지 · 배경음에는 침묵.
        assertTrue(prompt.contains("즉시"))
        assertTrue(prompt.contains("한국어로만"))
        assertTrue(prompt.contains("질문·대답"))
        assertTrue(prompt.contains("조용히 기다리"))
        assertTrue(prompt.contains("English"))
        assertTrue(prompt.contains("stop_simultaneous_listen"))
        assertTrue(ListenPrompt.exitInstruction().contains("종료"))
    }
}
