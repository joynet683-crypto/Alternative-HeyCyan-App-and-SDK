package com.fersaiyan.cyanbridge.ai.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 🧷 분실물·위치 기억 (#1894): matching, elapsed time and the stored index format. */
class ItemLocationTrackerTest {

    private val now = 1_700_000_000_000L
    private fun records() = listOf(
        ItemLocation("열쇠", "현관 신발장 위 파란 트레이 옆", now - 10 * 60_000L, "item_1.jpg"),
        ItemLocation("지갑", "거실 소파 오른쪽 팔걸이", now - 3 * 60 * 60_000L),
        ItemLocation("차키", "주차장 기둥 3번 아래", now - 2 * 24 * 60 * 60_000L),
        ItemLocation("안경", "식탁 위 책 옆", now - 30_000L),
    )

    @Test
    fun `a plain item name finds the newest placement first`() {
        val matches = ItemLocationSearch.matches(records(), "열쇠")
        assertEquals(1, matches.size)
        assertEquals("열쇠", matches.first().itemName)
        assertEquals("10분 전 현관 신발장 위 파란 트레이 옆", ItemLocationSearch.describe(matches.first(), now))
    }

    @Test
    fun `a question with filler words still matches the item`() {
        val matches = ItemLocationSearch.matches(records(), "내 지갑 어디 뒀지?")
        assertEquals(1, matches.size)
        assertEquals("지갑", matches.first().itemName)
    }

    @Test
    fun `a place word can find an item too`() {
        val matches = ItemLocationSearch.matches(records(), "신발장")
        assertEquals(1, matches.size)
        assertEquals("열쇠", matches.first().itemName)
    }

    @Test
    fun `an unknown item has no matches`() {
        assertTrue(ItemLocationSearch.matches(records(), "우산").isEmpty())
        assertTrue(ItemLocationSearch.matches(records(), "   ").isEmpty())
    }

    @Test
    fun `elapsed time reads the way the assistant says it`() {
        assertEquals("방금 전", ItemLocationSearch.elapsed(now, now - 20_000L))
        assertEquals("10분 전", ItemLocationSearch.elapsed(now, now - 10 * 60_000L))
        assertEquals("3시간 전", ItemLocationSearch.elapsed(now, now - 3 * 60 * 60_000L))
        assertEquals("2일 전", ItemLocationSearch.elapsed(now, now - 2 * 24 * 60 * 60_000L))
        // A clock that ran backwards never reads as negative time.
        assertEquals("방금 전", ItemLocationSearch.elapsed(now, now + 60_000L))
    }

    @Test
    fun `the index round trips through json`() {
        val encoded = ItemLocationJson.encode(records())
        val decoded = ItemLocationJson.decode(encoded)
        assertEquals(4, decoded.size)
        assertEquals("열쇠", decoded.first().itemName)
        assertEquals("현관 신발장 위 파란 트레이 옆", decoded.first().locationDescription)
        assertEquals("item_1.jpg", decoded.first().snapshotName)
        assertEquals(now - 10 * 60_000L, decoded.first().atMs)
    }

    @Test
    fun `a malformed or empty index is an empty list, never an exception`() {
        assertTrue(ItemLocationJson.decode(null).isEmpty())
        assertTrue(ItemLocationJson.decode("").isEmpty())
        assertTrue(ItemLocationJson.decode("{not json").isEmpty())
        assertTrue(ItemLocationJson.decode("{\"items\":[]}").isEmpty())
    }

    @Test
    fun `snapshot names keep korean and drop path characters`() {
        assertEquals("열쇠", ItemLocationStamp.slug("열쇠"))
        assertEquals("카드-지갑", ItemLocationStamp.slug("카드 지갑"))
        assertEquals("item", ItemLocationStamp.slug("   "))
        assertTrue(!ItemLocationStamp.slug("a/b").contains("/"))
    }
}
