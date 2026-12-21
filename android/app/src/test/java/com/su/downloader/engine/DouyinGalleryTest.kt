package com.su.downloader.engine

import com.su.downloader.data.model.MediaKind
import androidx.media3.common.MimeTypes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `fetches gallery detail only for explicit note and slides urls`() {
        assertTrue(DouyinGallery.shouldFetchDetail("https://www.douyin.com/note/7123456789012345678"))
        assertTrue(DouyinGallery.shouldFetchDetail("https://www.douyin.com/slides/7123456789012345678/"))
        assertTrue(DouyinGallery.shouldFetchDetail("https://www.iesdouyin.com/share/note/7123456789012345678/"))
        assertTrue(DouyinGallery.shouldFetchDetail("https://m.douyin.com/share/note/7123456789012345678/"))
        assertEquals(
            "7123456789012345678",
            DouyinGallery.awemeIdFromUrl("https://m.douyin.com/share/video/7123456789012345678/"),
        )
        assertFalse(DouyinGallery.shouldFetchDetail("https://www.douyin.com/video/7123456789012345678"))
        assertFalse(DouyinGallery.shouldFetchDetail("https://www.douyin.com/?modal_id=7123456789"))
        assertFalse(DouyinGallery.shouldFetchDetail("https://v.douyin.com/Ab_C-12/"))
    }

    @Test
    fun `short link stop decision avoids extra SSR wait for HD and gallery`() {
        val shareVideo = "https://www.iesdouyin.com/share/video/7123456789012345678/?share_sign=x&from_ssr=1"
        val shareNote = "https://www.iesdouyin.com/share/note/7123456789012345678/"
        val shareSlides = "https://www.iesdouyin.com/share/slides/7123456789012345678/"
        val desktopVideo = "https://www.douyin.com/video/7123456789012345678"
        val nextShort = "https://v.douyin.com/next/"

        assertTrue(DouyinGallery.shouldStopShortLinkAt(shareVideo, captureShareHtml = false))
        assertFalse(DouyinGallery.shouldStopShortLinkAt(shareVideo, captureShareHtml = true))
        assertTrue(DouyinGallery.shouldStopShortLinkAt(shareNote, captureShareHtml = true))
        assertTrue(DouyinGallery.shouldStopShortLinkAt(shareSlides, captureShareHtml = true))
        assertTrue(DouyinGallery.shouldStopShortLinkAt(desktopVideo, captureShareHtml = true))
        assertFalse(DouyinGallery.shouldStopShortLinkAt(nextShort, captureShareHtml = false))
    }

    @Test
    fun `derives gallery kind from static motion and gif counts`() {
        assertEquals(MediaKind.GALLERY, DouyinGallery.mediaKindForCounts(3, 0, 0))
        assertEquals(MediaKind.LIVE_PHOTO, DouyinGallery.mediaKindForCounts(3, 3, 0))
        assertEquals(MediaKind.GIF, DouyinGallery.mediaKindForCounts(3, 0, 3))
        assertEquals(MediaKind.MIXED_GALLERY, DouyinGallery.mediaKindForCounts(3, 1, 0))
        assertEquals(MediaKind.MIXED_GALLERY, DouyinGallery.mediaKindForCounts(3, 0, 1))
    }

    @Test
    fun `motion photo composer accepts mp4 and quicktime containers`() {
        assertEquals(MimeTypes.VIDEO_MP4, MotionPhotoComposer.videoMimeType(File("motion.mp4")))
        assertEquals(MimeTypes.VIDEO_QUICK_TIME, MotionPhotoComposer.videoMimeType(File("motion.mov")))
        assertNull(MotionPhotoComposer.videoMimeType(File("motion.webm")))
    }

    @Test
    fun `motion photo output follows the required MP filename pattern`() {
        assertTrue(MotionPhotoComposer.hasCompliantFilename(File("01_MP.jpg")))
        assertTrue(MotionPhotoComposer.hasCompliantFilename(File("coverMP.jpeg")))
        assertFalse(MotionPhotoComposer.hasCompliantFilename(File("01_motion.jpg")))
        assertFalse(MotionPhotoComposer.hasCompliantFilename(File("01_MP.png")))
    }

    @Test
    fun `vivo live photo id uses timestamp token and reserved suffix`() {
        val identifier = VivoLivePhotoComposer.generateLivePhotoId(nowMs = 1_778_983_017_369L)

        assertTrue(identifier.matches(Regex("[0-9a-f]{28}")))
        assertTrue(identifier.startsWith("1778983017369"))
        assertTrue(identifier.endsWith("00000000"))
    }
}
