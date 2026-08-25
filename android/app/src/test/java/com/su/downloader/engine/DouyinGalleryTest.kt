package com.su.downloader.engine

import com.su.downloader.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DouyinGalleryTest {

    @Test
    fun `recognizes direct note slides video and modal urls`() {
        assertEquals(
            "7123456789012345678",
            DouyinGallery.awemeIdFromUrl("https://www.douyin.com/note/7123456789012345678"),
        )
        assertEquals(
            "7123456789012345678",
            DouyinGallery.awemeIdFromUrl("https://www.douyin.com/slides/7123456789012345678/"),
        )
        assertEquals(
            "6961737553342991651",
            DouyinGallery.awemeIdFromUrl("https://www.douyin.com/video/6961737553342991651"),
        )
        assertEquals(
            "7123456789",
            DouyinGallery.awemeIdFromUrl("https://www.douyin.com/?modal_id=7123456789"),
        )
    }

    @Test
    fun `does not classify short links as direct ids or accept foreign hosts`() {
        assertNull(DouyinGallery.awemeIdFromUrl("https://v.douyin.com/Ab_C-12/"))
        assertNull(DouyinGallery.awemeIdFromUrl("https://example.com/note/7123456789012345678"))
        assertNull(DouyinGallery.awemeIdFromUrl("https://www.douyin.com/user/MS4wLjAB"))
    }

    @Test
    fun `derives gallery kind from static motion and gif counts`() {
        assertEquals(MediaKind.GALLERY, DouyinGallery.mediaKindForCounts(3, 0, 0))
        assertEquals(MediaKind.LIVE_PHOTO, DouyinGallery.mediaKindForCounts(3, 3, 0))
        assertEquals(MediaKind.GIF, DouyinGallery.mediaKindForCounts(3, 0, 3))
        assertEquals(MediaKind.MIXED_GALLERY, DouyinGallery.mediaKindForCounts(3, 1, 0))
        assertEquals(MediaKind.MIXED_GALLERY, DouyinGallery.mediaKindForCounts(3, 0, 1))
    }
}
