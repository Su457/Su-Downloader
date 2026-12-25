package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.MediaKind
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `mobile webview fallback normalizes video URLs before caching for download`() = runBlocking {
        val id = "7123456789012345659"
        val url = "https://www.douyin.com/video/$id"
        val watermarked = "https://aweme.snssdk.com/aweme/v1/playwm/?video_id=fixture&ratio=720p"
        val clean = watermarked.replace("/playwm/", "/play/")
        val cdn = "https://example.com/video.mp4?signature=fixture%2Fvalue%3D&ratio=720p"
        val audio = "https://example.com/audio/playwm/track.m4a"
        val payload = """{"id":"$id","videos":[{"urls":["$watermarked","$clean","$watermarked","$cdn"],"width":1280,"height":720}],"audios":[{"urls":["$audio"]}]}"""
        val resolved = checkNotNull(
            DouyinWebResolver.resolveWithFallback(url, DouyinWebResolver.TargetIdentity(url)) { page, _ ->
                if (page == url) error("Desktop page requires verification")
                DouyinWebResolver.parsePayload(payload, page, url)
            },
        )
        assertTrue(resolved.isFastMobile)
        assertEquals(listOf(clean, cdn), resolved.videos.single().urls)
        assertEquals(listOf(audio), resolved.audios.single().urls)
        try {
            DouyinWebResolver.cacheResolvedMedia(url, resolved)
            val cached = checkNotNull(DouyinWebResolver.cachedMedia(url))
            assertEquals(listOf(clean, cdn), cached.videos.single().urls)
            assertEquals(listOf(audio), cached.audios.single().urls)
        } finally {
            DouyinWebResolver.invalidateMedia(url, id)
        }
    }

    @Test
    fun `desktop webview payload also normalizes watermarked video addresses`() {
        val watermarked = "https://aweme.snssdk.com/aweme/v1/playwm/?video_id=fixture"
        val resolved = DouyinWebResolver.parsePayload(
            video.replace("https://example.com/video.mp4", watermarked), videoUrl, videoUrl,
        )
        assertEquals(
            "https://aweme.snssdk.com/aweme/v1/play/?video_id=fixture",
            resolved.videos.single().urls.single(),
        )
    }

    @Test
    fun `parsing locks mobile redirects to the requested work on trusted hosts only`() {
        val target = DouyinWebResolver.TargetIdentity(shortUrl, normalizeMobileHost = true)
        target.observe("https://m.douyin.com.example.com/video/7999999999999999999")
        assertNull(target.canonicalVideoUrl)
        target.observe("https://m.douyin.com/share/video/7123456789012345678/")
        assertEquals(videoUrl, target.canonicalVideoUrl)
        target.observe("https://www.douyin.com/video/7999999999999999999")
        assertEquals(videoUrl, target.canonicalVideoUrl)
        val note = DouyinWebResolver.TargetIdentity("https://m.douyin.com/note/7123456789012345678", normalizeMobileHost = true)
        assertTrue(note.isGallery)
        assertNull(note.canonicalVideoUrl)
    }

    @Test
    fun `parsing keeps desktop HD and separate audio ahead of mobile fallback`() = runBlocking {
        val target = DouyinWebResolver.TargetIdentity(shortUrl)
        target.observe("https://www.iesdouyin.com/share/video/7123456789012345678/")
        val hd = DouyinWebResolver.parsePayload(
            """{"id":"7123456789012345678","videos":[{"urls":["https://example.com/4k.mp4"],"width":2160,"height":3840}],
                "audios":[{"urls":["https://example.com/audio.m4a"]}]}""", videoUrl, shortUrl,
        )
        val pages = mutableListOf<String>()
        val result = DouyinWebResolver.resolveWithFallback(shortUrl, target) { page, _ ->
            pages += page
            hd
        }
        assertEquals(listOf(videoUrl), pages)
        assertSame(hd, result)
        assertEquals(2160, hd.asParsedVideo(shortUrl).bestVideoEdge)
        assertEquals(1, hd.audios.size)
    }

    @Test
    fun `local desktop timeout tries the locked mobile work and keeps download headers`() = runBlocking {
        val target = DouyinWebResolver.TargetIdentity(shortUrl)
        val pages = mutableListOf<String>()
        val result = DouyinWebResolver.resolveWithFallback(shortUrl, target, desktopTimeoutMs = 30) { page, agent ->
            pages += page
            if (page == shortUrl) {
                target.observe(videoUrl)
                target.observe("https://www.douyin.com/video/7999999999999999999")
                awaitCancellation()
            }
            assertEquals(DouyinGallery.USER_AGENT, agent)
            DouyinWebResolver.parsePayload(video, page, shortUrl, target.url)
        }
        assertEquals(listOf(shortUrl, "https://www.iesdouyin.com/share/video/7123456789012345678/"), pages)
        assertEquals(DouyinGallery.USER_AGENT, result?.userAgent)
        assertEquals(videoUrl, result?.canonicalUrl)
    }

    @Test
    fun `both web timeouts allow extractor fallback`() = runBlocking {
        val target = DouyinWebResolver.TargetIdentity(videoUrl)
        var attempts = 0
        val result = DouyinWebResolver.resolveWithFallback(videoUrl, target, 25, 25) { _, _ ->
            attempts++
            awaitCancellation()
        }
        assertNull(result)
        assertEquals(2, attempts)
    }

    @Test
    fun `desktop page failure tries mobile immediately and preserves a cached HD download`() = runBlocking {
        val url = "https://www.douyin.com/video/7123456789012345611"
        val payload = video.replace("7123456789012345678", "7123456789012345611")
        val desktop = DouyinWebResolver.parsePayload(payload, url, url)
        val target = DouyinWebResolver.TargetIdentity(url)
        val mobile = DouyinWebResolver.resolveWithFallback(url, target) { page, _ ->
            if (page == url) throw IllegalStateException("HTTP 403")
            DouyinWebResolver.parsePayload(payload.replace("1080", "720"), page, url)
        }
        val otherShare = "https://v.douyin.com/another/"
        DouyinWebResolver.cacheResolvedMedia(url, desktop)
        assertSame(desktop, DouyinWebResolver.cacheResolvedMedia(otherShare, checkNotNull(mobile)))
        assertSame(desktop, DouyinWebResolver.cachedMedia(url))
        assertSame(desktop, DouyinWebResolver.cachedMedia(otherShare))
    }

    @Test(expected = DouyinGallery.GalleryException::class)
    fun `gallery identified by page metadata cannot fall through to a video extractor`() {
        runBlocking {
            val target = DouyinWebResolver.TargetIdentity(videoUrl)
            DouyinWebResolver.resolveWithFallback(videoUrl, target, desktopTimeoutMs = 25) { page, _ ->
                assertEquals(videoUrl, page)
                target.markGallery()
                awaitCancellation()
            }
        }
    }

    @Test
    fun `outer timeout cancels the entire parse`() = runBlocking {
        val target = DouyinWebResolver.TargetIdentity(videoUrl)
        var attempts = 0
        withTimeoutOrNull(50) {
            DouyinWebResolver.resolveWithFallback(videoUrl, target) { _, _ ->
                attempts++
                awaitCancellation()
            }
            error("outer timeout was swallowed")
        }
        assertEquals(1, attempts)
    }

    @Test(expected = CancellationException::class)
    fun `manual cancellation never starts fallback`() {
        runBlocking {
            DouyinWebResolver.resolveWithFallback(videoUrl, DouyinWebResolver.TargetIdentity(videoUrl)) { page, _ ->
                assertEquals(videoUrl, page)
                throw CancellationException("cancel")
            }
        }
    }

    @Test(expected = DouyinGallery.GalleryException::class)
    fun `timed out note cannot enter a video fallback`() {
        runBlocking {
            val target = DouyinWebResolver.TargetIdentity(shortUrl)
            target.observe(noteUrl)
            DouyinWebResolver.resolveWithFallback(shortUrl, target, desktopTimeoutMs = 25) { page, _ ->
                assertEquals(shortUrl, page)
                awaitCancellation()
            }
        }
    }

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

    @Test
    fun `desktop user agent mirrors current WebView Chrome major version with safe fallback`() {
        val expected = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/156.0.0.0 Safari/537.36"
        val fallback = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        assertEquals(
            expected,
            DouyinWebResolver.desktopUserAgent(
                "Mozilla/5.0 (Linux; Android 15; V2408A) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Version/4.0 Chrome/156.0.8078.47 Mobile Safari/537.36",
            ),
        )
        assertEquals(fallback, DouyinWebResolver.desktopUserAgent(null))
        assertEquals(fallback, DouyinWebResolver.desktopUserAgent("WebKit/537.36"))
        assertEquals(fallback, DouyinWebResolver.desktopUserAgent("Chrome/99.0.0.0"))
        assertEquals(fallback, DouyinWebResolver.desktopUserAgent("Chrome/1000.0.0.0"))
    }

    @Test
    fun `dynamic desktop UA cache entry takes precedence over mobile fallback`() {
        val id = "7123456789012345622"
        val url = "https://www.douyin.com/video/$id"
        val payload = video.replace("7123456789012345678", id)
        val dynamicUa = DouyinWebResolver.desktopUserAgent("Chrome/156.0.8078.47")
        val desktop = DouyinWebResolver.parsePayload(payload, url, url).copy(userAgent = dynamicUa)
        val mobile = DouyinWebResolver.parsePayload(payload.replace("1080", "720"), url, url)
            .copy(userAgent = DouyinGallery.USER_AGENT)
        val otherShare = "https://v.douyin.com/dynamic-ua-check/"
        DouyinWebResolver.cacheResolvedMedia(url, desktop)
        assertSame(desktop, DouyinWebResolver.cacheResolvedMedia(otherShare, mobile))
        assertEquals(dynamicUa, DouyinWebResolver.cachedMedia(otherShare)?.userAgent)
    }

    @Test
    fun `off-target url detection flags redirected ids and feed pages without flagging target or blank`() {
        val id = "7123456789012345678"
        assertFalse(DouyinWebResolver.isOffTargetUrl("", id))
        assertFalse(DouyinWebResolver.isOffTargetUrl("about:blank", id))
        assertFalse(DouyinWebResolver.isOffTargetUrl(videoUrl, ""))
        assertFalse(DouyinWebResolver.isOffTargetUrl(videoUrl, id))
        assertFalse(DouyinWebResolver.isOffTargetUrl("https://www.iesdouyin.com/share/video/$id/", id))
        assertTrue(DouyinWebResolver.isOffTargetUrl("https://www.douyin.com/video/7999999999999999999", id))
        assertTrue(DouyinWebResolver.isOffTargetUrl("https://www.douyin.com/", id))
        assertTrue(DouyinWebResolver.isOffTargetUrl("https://www.douyin.com/discover/", id))
        assertTrue(DouyinWebResolver.isOffTargetUrl("https://www.douyin.com/jingxuan", id))
        assertTrue(DouyinWebResolver.isOffTargetUrl("https://douyin.com/recommend", id))
    }

    @Test
    fun `desktop reload decision respects thresholds, max-once, gallery, verification, and mobile guards`() {
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.OFF_TARGET_PAGE,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = true,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = true,
                elapsedSinceLoadMs = 4_999L, elapsedSinceFinishMs = null,
            ),
        )
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.NO_TARGET_AFTER_FINISH,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 9_000L, elapsedSinceFinishMs = 8_000L,
            ),
        )
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.NO_FINISH,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = true, hasTarget = true, offTargetPage = false,
                elapsedSinceLoadMs = 12_000L, elapsedSinceFinishMs = null,
            ),
        )
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.PENDING_AFTER_FINISH,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = true, offTargetPage = false,
                elapsedSinceLoadMs = 11_000L, elapsedSinceFinishMs = 10_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = true, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 15_000L, elapsedSinceFinishMs = 10_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = true,
                elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = true,
                isGallery = false, hasTarget = false, offTargetPage = true,
                elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = false, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = true,
                elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
    }

    @Test
    fun `silent verify shell diagnostic matches only confirmed stuck shells`() {
        fun diag(
            page: String = "video_match",
            ready: String = "interactive",
            player: String = "none",
            router: Int = 0,
            render: Int = 1,
            videos: Int = 0,
            verify: String = "iframe",
            detail: String = "none",
            detailCount: Int = 0,
        ): JSONObject = JSONObject()
            .put("page", page)
            .put("ready", ready)
            .put("player", player)
            .put("router", router)
            .put("render", render)
            .put("videos", videos)
            .put("verify", verify)
            .put("detail", detail)
            .put("detailCount", detailCount)

        assertTrue(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag()))
        assertTrue(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(page = "note_match", render = 0, verify = "dom")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(null))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(page = "home")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(page = "video_other")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(ready = "loading")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(ready = "complete")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(player = "match")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(router = 1)))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(render = 2)))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(videos = 1)))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(detail = "pending")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(detail = "done")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(detailCount = 1)))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(verify = "none")))
        assertFalse(DouyinWebResolver.isSilentVerifyShellDiagnostic(diag(verify = "route")))
    }

    @Test
    fun `silent verify shell probing respects timing interval and eligibility guards`() {
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 3_499L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertTrue(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 3_500L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = 1_499L,
            ),
        )
        assertTrue(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = 1_500L,
            ),
        )
        assertTrue(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = true, hasTarget = true,
                elapsedSinceLoadMs = 3_500L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = true,
                elapsedSinceLoadMs = 3_500L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = false, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = true,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null, elapsedSinceLastProbeMs = null,
            ),
        )
        assertFalse(
            DouyinWebResolver.shouldProbeSilentVerifyShell(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = 0L, elapsedSinceLastProbeMs = null,
            ),
        )
    }

    @Test
    fun `desktop reload triggers silent verify shell early only when confirmed and falls back to noFinish`() {
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.SILENT_VERIFY_SHELL,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 1_500L,
            ),
        )
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.SILENT_VERIFY_SHELL,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = true, hasTarget = true, offTargetPage = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 1_500L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 4_999L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 1_500L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 1_499L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = 0L,
                silentVerifyShellConfirmedMs = 1_500L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = true, offTargetPage = false,
                elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 1_500L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 6_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 2_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = true,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 6_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 2_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopReload(
                isDesktop = false, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 6_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 2_000L,
            ),
        )
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.NO_FINISH,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 12_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = null,
            ),
        )
        assertEquals(
            DouyinWebResolver.DesktopReloadReason.NO_FINISH,
            DouyinWebResolver.decideDesktopReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, offTargetPage = false,
                elapsedSinceLoadMs = 12_000L, elapsedSinceFinishMs = null,
                silentVerifyShellConfirmedMs = 1_499L,
            ),
        )
    }

    @Test
    fun `early fail triggers only after reload for non-gallery desktop videos without target`() {
        assertEquals(
            "offTargetAfterReload",
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false, hasLockedTargetId = true,
                offTargetPage = true, elapsedSinceLoadMs = 5_000L, elapsedSinceFinishMs = null,
            ),
        )
        assertEquals(
            "noTargetAfterReload",
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false, hasLockedTargetId = true,
                offTargetPage = false, elapsedSinceLoadMs = 11_000L, elapsedSinceFinishMs = 10_000L,
            ),
        )
        assertEquals(
            "noFinishAfterReload",
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false, hasLockedTargetId = true,
                offTargetPage = false, elapsedSinceLoadMs = 15_000L, elapsedSinceFinishMs = null,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = false, hasVerification = false,
                isGallery = false, hasTarget = false, hasLockedTargetId = true,
                offTargetPage = true, elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = true, hasTarget = false, hasLockedTargetId = true,
                offTargetPage = false, elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = true, hasLockedTargetId = true,
                offTargetPage = false, elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = true,
                isGallery = false, hasTarget = false, hasLockedTargetId = true,
                offTargetPage = true, elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
        assertNull(
            DouyinWebResolver.decideDesktopEarlyFailAfterReload(
                isDesktop = true, alreadyReloaded = true, hasVerification = false,
                isGallery = false, hasTarget = false, hasLockedTargetId = false,
                offTargetPage = true, elapsedSinceLoadMs = 20_000L, elapsedSinceFinishMs = 15_000L,
            ),
        )
    }

    @Test
    fun `page finished callback after reload is ignored until the new navigation starts`() {
        assertTrue(DouyinWebResolver.shouldAcceptPageFinished(reloaded = false, reloadNavStarted = false))
        assertFalse(DouyinWebResolver.shouldAcceptPageFinished(reloaded = true, reloadNavStarted = false))
        assertTrue(DouyinWebResolver.shouldAcceptPageFinished(reloaded = true, reloadNavStarted = true))
    }

    @Test
    fun `extractRouterDataJson handles nested braces script tags and trailing semicolon`() {
        val html = """
            <html><head><script>
            window._ROUTER_DATA = {"loaderData":{"video":{"desc":"hi </script> \"quoted\" }","nested":{"ok":true}}}};
            </script></head></html>
        """.trimIndent()
        val json = DouyinWebResolver.extractRouterDataJson(html)
        val parsed = JSONObject(checkNotNull(json))
        assertEquals(
            "hi </script> \"quoted\" }",
            parsed.getJSONObject("loaderData").getJSONObject("video").getString("desc"),
        )
        assertNull(DouyinWebResolver.extractRouterDataJson("<html>no router</html>"))
    }

    @Test
    fun `parseMobileShareHtml rewrites playwm scales 720p and marks fast result`() {
        val id = "7667649097540619556"
        val html = """
            <script>window._ROUTER_DATA = {"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{
              "aweme_id":"$id",
              "aweme_type":4,
              "desc":"4K 测试视频",
              "author":{"nickname":"测试作者"},
              "video":{
                "width":3840,
                "height":2160,
                "duration":22336,
                "cover":{"url_list":["https://p26.douyinpic.com/cover.webp"]},
                "play_addr":{"url_list":["https://aweme.snssdk.com/aweme/v1/playwm/?line=0&ratio=720p&video_id=abc"]}
              }
            }]}}}}</script>
        """.trimIndent()
        val resolved = DouyinWebResolver.parseMobileShareHtml(
            html,
            "https://www.iesdouyin.com/share/video/$id/",
            "https://v.douyin.com/QAXvJd9HObI/",
            "https://www.douyin.com/video/$id",
        )
        assertEquals(id, resolved.id)
        assertTrue(resolved.isFastMobile)
        assertEquals(DouyinGallery.USER_AGENT, resolved.userAgent)
        assertEquals(
            "https://aweme.snssdk.com/aweme/v1/play/?line=0&ratio=720p&video_id=abc",
            resolved.videos.single().urls.single(),
        )
        assertEquals(1280, resolved.videos.single().width)
        assertEquals(720, resolved.videos.single().height)
        val parsed = resolved.asParsedVideo("https://v.douyin.com/QAXvJd9HObI/")
        assertEquals(720, parsed.bestVideoEdge)
        assertTrue(parsed.douyinFastResult)
    }

    @Test(expected = IllegalStateException::class)
    fun `parseMobileShareHtml rejects mismatched aweme id`() {
        val html = """
            <script>window._ROUTER_DATA = {"loaderData":{"p":{"videoInfoRes":{"item_list":[{
              "aweme_id":"7999999999999999999","video":{"play_addr":{"url_list":["https://example.com/playwm/?ratio=720p"]}}
            }]}}}}</script>
        """.trimIndent()
        DouyinWebResolver.parseMobileShareHtml(
            html,
            "https://www.iesdouyin.com/share/video/7123456789012345678/",
            shortUrl,
            videoUrl,
        )
    }

    @Test
    fun `parseMobileShareHtml handles gallery with images and defers empty gallery`() {
        val id = "7123456789012345678"
        val withImages = """
            <script>window._ROUTER_DATA = {"loaderData":{"p":{"videoInfoRes":{"item_list":[{
              "aweme_id":"$id","aweme_type":68,"desc":"图集",
              "author":{"nickname":"作者"},
              "images":[{"url_list":["https://example.com/1.jpg"]}]
            }]}}}}</script>
        """.trimIndent()
        val galleryResolved = DouyinWebResolver.parseMobileShareHtml(
            withImages,
            "https://www.iesdouyin.com/share/note/$id/",
            shortUrl,
            "https://www.douyin.com/note/$id",
        )
        assertFalse(galleryResolved.isFastMobile)
        assertEquals(MediaKind.GALLERY, galleryResolved.asParsedVideo(shortUrl).mediaKind)
        assertFalse(galleryResolved.asParsedVideo(shortUrl).douyinFastResult)

        val emptyGallery = """
            <script>window._ROUTER_DATA = {"loaderData":{"p":{"videoInfoRes":{"item_list":[{
              "aweme_id":"$id","aweme_type":68,"desc":"图集","images":[]
            }]}}}}</script>
        """.trimIndent()
        val error = runCatching {
            DouyinWebResolver.parseMobileShareHtml(
                emptyGallery,
                "https://www.iesdouyin.com/share/note/$id/",
                shortUrl,
                "https://www.douyin.com/note/$id",
            )
        }.exceptionOrNull()
        assertEquals("gallery-hydration-required", error?.message)
    }

    @Test
    fun `fast cache entry is skipped for HD lookup and overwritten by HD upgrade`() {
        val id = "7123456789012345999"
        val url = "https://www.douyin.com/video/$id"
        val payload = video.replace("7123456789012345678", id)
        val fast = DouyinWebResolver.parsePayload(payload.replace("1080", "720"), url, url)
            .copy(userAgent = DouyinGallery.USER_AGENT, isFastMobile = true)
        val hd = DouyinWebResolver.parsePayload(payload, url, url)
        DouyinWebResolver.cacheResolvedMedia(url, fast)
        assertSame(fast, DouyinWebResolver.cachedMedia(url, allowFastMobile = true))
        assertNull(DouyinWebResolver.cachedMedia(url, allowFastMobile = false))
        DouyinWebResolver.cacheResolvedMedia(url, hd)
        assertSame(hd, DouyinWebResolver.cachedMedia(url, allowFastMobile = false))
        assertSame(hd, DouyinWebResolver.cachedMedia(url, allowFastMobile = true))
    }

    @Test
    fun `download resolve in HD mode reuses cached mobile fallback without WebView`() = runBlocking {
        val id = "7123456789012345888"
        val url = "https://www.douyin.com/video/$id"
        val payload = video.replace("7123456789012345678", id)
        val fast = DouyinWebResolver.parsePayload(payload.replace("1080", "720"), url, url)
            .copy(userAgent = DouyinGallery.USER_AGENT, isFastMobile = true)
        DouyinWebResolver.cacheResolvedMedia(url, fast)

        val resolved = DouyinWebResolver.resolve(
            url,
            AppConfig(douyinParseMode = AppConfig.DOUYIN_PARSE_MODE_HD),
            parseTarget = null,
        )
        assertSame(fast, resolved)
    }

    @Test
    fun `fast mode reuses prefetched share html directly with zero network calls`() = runBlocking {
        val id = "7123456789012345777"
        val shareShort = "https://v.douyin.com/prefetch-fast-test/"
        val shareUrl = "https://www.iesdouyin.com/share/video/$id/?from_ssr=1&share_sign=sig"
        val html = """
            <script>window._ROUTER_DATA = {"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{
              "aweme_id":"$id",
              "aweme_type":4,
              "desc":"预取极速视频",
              "author":{"nickname":"作者"},
              "video":{
                "width":1280,
                "height":720,
                "duration":12000,
                "cover":{"url_list":["https://p26.douyinpic.com/cover.webp"]},
                "play_addr":{"url_list":["https://aweme.snssdk.com/aweme/v1/playwm/?line=0&ratio=720p&video_id=xyz"]}
              }
            }]}}}}</script>
        """.trimIndent()
        val target = DouyinWebResolver.TargetIdentity(shareShort, normalizeMobileHost = true)
        target.observe(shareUrl)

        val resolved = DouyinWebResolver.resolve(
            shareShort,
            AppConfig(douyinParseMode = AppConfig.DOUYIN_PARSE_MODE_FAST),
            parseTarget = target,
            prefetchedFastPage = DouyinGallery.PreflightSharePage(shareUrl, html),
        )
        assertEquals(id, resolved.id)
        assertTrue(resolved.isFastMobile)
        assertEquals(720, resolved.videos.single().height)
        assertSame(resolved, DouyinWebResolver.cachedMedia("https://www.douyin.com/video/$id"))
    }

    private fun gallery(images: String): DouyinWebResolver.ResolvedMedia {
        val root = JSONObject(video).put("mediaKind", "gallery").put("detail", JSONObject("""{
            "aweme_id":"7123456789012345678", "desc":"Gallery", "images":[$images]
        }"""))
        return DouyinWebResolver.parsePayload(root.toString(), noteUrl, shortUrl)
    }
}
