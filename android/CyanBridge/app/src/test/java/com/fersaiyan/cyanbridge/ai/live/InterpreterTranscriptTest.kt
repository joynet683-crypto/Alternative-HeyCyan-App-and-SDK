package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of 🌐 통역 녹음·기록 that can be checked without an Android device: the WAV header the
 * recorder patches while writing, and the .md document (with Gemini's summary) it leaves in
 * `Documents/W630_Memos`.
 */
class InterpreterTranscriptTest {

    @Test
    fun `wav header describes 16 kHz mono pcm16 and the data length`() {
        val header = WavHeader.build(dataBytes = 32_000L, sampleRateHz = 16_000)
        assertEquals(WavHeader.HEADER_BYTES, header.size)
        assertEquals("RIFF", header.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals("WAVE", header.copyOfRange(8, 12).toString(Charsets.US_ASCII))
        assertEquals("fmt ", header.copyOfRange(12, 16).toString(Charsets.US_ASCII))
        assertEquals("data", header.copyOfRange(36, 40).toString(Charsets.US_ASCII))
        // RIFF 크기 = 36 + 데이터, data 크기 = 실제 바이트
        assertEquals(36L + 32_000L, le32(header, 4))
        assertEquals(32_000L, le32(header, 40))
        // fmt: PCM(1), 1채널, 16000 Hz, 32000 B/s, 블록 정렬 2, 16비트
        assertEquals(1, le16(header, 20))
        assertEquals(1, le16(header, 22))
        assertEquals(16_000L, le32(header, 24))
        assertEquals(32_000L, le32(header, 28))
        assertEquals(2, le16(header, 32))
        assertEquals(16, le16(header, 34))
    }

    @Test
    fun `summary answer splits into the two sections the document has`() {
        val answer = """
            [요약]
            - 오후 3시에 만나기로 했다.
            - 예약은 4명, 창가 자리.
            [결정]
            - 12월 9일 15:00 사천 시내 카페
            - 예약 이름은 김성종
        """.trimIndent()
        val (summary, decisions) = InterpreterTranscript.summarySections(answer)
        assertTrue(summary.contains("오후 3시에 만나기로"))
        assertTrue(decisions!!.contains("12월 9일 15:00"))
        assertFalse(summary.contains("[결정]"))
    }

    @Test
    fun `an answer without markers keeps everything as the summary`() {
        val (summary, decisions) = InterpreterTranscript.summarySections("  두 사람은 다음 주에 다시 보기로 했다. ")
        assertEquals("두 사람은 다음 주에 다시 보기로 했다.", summary)
        assertNull(decisions)
    }

    @Test
    fun `the prompt carries the instruction first and stays inside the request limit`() {
        val entries = (1..400).map { index ->
            InterpreterRecordEntry(
                atMs = index * 1_000L,
                speaker = if (index % 2 == 0) InterpreterSpeaker.ME else InterpreterSpeaker.PARTNER,
                korean = "한국어 문장 $index 입니다",
                foreign = "This is English sentence $index",
            )
        }
        val prompt = InterpreterTranscript.prompt(InterpreterLanguage.ENGLISH, entries, limitChars = 1_000)
        // 지시가 잘리지 않도록 앞부분에 남아 있어야 하고, 기록은 뒤에서 잘린다.
        assertTrue(prompt.contains("[요약]"))
        assertTrue(prompt.contains("[결정]"))
        assertTrue(prompt.contains("앞부분 생략"))
        assertTrue(prompt.length < 8_000)
        assertTrue(prompt.endsWith(entries.last().foreign))
    }

    @Test
    fun `the document holds the summary, the decisions, the voice file and every turn`() {
        val record = InterpreterTranscript.Record(
            language = InterpreterLanguage.JAPANESE,
            startedAtMs = 0L,
            endedAtMs = 95_000L,
            entries = listOf(
                InterpreterRecordEntry(3_000L, InterpreterSpeaker.ME, "회의는 세 시에 시작합니다", "会議は3時に始まります"),
                InterpreterRecordEntry(41_000L, InterpreterSpeaker.PARTNER, "資料はもう送りました", "자료는 이미 보냈습니다"),
            ),
            voice = InterpreterTranscript.Voice(
                fileName = "통역_20261208_153045.wav",
                pathLabel = "Documents/W630_Memos/통역_20261208_153045.wav",
                sizeBytes = 1_500_000L,
                durationMs = 95_000L,
            ),
            summary = "- 세 시 회의 확인",
            decisions = "- 15:00 회의\n- 자료 발송 완료",
            summaryNote = null,
        )
        val markdown = InterpreterTranscript.markdown(record)
        assertTrue(markdown.contains("## 📌 핵심 요약"))
        assertTrue(markdown.contains("- 세 시 회의 확인"))
        assertTrue(markdown.contains("## ✅ 주요 결정·약속·체크사항"))
        assertTrue(markdown.contains("- 15:00 회의"))
        assertTrue(markdown.contains("## 💬 전체 대화 원문 및 번역"))
        assertTrue(markdown.contains("Documents/W630_Memos/통역_20261208_153045.wav"))
        assertTrue(markdown.contains("원문"))
        assertTrue(markdown.contains("한국어 번역"))
        assertTrue(markdown.contains("회의는 세 시에 시작합니다"))
        assertTrue(markdown.contains("자료는 이미 보냈습니다"))
        assertEquals(2, markdown.split("### ").size - 1)
    }

    @Test
    fun `a record without a summary still names the reason and keeps the transcript`() {
        val record = InterpreterTranscript.Record(
            language = InterpreterLanguage.ENGLISH,
            startedAtMs = 0L,
            endedAtMs = 10_000L,
            entries = listOf(InterpreterRecordEntry(1_000L, InterpreterSpeaker.ME, "안녕하세요", "Hello")),
            voice = null,
            summary = null,
            decisions = null,
            summaryNote = InterpreterTranscript.summaryFailureNote(
                IllegalStateException("Personal Gemini API key is not set"),
            ),
        )
        val markdown = InterpreterTranscript.markdown(record)
        assertTrue(markdown.contains("요약 없음"))
        assertTrue(markdown.contains("API 키"))
        assertTrue(markdown.contains("- 음성: 없음"))
        assertTrue(markdown.contains("Hello"))
    }

    private fun le16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun le32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
}
