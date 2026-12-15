package com.fersaiyan.cyanbridge.media.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⚡ P26: the newest photo on the glasses' hotspot is chosen by natural name order, so `IMG_10.jpg`
 * really is newer than `IMG_9.jpg` — the string compare that was there before read the digit `9` as
 * higher than `1` and could hand Live a much older photo as "방금 안경으로 찍은 사진".
 */
class W630P26HotspotPhotoTest {

    private fun photo(name: String) = HotspotMediaFile("http://192.168.1.1/files/$name", name, VendorMediaType.PHOTO)

    @Test
    fun `a digit boundary is newer than the smaller number`() {
        assertTrue(compareHotspotFileNames("IMG_10.jpg", "IMG_9.jpg") > 0)
        assertTrue(compareHotspotFileNames("IMG_9.jpg", "IMG_100.jpg") < 0)
        assertTrue(compareHotspotFileNames("IMG_099.jpg", "IMG_100.jpg") < 0)
    }

    @Test
    fun `leading zeros do not decide the order`() {
        assertEquals(0, compareHotspotFileNames("IMG_007.jpg", "IMG_7.jpg"))
        assertTrue(compareHotspotFileNames("IMG_007.jpg", "IMG_10.jpg") < 0)
    }

    @Test
    fun `non numeric names still compare as text`() {
        assertTrue(compareHotspotFileNames("IMG_A.jpg", "IMG_B.jpg") < 0)
        assertEquals(0, compareHotspotFileNames("IMG_12.jpg", "IMG_12.jpg"))
    }

    @Test
    fun `the newest photo is picked from a mixed list`() {
        val files = listOf(
            photo("IMG_9.jpg"),
            photo("IMG_10.jpg"),
            photo("IMG_8.jpg"),
            HotspotMediaFile("http://192.168.1.1/files/VID_10.mp4", "VID_10.mp4", VendorMediaType.VIDEO),
        )
        assertEquals("IMG_10.jpg", newestHotspotPhoto(files)?.fileName)
    }

    @Test
    fun `an exact name tie keeps the later list entry`() {
        val files = listOf(photo("IMG_5.jpg"), photo("IMG_5.jpg"))
        assertEquals("IMG_5.jpg", newestHotspotPhoto(files)?.fileName)
    }

    @Test
    fun `no photo means nothing to import`() {
        assertNull(newestHotspotPhoto(emptyList()))
        assertNull(
            newestHotspotPhoto(
                listOf(HotspotMediaFile("http://192.168.1.1/files/VID_1.mp4", "VID_1.mp4", VendorMediaType.VIDEO)),
            ),
        )
    }
}
