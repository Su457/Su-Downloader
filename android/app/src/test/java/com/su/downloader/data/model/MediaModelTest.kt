package com.su.downloader.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaModelTest {

    @Test
    fun `animated gif remains a single yt-dlp media item`() {
        assertFalse(MediaKind.ANIMATED_GIF.isGallery)
        assertEquals(DownloadBackend.YTDLP, DownloadBackend.from("YTDLP", "Twitter", MediaKind.ANIMATED_GIF))
    }

    @Test
    fun `old douyin gallery snapshot infers its legacy backend`() {
        assertTrue(MediaKind.LIVE_PHOTO.isGallery)
        assertEquals(
            DownloadBackend.DOUYIN_GALLERY,
            DownloadBackend.from("", "Douyin", MediaKind.LIVE_PHOTO),
        )
        assertEquals(
            DownloadBackend.YTDLP,
            DownloadBackend.from("", "Twitter", MediaKind.ANIMATED_GIF),
        )
    }
}
