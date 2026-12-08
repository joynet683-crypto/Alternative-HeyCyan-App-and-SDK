package com.fersaiyan.cyanbridge.ai.live

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 🎙 음성 북마크 (#1931): the 30-second ring, its WAV, and the Markdown record. */
class VoiceBookmarkTest {

    private val zone = ZoneId.of("Asia/Seoul")
    private val at = 1_767_235_200_000L // 2026-01-01 09:00:00 KST

    @Before
    fun clearRing() {
        VoiceBookmarkRing.clear()
    }

    @Test
    fun `the ring keeps at most thirty seconds and returns them oldest first`() {
        // 1 second of 16 kHz mono PCM16 is 32,000 bytes; feed 40 s worth.
        repeat(40) { second ->
            val packet = ByteArray(32_000) { (second and 0xFF).toByte() }
            VoiceBookmarkRing.offer(packet, atMs = second * 1_000L)
        }
        assertEquals(VoiceBookmarkRing.MAX_SECONDS, (VoiceBookmarkRing.availableMs() / 1_000L).toInt())
        val recent = VoiceBookmarkRing.recent()
        assertEquals(VoiceBookmarkRing.MAX_SECONDS * 32_000, recent.size)
        // The newest audio is at the end; the oldest kept second is the 11th offered.
        assertEquals(10, recent.first().toInt() and 0xFF)
        assertEquals(39, recent.last().toInt() and 0xFF)
    }

    @Test
    fun `a bookmark wav carries a real 16 kHz mono header`() {
        VoiceBookmarkRing.offer(ByteArray(3_200) { 1 }, atMs = 1_000L)
        val wav = VoiceBookmarkRing.wav()
        assertEquals(44 + 3_200, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(16_000, le32(wav, 24))
        assertEquals(1, le16(wav, 22))
        assertEquals(16, le16(wav, 34))
        assertEquals(3_200, le32(wav, 40))
    }

    @Test
    fun `an empty ring makes no wav`() {
        assertTrue(VoiceBookmarkRing.wav().isEmpty())
        assertEquals(0L, VoiceBookmarkRing.availableMs())
        assertEquals(0L, VoiceBookmarkRing.lastPacketAtMs())
    }

    @Test
    fun `summary prefers the note, then the recent speech, then a plain line`() {
        assertEquals(
            "여기서 설명이 핵심이었다",
            BookmarkHighlightDocument.summary("여기서 설명이 핵심이었다", "이건 앞부분 발화입니다", 30),
        )
        assertTrue(
            BookmarkHighlightDocument.summary("", "방금 강의에서 나온 숫자가 중요하다", 30)
                .contains("방금 강의에서 나온 숫자가 중요하다"),
        )
        assertTrue(BookmarkHighlightDocument.summary("", "", 18).contains("18초"))
    }

    @Test
    fun `the markdown links the audio, the snapshot, the place and the time`() {
        val markdown = BookmarkHighlightDocument.build(
            summary = "여기서 설명이 핵심이었다",
            note = "",
            transcript = "리스크 관리 이야기",
            modelReply = "저장했습니다.",
            audioName = "북마크_20260101_090000.wav",
            imageName = "북마크_20260101_090000.jpg",
            location = "35.07720, 128.06380 (±12m)",
            seconds = 30,
            atMs = at,
            zone = zone,
        )
        assertTrue(markdown.startsWith("---"))
        assertTrue(markdown.contains("audio: \"북마크_20260101_090000.wav\""))
        assertTrue(markdown.contains("image: \"북마크_20260101_090000.jpg\""))
        assertTrue(markdown.contains("location: \"35.07720, 128.06380 (±12m)\""))
        assertTrue(markdown.contains("![[북마크_20260101_090000.jpg]]"))
        assertTrue(markdown.contains("## 요약"))
        assertTrue(markdown.contains("## 방금 30초 기록"))
        assertTrue(markdown.contains("2026-01-01 09:00:00 +0900"))
    }

    @Test
    fun `file names follow the requested pattern`() {
        assertEquals("북마크_20260101_090000.wav", BookmarkHighlightDocument.audioFileName(at, zone))
        assertEquals("북마크_20260101_090000.jpg", BookmarkHighlightDocument.imageFileName(at, zone))
        assertEquals("2026-01-01_090000_음성북마크.md", BookmarkHighlightDocument.markdownFileName(at, zone))
    }

    private fun le16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun le32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
