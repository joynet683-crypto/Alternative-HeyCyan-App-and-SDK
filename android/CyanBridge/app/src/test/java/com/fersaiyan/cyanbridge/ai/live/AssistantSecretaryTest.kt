package com.fersaiyan.cyanbridge.ai.live

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantSecretaryTest {
    @Test
    fun `prompt keeps the user's brevity rule and all three modes`() {
        val prompt = AssistantPrompt.build(AssistantMode.DEFAULT)

        assertTrue(prompt.contains("2문장(한국어 기준 40~50자) 이내"))
        assertTrue(prompt.startsWith(AssistantPrompt.SYSTEM_PROMPT))
        assertTrue(prompt.contains("자세히"))
        assertTrue(prompt.contains("기본 모드"))
        assertTrue(prompt.contains("점검 모드"))
        assertTrue(prompt.contains("침묵 대기 모드"))
        assertTrue(prompt.contains("save_memory_log"))
        assertTrue(prompt.contains("trigger_shorts_pipeline"))
        assertTrue(prompt.contains("save_item_location"))
        assertTrue(prompt.contains("save_voice_bookmark"))
        assertTrue(prompt.endsWith(AssistantMode.DEFAULT.currentModeLine))
    }

    @Test
    fun `inspection and passive modes end with their own current-mode line`() {
        assertTrue(AssistantPrompt.build(AssistantMode.INSPECTION).contains("현재 모드: 점검 모드"))
        assertTrue(AssistantPrompt.build(AssistantMode.PASSIVE).contains("현재 모드: 침묵 대기 모드"))
    }

    @Test
    fun `the specialized modes carry the user's own prompt text`() {
        val choseo = AssistantPrompt.build(AssistantMode.CHOSEO)
        assertTrue(choseo.contains("1인칭 초서(抄書) & 사색 비서관"))
        assertTrue(choseo.contains("2문장(50자 이내)"))
        assertTrue(choseo.contains("reading_note"))
        assertTrue(choseo.contains("mood: \"calm\""))
        assertTrue(choseo.endsWith(AssistantMode.CHOSEO.currentModeLine))

        val companion = AssistantPrompt.build(AssistantMode.SILENT_COMPANION)
        assertTrue(companion.contains("침묵 기반 산책·탐방 해설사"))
        assertTrue(companion.contains("[GAZE_FIXED]"))
        assertTrue(companion.contains("3초 이상"))
        assertTrue(companion.contains("mood: \"cinematic\""))
        assertTrue(companion.endsWith(AssistantMode.SILENT_COMPANION.currentModeLine))

        val whisper = AssistantPrompt.build(AssistantMode.WHISPER_FACT_CHECK)
        assertTrue(whisper.contains("1줄 귓속말 팩트체커 & 용어 통역사"))
        assertTrue(whisper.contains("25~40자"))
        assertTrue(whisper.contains("완전 침묵"))
    }

    @Test
    fun `every mode answers the voice bookmark request the same way`() {
        AssistantMode.values().forEach { mode ->
            val prompt = AssistantPrompt.build(mode)
            assertTrue("${mode.id} misses the bookmark rule", prompt.contains("save_voice_bookmark"))
            assertTrue("${mode.id} misses the confirmation", prompt.contains("방금 30초 기록과 스냅샷을 북마크에 저장했습니다."))
        }
    }

    @Test
    fun `mode ids round trip and unknown ids fall back to default`() {
        assertEquals(AssistantMode.INSPECTION, AssistantMode.fromId("inspection"))
        assertEquals(AssistantMode.PASSIVE, AssistantMode.fromId("침묵 대기"))
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId("nonsense"))
        assertEquals(AssistantMode.DEFAULT, AssistantMode.fromId(null))
        assertEquals(AssistantMode.CHOSEO, AssistantMode.fromId("CHOSEO_REFLECTION"))
        assertEquals(AssistantMode.CHOSEO, AssistantMode.fromId("reading_note"))
        assertEquals(AssistantMode.SILENT_COMPANION, AssistantMode.fromId("🌿 말없는 동행자"))
        assertEquals(AssistantMode.WHISPER_FACT_CHECK, AssistantMode.fromId("whisper_fact_check"))
        assertEquals(AssistantMode.WHISPER_FACT_CHECK, AssistantMode.fromId("귓속말"))
    }

    @Test
    fun `frame gate follows the assistant mode`() {
        assertEquals(4_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.DEFAULT, userSpeaking = false))
        assertEquals(2_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.INSPECTION, userSpeaking = false))
        assertEquals(5_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.PASSIVE, userSpeaking = false))
        assertEquals(4_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.CHOSEO, userSpeaking = false))
        assertEquals(3_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.SILENT_COMPANION, userSpeaking = false))
        assertEquals(5_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.WHISPER_FACT_CHECK, userSpeaking = false))
        assertEquals(1_000L, GeminiLiveFrameGate.intervalMs(AssistantMode.DEFAULT, userSpeaking = true))
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 10_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.DEFAULT, userSpeaking = false,
            ),
        )
        assertFalse(
            GeminiLiveFrameGate.isDue(
                nowMs = 7_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.DEFAULT, userSpeaking = false,
            ),
        )
        // 점검 모드 asks for a frame every two seconds instead of four.
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 8_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.INSPECTION, userSpeaking = false,
            ),
        )
        // 침묵 대기 waits five seconds.
        assertFalse(
            GeminiLiveFrameGate.isDue(
                nowMs = 10_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.PASSIVE, userSpeaking = false,
            ),
        )
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 7_000L, lastFrameSentMs = 6_000L, mode = AssistantMode.DEFAULT, userSpeaking = true,
            ),
        )
        assertTrue(
            GeminiLiveFrameGate.isDue(
                nowMs = 1L, lastFrameSentMs = 0L, mode = AssistantMode.DEFAULT, userSpeaking = false,
            ),
        )
    }

    @Test
    fun `archive keeps the newest frames inside the age window`() {
        val archive = GeminiLiveFrameArchive(capacity = 5, maxAgeMs = 10_000L)
        for (index in 1..6) archive.offer(byteArrayOf(index.toByte()), atMs = index * 1_000L)

        assertEquals(5, archive.size())
        assertEquals(6, archive.latest()?.jpeg?.first()?.toInt() ?: -1)
        // The 1 s entry fell out by capacity; 2 s..6 s remain.
        assertEquals(5, archive.recent(withinMs = 10_000L, nowMs = 12_000L).size)
        assertEquals(4, archive.recent(withinMs = 3_000L, nowMs = 6_000L).size)
        archive.clear()
        assertEquals(0, archive.size())
    }

    @Test
    fun `memo markdown carries front matter, points, intent and the frame`() {
        val markdown = MemoryLogDocument.build(
            summary = "배전반 3번 차단기를 점검했다. 나사가 느슨하다.",
            keyPoints = listOf("3번 차단기 나사 느슨함", "다음 점검은 2주 뒤"),
            category = "작업 점검",
            userIntent = "점검 결과를 남기려 함",
            transcript = "여기 기록해 줘",
            location = "35.07720, 128.06380 (±12m)",
            atMs = 1_766_000_000_000L,
            zone = ZoneId.of("Asia/Seoul"),
            imageFileName = "memo_20260101_000000.jpg",
        )

        assertTrue(markdown.startsWith("---"))
        assertTrue(markdown.contains("category: \"작업 점검\""))
        assertTrue(markdown.contains("location: \"35.07720, 128.06380 (±12m)\""))
        assertTrue(markdown.contains("image: \"memo_20260101_000000.jpg\""))
        assertTrue(markdown.contains("# 배전반 3번 차단기를 점검했다"))
        assertTrue(markdown.contains("- 3번 차단기 나사 느슨함"))
        assertTrue(markdown.contains("점검 결과를 남기려 함"))
        assertTrue(markdown.contains("> 여기 기록해 줘"))
        assertTrue(markdown.contains("![[memo_20260101_000000.jpg]]"))
    }

    @Test
    fun `memo file name uses the local timestamp`() {
        assertEquals(
            "memo_20260101_090000.md",
            MemoryLogDocument.fileName(1_767_229_200_000L, ZoneId.of("Asia/Seoul")),
        )
    }

    @Test
    fun `shorts folder slug keeps korean words and drops punctuation`() {
        assertEquals("w630-하이라이트", ShortsHandoffDocument.slug("W630 하이라이트!"))
        assertEquals("clip", ShortsHandoffDocument.slug("   "))
        assertFalse(ShortsHandoffDocument.slug("a/b:c").contains("/"))
        assertTrue(ShortsHandoffDocument.folderName(1_767_229_200_000L, "배전반 점검", ZoneId.of("Asia/Seoul"))
            .endsWith("_배전반-점검"))
    }
}
