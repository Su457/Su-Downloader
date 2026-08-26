package com.su.downloader.engine

import com.su.downloader.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TwitterMediaTest {

    @Test
    fun `recognizes x and twitter status links only`() {
        assertEquals(
            "2092181048792678613",
            TwitterMedia.statusIdFromUrl("https://x.com/aestheticzhub/status/2092181048792678613"),
        )
        assertEquals(
            "2092137397852975360",
            TwitterMedia.statusIdFromUrl("https://twitter.com/i/web/status/2092137397852975360"),
        )
        assertNull(TwitterMedia.statusIdFromUrl("https://example.com/user/status/2092137397852975360"))
    }

    @Test
    fun `syndication token matches x frontend algorithm`() {
        assertEquals("52ks3o9uzup", TwitterMedia.syndicationToken("2092181048792678613"))
        assertEquals("52kn5y6adfh", TwitterMedia.syndicationToken("2092137397852975360"))
    }

    @Test
    fun `classifies all requested x collection shapes`() {
        assertEquals(MediaKind.GALLERY, TwitterMedia.mediaKindForCounts(1, 0))
        assertEquals(MediaKind.GALLERY, TwitterMedia.mediaKindForCounts(4, 0))
        assertEquals(MediaKind.MULTI_VIDEO, TwitterMedia.mediaKindForCounts(0, 2))
        assertEquals(MediaKind.MIXED_MEDIA, TwitterMedia.mediaKindForCounts(2, 2))
        assertNull(TwitterMedia.mediaKindForCounts(0, 1))
    }

}
