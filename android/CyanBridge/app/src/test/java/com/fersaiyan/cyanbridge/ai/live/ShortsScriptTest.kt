package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsScriptTest {

    @Test
    fun `srt uses the subrip clock and numbers each line`() {
        val script = ShortsScript(
            title = "배전반 점검",
            hashtags = listOf("#W630"),
            subtitles = listOf(
                ShortsSubtitle(0, 2_400, "차단기 3번을 봅니다"),
                ShortsSubtitle(2_400, 5_000, "나사가 느슨합니다"),
            ),
            source = "gemini",
        )

        val srt = script.srt()
        assertTrue(srt.startsWith("1\n00:00:00,000 --> 00:00:02,400\n차단기 3번을 봅니다"))
        assertTrue(srt.contains("2\n00:00:02,400 --> 00:00:05,000\n나사가 느슨합니다"))
        assertEquals("01:02:03,250", ShortsScript.stamp(3_723_250))
    }

    @Test
    fun `parse reads fenced json and normalizes overlapping lines`() {
        val raw = """
            ```json
            {"title":"점검 하이라이트","hashtags":["W630","점검"],"subtitles":[
              {"start":0,"end":2.5,"text":"차단기를 봅니다"},
              {"start":2.0,"end":5,"text":"나사가 느슨합니다"}]}
            ```
        """.trimIndent()

        val script = ShortsScript.parse(raw, 15_000, "기본")

        assertNotNull(script)
        assertEquals("점검 하이라이트", script!!.title)
        assertEquals(listOf("#W630", "#점검"), script.hashtags)
        assertEquals(2, script.subtitles.size)
        assertTrue(script.subtitles[1].startMs >= script.subtitles[0].endMs)
    }

    @Test
    fun `parse rejects an answer without usable subtitles`() {
        assertNull(ShortsScript.parse("{\"title\":\"x\"}", 15_000, "기본"))
        assertNull(ShortsScript.parse("설명만 있고 JSON이 없습니다", 15_000, "기본"))
    }

    @Test
    fun `fallback spreads the summary over the whole clip`() {
        val script = ShortsScript.fallback("제목", "첫 문장. 둘째 문장.", 10)

        assertEquals("fallback", script.source)
        assertEquals(2, script.subtitles.size)
        assertTrue(script.subtitles.last().endMs <= 10_000)
        assertTrue(script.subtitles.last().endMs > 0)
    }
}
