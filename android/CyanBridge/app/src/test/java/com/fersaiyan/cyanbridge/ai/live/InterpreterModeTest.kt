package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterpreterModeTest {
    @Test
    fun `language ids, korean labels and spoken names all resolve`() {
        assertEquals(InterpreterLanguage.ENGLISH, InterpreterLanguage.fromId("ENGLISH"))
        assertEquals(InterpreterLanguage.JAPANESE, InterpreterLanguage.fromId("japanese"))
        assertEquals(InterpreterLanguage.CHINESE, InterpreterLanguage.fromId("중국어"))
        assertEquals(InterpreterLanguage.VIETNAMESE, InterpreterLanguage.fromId("Tiếng Việt"))
        assertEquals(InterpreterLanguage.SPANISH, InterpreterLanguage.fromId("스페인어로 통역해 줘"))
        assertEquals(InterpreterLanguage.THAI, InterpreterLanguage.fromId("th"))
        // Unknown or missing input keeps the language already chosen.
        assertEquals(InterpreterLanguage.JAPANESE, InterpreterLanguage.fromId("", InterpreterLanguage.JAPANESE))
        assertEquals(InterpreterLanguage.JAPANESE, InterpreterLanguage.fromId(null, InterpreterLanguage.JAPANESE))
    }

    @Test
    fun `hangul marks the user's own speech`() {
        assertTrue(InterpreterScript.looksKorean("오늘 날씨가 정말 좋네요"))
        assertFalse(InterpreterScript.looksKorean("The weather is really nice today"))
        assertFalse(InterpreterScript.looksKorean(""))
        // A mostly-Korean sentence with one English product name is still the user speaking.
        assertTrue(InterpreterScript.looksKorean("이거 아이폰 15 프로예요"))
    }

    @Test
    fun `korean input becomes the bottom pane and the translation the top pane`() {
        val turns = InterpreterTurns()
        turns.onInputDelta("안녕하세요,")
        turns.onInputDelta("예약하고 싶습니다")
        turns.onOutputDelta("Hello,")
        turns.onOutputDelta("I would like to make a reservation")

        val live = turns.snapshot()
        assertEquals("안녕하세요, 예약하고 싶습니다", live.korean)
        assertEquals("Hello, I would like to make a reservation", live.foreign)
    }

    @Test
    fun `foreign input becomes the top pane and the korean translation the bottom pane`() {
        val turns = InterpreterTurns()
        turns.onInputDelta("Do you have a table for two?")
        turns.onOutputDelta("두 명 자리 있나요?")

        val live = turns.snapshot()
        assertEquals("두 명 자리 있나요?", live.korean)
        assertEquals("Do you have a table for two?", live.foreign)
    }

    @Test
    fun `completed exchanges are kept and the panes start empty again`() {
        val turns = InterpreterTurns()
        turns.onInputDelta("몇 시에 문을 여나요?")
        turns.onOutputDelta("What time do you open?")
        turns.complete()

        val afterTurn = turns.snapshot()
        assertEquals(1, afterTurn.turns.size)
        assertEquals(InterpreterSpeaker.ME, afterTurn.turns.first().speaker)
        assertEquals("몇 시에 문을 여나요?", afterTurn.turns.first().korean)
        assertEquals("What time do you open?", afterTurn.turns.first().foreign)
        assertEquals("", afterTurn.korean)
        assertEquals("", afterTurn.foreign)

        // The other side answers next; the history keeps both directions.
        turns.onInputDelta("We open at ten.")
        turns.onOutputDelta("10시에 엽니다.")
        turns.complete()
        val bothSides = turns.snapshot()
        assertEquals(2, bothSides.turns.size)
        assertEquals(InterpreterSpeaker.PARTNER, bothSides.turns.last().speaker)
        assertEquals("10시에 엽니다.", bothSides.turns.last().korean)
    }

    @Test
    fun `an input-only turn waits for its translation before it is archived`() {
        val turns = InterpreterTurns()
        turns.onInputDelta("예약하고 싶습니다")
        // Live completes the user's turn before Gemini speaks the translation.
        turns.complete()
        assertTrue(turns.snapshot().turns.isEmpty())
        assertEquals("예약하고 싶습니다", turns.snapshot().korean)

        turns.onOutputDelta("I would like to make a reservation")
        turns.complete()
        val archived = turns.snapshot().turns
        assertEquals(1, archived.size)
        assertEquals("I would like to make a reservation", archived.first().foreign)
    }

    @Test
    fun `a remark with no exchange behind it is dropped`() {
        val turns = InterpreterTurns()
        turns.onOutputDelta("통역을 시작합니다")
        turns.complete()
        assertTrue(turns.snapshot().turns.isEmpty())
        assertEquals("", turns.snapshot().korean)
    }

    @Test
    fun `history is capped and reset clears everything`() {
        val turns = InterpreterTurns(maxTurns = 2)
        repeat(3) { index ->
            turns.onInputDelta("문장 $index")
            turns.onOutputDelta("Sentence $index")
            turns.complete()
        }
        val kept = turns.snapshot().turns
        assertEquals(2, kept.size)
        assertEquals("문장 2", kept.last().korean)

        turns.reset()
        assertTrue(turns.snapshot().turns.isEmpty())
    }

    @Test
    fun `prompt turns the brevity rule off, forbids commentary and names the stop tool`() {
        val prompt = InterpreterPrompt.instruction(InterpreterLanguage.JAPANESE)

        assertTrue(prompt.contains("일본어"))
        assertTrue(prompt.contains("2문장(한국어 40~50자) 이내"))
        assertTrue(prompt.contains("적용하지 않습니다"))
        assertTrue(prompt.contains("통역만 하십시오"))
        assertTrue(prompt.contains("stop_interpreter_mode"))
        assertTrue(InterpreterPrompt.exitInstruction().contains("AI 비서관으로 돌아갑니다"))
    }

    @Test
    fun `both interpreter tools are listed for every live session`() {
        assertEquals(listOf("start_interpreter_mode", "stop_interpreter_mode"), GeminiLiveTools.INTERPRETER_TOOLS)
    }
}
