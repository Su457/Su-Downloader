package com.su.downloader.engine

import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.MediaKind
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DouyinWebResolverTest {
    private val shortUrl = "https://v.douyin.com/test/"
    private val noteUrl = "https://www.douyin.com/note/7123456789012345678"
    private val videoUrl = "https://www.douyin.com/video/7123456789012345678"
    private val video = """{"id":"7123456789012345678","videos":[{"urls":["https://example.com/video.mp4"],"width":1080,"height":1920}]}"""

    @Test
    fun `slideshow player does not override static images`() {
        val resolved = gallery("""{"url_list":["https://example.com/1.jpg"]},{"url_list":["https://example.com/2.jpg"]}""")
        val parsed = resolved.asParsedVideo(shortUrl)
        assertEquals(MediaKind.GALLERY, parsed.mediaKind)
        assertEquals(DownloadBackend.DOUYIN_GALLERY, parsed.downloadBackend)
        assertEquals(2, parsed.imageCount)
        assertTrue(parsed.formats.isEmpty())
        assertEquals(noteUrl, parsed.webpageUrl)
    }

    @Test
    fun `browser Live photos retain original image and motion candidates`() {
        val resolved = gallery("""{"displayImage":{"urlList":["https://example.com/1.jpg"]},"video":{"bitRateList":[{"playAddr":{"urlList":["https://example.com/1.mp4"]}}]}}""")
        val parsed = resolved.asParsedVideo(shortUrl)
        assertEquals(MediaKind.LIVE_PHOTO, parsed.mediaKind)
        assertEquals(1, parsed.motionCount)
        val assets = DouyinGallery.extractAssets(resolved.galleryDetail!!)
        assertEquals(listOf("https://example.com/1.jpg"), assets.single().imageCandidates)
        assertEquals(listOf("https://example.com/1.mp4"), assets.single().motionCandidates)
    }

    @Test
    fun `browser gif and mixed galleries keep distinct types`() {
        assertEquals(MediaKind.GIF, gallery("""{"urlList":["https://example.com/1.gif"]}""").asParsedVideo(shortUrl).mediaKind)
        assertEquals(MediaKind.MIXED_GALLERY, gallery("""{"urlList":["https://example.com/1.jpg"]},{"urlList":["https://example.com/2.jpg"],"video":{"playAddr":{"urlList":["https://example.com/2.mp4"]}}}""").asParsedVideo(shortUrl).mediaKind)
    }

    @Test
    fun `empty raw images do not hide hydrated browser images`() {
        val detail = JSONObject("""{"images":[],"imagePostInfo":{"images":[{"imageURL":{"urlList":["https://example.com/1.jpg"]}}]}}""")
        assertEquals(1, DouyinGallery.extractAssets(detail).size)
    }

    @Test
    fun `canonical download url reuses gallery resources from short link parse`() {
        val resolved = gallery("""{"url_list":["https://example.com/1.jpg"]}""").copy(webpageUrl = videoUrl)
        DouyinWebResolver.cacheResolvedMedia(shortUrl, resolved)
        assertSame(resolved.galleryDetail, DouyinWebResolver.cachedGalleryDetail(noteUrl))
    }

    @Test
    fun `ordinary portrait videos retain web download backend`() {
        val parsed = DouyinWebResolver.parsePayload(video, videoUrl, shortUrl).asParsedVideo(shortUrl)
        assertEquals(MediaKind.VIDEO, parsed.mediaKind)
        assertEquals(DownloadBackend.DOUYIN_WEB, parsed.downloadBackend)
        assertEquals(1080, parsed.bestVideoEdge)
    }

    @Test(expected = DouyinGallery.GalleryException::class)
    fun `short link redirected to note rejects DOM video`() {
        DouyinWebResolver.parsePayload(video, noteUrl, shortUrl)
    }

    @Test(expected = DouyinGallery.GalleryException::class)
    fun `known gallery missing resources never falls back to slideshow video`() {
        val payload = JSONObject(video).put("detail", JSONObject("""{"images":[{}]}"""))
        DouyinWebResolver.parsePayload(payload.toString(), videoUrl, shortUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun `short links reject recommended media with another final id`() {
        DouyinWebResolver.parsePayload(video.replace("7123456789012345678", "7999999999999999999"), videoUrl, shortUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun `gallery cannot use video info json download path`() {
        gallery("""{"url_list":["https://example.com/1.jpg"]}""")
            .writeInfoJson(File("must-not-be-created.json"), shortUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun `empty media id cannot be filled from the page url`() {
        DouyinWebResolver.parsePayload(JSONObject(video).put("id", "").toString(), videoUrl, shortUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun `short link without a known target rejects any player`() {
        DouyinWebResolver.parsePayload(video, "https://www.douyin.com/", shortUrl)
    }

    @Test
    fun `first work navigation stays locked across recommendation navigation`() {
        val target = DouyinWebResolver.TargetIdentity(shortUrl)
        target.observe("https://www.douyin.com/")
        assertEquals("", target.id)
        target.observe(videoUrl)
        target.observe("https://www.douyin.com/video/7999999999999999999")
        assertEquals(videoUrl, target.url)
        assertEquals("7123456789012345678", target.id)
    }

    @Test
    fun `explicit target cannot be replaced by a redirected work`() {
        val target = DouyinWebResolver.TargetIdentity(videoUrl)
        target.observe("https://www.douyin.com/video/7999999999999999999")
        assertEquals(videoUrl, target.url)
    }

    @Test(expected = IllegalStateException::class)
    fun `locked share target rejects a matching recommendation page and payload`() {
        val other = "7999999999999999999"
        DouyinWebResolver.parsePayload(video.replace("7123456789012345678", other),
            "https://www.douyin.com/video/$other", shortUrl, videoUrl)
    }

    @Test
    fun `locked target survives an id free page and pins the download url`() {
        val resolved = DouyinWebResolver.parsePayload(video, "https://www.douyin.com/", shortUrl, videoUrl)
        val parsed = resolved.asParsedVideo(shortUrl)
        assertEquals(videoUrl, parsed.webpageUrl)
        DouyinWebResolver.cacheResolvedMedia(shortUrl, resolved)
        assertSame(resolved, DouyinWebResolver.cachedMedia(videoUrl))
        assertNull(DouyinWebResolver.cachedMedia("https://www.douyin.com/"))
    }

    @Test(expected = DouyinGallery.GalleryException::class)
    fun `locked note target stays a gallery after an id free navigation`() {
        DouyinWebResolver.parsePayload(video, "https://www.douyin.com/", shortUrl, noteUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun `cache rejects resources belonging to another canonical target`() {
        val resolved = DouyinWebResolver.parsePayload(video, videoUrl, shortUrl)
        DouyinWebResolver.cacheResolvedMedia("https://www.douyin.com/video/7999999999999999999", resolved)
    }

    private fun gallery(images: String): DouyinWebResolver.ResolvedMedia {
        val root = JSONObject(video).put("mediaKind", "gallery").put("detail", JSONObject("""{
            "aweme_id":"7123456789012345678", "desc":"Gallery", "images":[$images]
        }"""))
        return DouyinWebResolver.parsePayload(root.toString(), noteUrl, shortUrl)
    }
}
