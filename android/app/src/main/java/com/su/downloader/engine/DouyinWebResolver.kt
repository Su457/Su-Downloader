package com.su.downloader.engine

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.FormatInfo
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedVideo
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads the media formats already exposed to Douyin's desktop Web player.
 *
 * This mirrors the Windows Playwright resolver, but reuses Android System WebView and its
 * first-party cookie jar. No JavaScript bridge is exposed to the remote page.
 */
object DouyinWebResolver {
    private const val TAG = "DouyinWebResolver"
    private const val TIMEOUT_MS = 45_000L
    private const val MOBILE_TIMEOUT_MS = 8_000L
    private const val VERIFICATION_GRACE_MS = 8_000L
    private const val CACHE_TTL_MS = 10L * 60L * 1000L
    private const val POLL_INTERVAL_MS = 450L
    private val mobileHost = Regex("^https?://m\\.douyin\\.com(?=/)", RegexOption.IGNORE_CASE)
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    internal data class MediaFormat(
        val urls: List<String>,
        val width: Int,
        val height: Int,
        val fps: Double,
        val bitrate: Long,
        val filesize: Long,
        val isH265: Boolean,
        val gearName: String,
        val sampleRate: Int,
        val channels: Int,
    )

    internal data class ResolvedMedia(
        val id: String,
        val title: String,
        val author: String,
        val durationSeconds: Long,
        val thumbnail: String,
        val webpageUrl: String,
        val videos: List<MediaFormat>,
        val audios: List<MediaFormat>,
        val galleryDetail: JSONObject? = null,
        val userAgent: String = USER_AGENT,
    ) {
        val canonicalUrl: String
            get() = "https://www.douyin.com/${if (galleryDetail != null) "note" else "video"}/$id"

        fun asParsedVideo(originalUrl: String): ParsedVideo {
            galleryDetail?.let { detail ->
                return DouyinGallery.parsedVideo(detail, DouyinGallery.extractAssets(detail), originalUrl)
            }
            val formats = videos.mapIndexed { index, item ->
                FormatInfo(
                    formatId = "douyin-v-${item.height}p-${item.fps.toInt()}fps-${index + 1}",
                    height = item.height,
                    width = item.width,
                    fps = item.fps,
                    ext = "mp4",
                    filesize = item.filesize,
                    vcodec = if (item.isH265) "hevc" else "h264",
                    acodec = if (audios.isEmpty()) "aac" else "none",
                )
            }.sortedWith(
                compareByDescending<FormatInfo> {
                    minOf(it.width, it.height).takeIf { edge -> edge > 0 } ?: it.height
                }.thenByDescending { it.fps }.thenByDescending { it.filesize },
            )
            val audioSize = audios.maxOfOrNull { it.filesize } ?: 0L
            return ParsedVideo(
                id = id,
                title = title,
                uploader = author.ifBlank { "未知作者" },
                duration = durationSeconds,
                thumbnail = thumbnail,
                webpageUrl = canonicalUrl,
                site = "Douyin",
                formats = formats,
                estimatedSize = (formats.firstOrNull()?.filesize ?: 0L) + audioSize,
                bestVideoEdge = formats.maxOfOrNull {
                    minOf(it.width, it.height).takeIf { edge -> edge > 0 } ?: it.height
                } ?: 0,
                mediaKind = MediaKind.VIDEO,
                downloadBackend = DownloadBackend.DOUYIN_WEB,
                sourceExtension = "mp4",
                videoCount = 1,
            )
        }

        fun writeInfoJson(file: File, originalUrl: String, maxVideoEdge: Int? = null) {
            check(galleryDetail == null) { "图集必须使用图集下载流程" }
            val headers = JSONObject()
                .put("User-Agent", userAgent)
                .put("Referer", webpageUrl)
            val hasSeparateAudio = audios.any { it.urls.isNotEmpty() }
            val formats = JSONArray()
            val eligibleVideos = videos.filter { item ->
                maxVideoEdge == null || item.videoEdge() <= maxVideoEdge
            }.ifEmpty { videos }
            eligibleVideos.forEachIndexed { index, item ->
                val mediaUrl = item.urls.firstOrNull() ?: return@forEachIndexed
                formats.put(
                    JSONObject()
                        .put("format_id", "douyin-v-${item.height}p-${item.fps.toInt()}fps-${index + 1}")
                        .put("format_note", item.gearName.ifBlank { "Douyin web HD" })
                        .put("url", mediaUrl)
                        .put("ext", "mp4")
                        .put("protocol", Uri.parse(mediaUrl).scheme ?: "https")
                        .put("width", item.width)
                        .put("height", item.height)
                        .put("fps", item.fps)
                        .put("tbr", item.bitrate.takeIf { it > 0L }?.div(1000.0) ?: JSONObject.NULL)
                        .put("filesize", item.filesize.takeIf { it > 0L } ?: JSONObject.NULL)
                        .put("vcodec", if (item.isH265) "hevc" else "h264")
                        .put("acodec", if (hasSeparateAudio) "none" else "aac")
                        .put("http_headers", JSONObject(headers.toString())),
                )
            }
            audios.forEachIndexed { index, item ->
                val mediaUrl = item.urls.firstOrNull() ?: return@forEachIndexed
                formats.put(
                    JSONObject()
                        .put("format_id", "douyin-a-${item.bitrate}-${index + 1}")
                        .put("format_note", "Douyin web audio")
                        .put("url", mediaUrl)
                        .put("ext", "m4a")
                        .put("protocol", Uri.parse(mediaUrl).scheme ?: "https")
                        .put("abr", item.bitrate.takeIf { it > 0L }?.div(1000.0) ?: JSONObject.NULL)
                        .put("filesize", item.filesize.takeIf { it > 0L } ?: JSONObject.NULL)
                        .put("asr", item.sampleRate.takeIf { it > 0 } ?: JSONObject.NULL)
                        .put("vcodec", "none")
                        .put("acodec", "aac")
                        .put("http_headers", JSONObject(headers.toString())),
                )
            }
            check(formats.length() > 0) { "抖音网页播放器没有返回可下载的视频地址" }
            val root = JSONObject()
                .put("_type", "video")
                .put("id", id)
                .put("title", title)
                .put("uploader", author)
                .put("duration", durationSeconds)
                .put("thumbnail", thumbnail)
                .put("description", title)
                .put("webpage_url", webpageUrl)
                .put("original_url", originalUrl)
                .put("extractor", "DouyinWeb")
                .put("extractor_key", "DouyinWeb")
                .put("http_headers", headers)
                .put("formats", formats)
            file.parentFile?.mkdirs()
            file.writeText(root.toString(), Charsets.UTF_8)
        }
    }

    private data class Cached(val media: ResolvedMedia, val expiresAt: Long)
    private val cacheLock = Any()
    private val cache = LinkedHashMap<String, Cached>(8, 0.75f, true)
    fun supports(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "douyin.com" || host.endsWith(".douyin.com") ||
            host == "iesdouyin.com" || host.endsWith(".iesdouyin.com")
    }

    internal suspend fun tryParse(
        url: String,
        config: AppConfig,
        parseTarget: TargetIdentity? = null,
        timing: DouyinParseTiming? = null,
    ): ParsedVideo? {
        if (!supports(url)) return null
        return try {
            resolve(url, config, parseTarget, timing).asParsedVideo(url)
        } catch (error: CancellationException) {
            throw error
        } catch (error: DouyinGallery.GalleryException) {
            throw error
        } catch (error: Exception) {
            coroutineContext.ensureActive()
            Log.w(TAG, "WebView parse failed; falling back to yt-dlp: ${error.message}")
            null
        }
    }

    internal suspend fun resolve(
        url: String,
        @Suppress("UNUSED_PARAMETER") config: AppConfig,
        parseTarget: TargetIdentity? = null,
        timing: DouyinParseTiming? = null,
    ): ResolvedMedia {
        require(supports(url)) { "不是有效的抖音链接" }
        val target = parseTarget ?: TargetIdentity(url)
        val cached = parseTarget?.canonicalVideoUrl?.let(::cachedMedia) ?: cachedMedia(url)
        if (cached != null && (target.id.isBlank() || cached.id == target.id) &&
            (!target.isGallery || cached.galleryDetail != null)
        ) {
            timing?.begin("webCache")
            return cached
        }
        val media = if (parseTarget == null) {
            withTimeout(TIMEOUT_MS) { loadInWebView(url, target, USER_AGENT, allowFallback = false) }
        } else {
            resolveWithFallback(url, target) { pageUrl, agent ->
                val mobile = agent == DouyinGallery.USER_AGENT
                if (mobile) Log.d(TAG, "Trying Douyin mobile share page")
                val attempt = timing?.startWeb(if (mobile) "mobile" else "desktop")
                try {
                    loadInWebView(pageUrl, target, agent, allowFallback = true, timing = attempt).also {
                        attempt?.outcome = "ok"
                    }
                } catch (e: CancellationException) {
                    attempt?.outcome = if (e is TimeoutCancellationException) "timeout" else "cancelled"
                    throw e
                }
            } ?: error("网页未返回可用的抖音视频")
        }
        coroutineContext.ensureActive()
        return cacheResolvedMedia(url, media)
    }

    internal suspend fun resolveWithFallback(
        url: String,
        target: TargetIdentity,
        desktopTimeoutMs: Long = TIMEOUT_MS,
        mobileTimeoutMs: Long = MOBILE_TIMEOUT_MS,
        load: suspend (String, String) -> ResolvedMedia,
    ): ResolvedMedia? {
        // Keep the full HD window. Parent cancellation must stop both attempts.
        val desktopUrl = if (target.url != url) target.canonicalVideoUrl ?: url else url
        suspend fun attempt(page: String, agent: String, timeoutMs: Long): ResolvedMedia? {
            val media = try {
                withTimeoutOrNull(timeoutMs) { load(page, agent) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DouyinGallery.GalleryException) {
                throw error
            } catch (error: Exception) {
                if (target.isGallery) throw DouyinGallery.GalleryException("抖音图集网页加载失败", error)
                null
            }
            coroutineContext.ensureActive()
            if (target.isGallery && media?.galleryDetail == null) {
                throw DouyinGallery.GalleryException("抖音图集网页未返回图片资源")
            }
            return media
        }
        val desktop = attempt(desktopUrl, USER_AGENT, desktopTimeoutMs)
        if (desktop != null) return desktop
        if (target.id.isBlank()) return null

        val mobileUrl = "https://www.iesdouyin.com/share/video/${target.id}/"
        val mobile = attempt(mobileUrl, DouyinGallery.USER_AGENT, mobileTimeoutMs)
        return mobile?.copy(userAgent = DouyinGallery.USER_AGENT)
    }

    internal fun cachedMedia(url: String): ResolvedMedia? = synchronized(cacheLock) {
        val now = System.currentTimeMillis()
        cache.entries.removeAll { it.value.expiresAt <= now }
        cache[url]?.media?.takeIf { media ->
            extractVideoId(url).let { it.isBlank() || it == media.id }
        }
    }

    internal fun cacheResolvedMedia(url: String, media: ResolvedMedia): ResolvedMedia {
        check(media.id.matches(Regex("\\d+"))) { "浏览器没有返回有效的作品 ID" }
        check(listOf(url, media.webpageUrl).all { candidate ->
            extractVideoId(candidate).let { it.isBlank() || it == media.id }
        }) { "不能缓存与目标作品不一致的资源" }
        return synchronized(cacheLock) {
            // A second share link can resolve while an HD download is still queued.
            // Keep the desktop formats available under the queue's canonical URL.
            val now = System.currentTimeMillis()
            val cached = cache[media.canonicalUrl]?.takeIf {
                media.galleryDetail == null && media.userAgent == DouyinGallery.USER_AGENT &&
                    it.expiresAt > now && it.media.userAgent == USER_AGENT
            } ?: Cached(media, now + CACHE_TTL_MS)
            cache[url] = cached
            cache[media.canonicalUrl] = cached
            // Never alias a home/recommendation page to the last video it happened to display.
            if (extractVideoId(media.webpageUrl) == media.id) cache[media.webpageUrl] = cached
            while (cache.size > 12) cache.remove(cache.entries.first().key)
            cached.media
        }
    }

    internal fun parsePayload(
        payloadText: String,
        finalUrl: String,
        originalUrl: String,
        expectedUrl: String = originalUrl,
        timing: DouyinParseTiming.WebAttempt? = null,
    ): ResolvedMedia {
        val root = JSONObject(payloadText)
        timing?.pageMetrics(root.optJSONObject("timing"))
        val explicitId = extractVideoId(originalUrl)
        val finalId = extractVideoId(finalUrl)
        val expectedId = extractVideoId(expectedUrl).ifBlank { explicitId.ifBlank { finalId } }
        val detail = root.optJSONObject("detail")
        val detailId = detail?.optString("aweme_id").orEmpty()
            .ifBlank { detail?.optString("awemeId").orEmpty() }
        val payloadId = root.optString("id").ifBlank { detailId }
        // A page URL is not proof that a media resource belongs to that work.
        val id = payloadId
        check(expectedId.isNotBlank()) { "尚未确认分享链接的目标作品" }
        check(id.matches(Regex("\\d+"))) { "浏览器没有返回视频所属的作品 ID" }
        if (listOf(explicitId, finalId, expectedId).any { it.isNotBlank() && it != id } ||
            (detailId.isNotBlank() && detailId != id)
        ) {
            error("抖音页面返回了其他视频，已拒绝错误下载")
        }
        val gallery = root.optString("mediaKind") == "gallery" ||
            (detail != null && (DouyinGallery.imageEntries(detail) != null ||
                detail.optInt("aweme_type", detail.optInt("awemeType")) in setOf(68, 150)))
        if (gallery) {
            val galleryDetail = detail ?: throw DouyinGallery.GalleryException("浏览器没有返回图集详情")
            if (DouyinGallery.extractAssets(galleryDetail).isEmpty()) {
                throw DouyinGallery.GalleryException("已识别为抖音图集，但没有获取到图片或 Live 图资源")
            }
            galleryDetail.put("aweme_id", id)
            if (galleryDetail.optJSONObject("author") == null) {
                galleryDetail.optJSONObject("authorInfo")?.let { galleryDetail.put("author", it) }
            }
            return ResolvedMedia(
                id = id,
                title = galleryDetail.optString("desc"),
                author = galleryDetail.optJSONObject("author")?.optString("nickname").orEmpty(),
                durationSeconds = 0,
                thumbnail = DouyinGallery.extractAssets(galleryDetail).first().imageCandidates.firstOrNull().orEmpty(),
                webpageUrl = finalUrl.ifBlank { originalUrl },
                videos = emptyList(),
                audios = emptyList(),
                galleryDetail = galleryDetail,
            )
        }
        if (listOf(originalUrl, finalUrl, expectedUrl).any(::isGalleryUrl)) {
            throw DouyinGallery.GalleryException("该链接是图集，不能使用播放器视频代替图片资源")
        }
        val videos = parseFormats(root.optJSONArray("videos"))
        require(videos.any { it.urls.isNotEmpty() }) { "抖音网页播放器没有返回视频清晰度" }
        return ResolvedMedia(
            id = id,
            title = root.optString("title").ifBlank { "抖音视频" },
            author = root.optString("author"),
            durationSeconds = (root.optDouble("durationMs", 0.0) / 1000.0).toLong(),
            thumbnail = root.optString("thumbnail"),
            webpageUrl = finalUrl.ifBlank { originalUrl },
            videos = videos,
            audios = parseFormats(root.optJSONArray("audios")),
        )
    }

    internal fun cachedGalleryDetail(url: String): JSONObject? = cachedMedia(url)?.galleryDetail

    private fun parseFormats(array: JSONArray?): List<MediaFormat> {
        if (array == null) return emptyList()
        val result = mutableListOf<MediaFormat>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val values = item.optJSONArray("urls") ?: continue
            val urls = mutableListOf<String>()
            for (urlIndex in 0 until values.length()) {
                values.optString(urlIndex).takeIf { it.startsWith("http") }?.let(urls::add)
            }
            if (urls.isEmpty()) continue
            result += MediaFormat(
                urls = urls.distinct(),
                width = item.optInt("width"),
                height = item.optInt("height"),
                fps = item.optDouble("fps"),
                bitrate = item.optLong("bitrate"),
                filesize = item.optLong("filesize"),
                isH265 = item.optBoolean("isH265"),
                gearName = item.optString("gearName"),
                sampleRate = item.optInt("sampleRate"),
                channels = item.optInt("channels"),
            )
        }
        return result
    }

    private fun extractVideoId(url: String): String =
        DouyinGallery.awemeIdFromUrl(url).orEmpty()

    /** The first work URL in the original navigation chain fixes the requested identity. */
    internal class TargetIdentity(originalUrl: String, private val normalizeMobileHost: Boolean = false) {
        // Normalize only for identity matching. The WebView keeps its actual URL and referer.
        private fun identityUrl(value: String): String =
            if (normalizeMobileHost) value.replaceFirst(mobileHost, "https://www.douyin.com") else value

        var url: String = identityUrl(originalUrl)
            private set
        val id: String get() = extractVideoId(url)
        var isGallery = isGalleryUrl(originalUrl)
            private set
        val canonicalVideoUrl: String?
            get() = if (isGallery || id.isBlank()) null else "https://www.douyin.com/video/$id"

        fun markGallery() { isGallery = true }

        fun observe(pageUrl: String) {
            val candidate = identityUrl(pageUrl)
            if (id.isBlank() && extractVideoId(candidate).isNotBlank()) url = candidate
            if (isGalleryUrl(candidate) && extractVideoId(candidate) == id) isGallery = true
        }
    }

    private fun isGalleryUrl(url: String): Boolean =
        Regex("/(?:share/)?(?:note|slides)/\\d+", RegexOption.IGNORE_CASE).containsMatchIn(url)

    private fun MediaFormat.videoEdge(): Int = when {
        width > 0 && height > 0 -> minOf(width, height)
        height > 0 -> height
        else -> width
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun loadInWebView(
        url: String,
        target: TargetIdentity,
        agent: String,
        allowFallback: Boolean,
        timing: DouyinParseTiming.WebAttempt? = null,
    ): ResolvedMedia =
        withContext(Dispatchers.Main.immediate) {
            timing?.mark("main")
            suspendCancellableCoroutine { continuation ->
                val handler = Handler(Looper.getMainLooper())
                var finalUrl = url
                var finished = false
                var evaluating = false
                var verificationSince: Long? = null
                var webView: WebView? = null

                fun cleanup() {
                    val view = webView ?: return
                    webView = null
                    runCatching { view.stopLoading() }
                    runCatching { view.webChromeClient = null }
                    runCatching { view.webViewClient = WebViewClient() }
                    runCatching { view.destroy() }
                }

                fun fail(error: Throwable) {
                    if (finished) return
                    finished = true
                    handler.removeCallbacksAndMessages(null)
                    cleanup()
                    if (continuation.isActive) continuation.resumeWithException(error)
                }

                fun succeed(media: ResolvedMedia) {
                    if (finished) return
                    finished = true
                    handler.removeCallbacksAndMessages(null)
                    cleanup()
                    if (continuation.isActive) continuation.resume(media)
                }

                val poll = object : Runnable {
                    override fun run() {
                        if (finished || !continuation.isActive || evaluating) return
                        val expectedUrl = target.url
                        val expectedId = target.id
                        if (expectedId.isBlank()) {
                            handler.postDelayed(this, POLL_INTERVAL_MS)
                            return
                        }
                        val view = webView ?: return
                        evaluating = true
                        timing?.poll()
                        view.evaluateJavascript(playerDataScript(expectedId)) { encoded ->
                            evaluating = false
                            if (finished || !continuation.isActive) return@evaluateJavascript
                            val payload = decodeJavascriptString(encoded)
                            if (payload == "target-pending" || payload == "gallery-pending") timing?.mark("target")
                            if (payload == "gallery-pending" && allowFallback) target.markGallery()
                            if (allowFallback && !target.isGallery && payload == "verification-required") {
                                timing?.mark("verification")
                                val now = SystemClock.elapsedRealtime()
                                val since = verificationSince ?: now
                                verificationSince = since
                                if (now - since >= VERIFICATION_GRACE_MS) {
                                    fail(IllegalStateException("抖音网页需要验证"))
                                    return@evaluateJavascript
                                }
                            } else {
                                verificationSince = null
                            }
                            if (payload?.startsWith("{") == true) {
                                timing?.mark("target")
                                timing?.mark("payload")
                                runCatching { parsePayload(payload, finalUrl, url, expectedUrl, timing) }
                                    .onSuccess {
                                        timing?.mark("validated")
                                        succeed(it)
                                    }
                                    .onFailure { error ->
                                        if (error is DouyinGallery.GalleryException) fail(error)
                                        else handler.postDelayed(this, POLL_INTERVAL_MS)
                                    }
                            } else {
                                handler.postDelayed(this, POLL_INTERVAL_MS)
                            }
                        }
                    }
                }

                try {
                    val createdWebView = WebView(SuApp.instance.applicationContext).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = agent
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (request.isForMainFrame) target.observe(request.url.toString())
                                return false
                            }

                            override fun onPageStarted(view: WebView, pageUrl: String, favicon: Bitmap?) {
                                if (finished || !continuation.isActive) return
                                timing?.mark("pageStart")
                                finalUrl = pageUrl
                                target.observe(pageUrl)
                                handler.removeCallbacks(poll)
                                handler.post(poll)
                            }

                            override fun onPageFinished(view: WebView, pageUrl: String) {
                                if (finished || !continuation.isActive) return
                                timing?.mark("pageFinish")
                                finalUrl = pageUrl
                                target.observe(pageUrl)
                                handler.removeCallbacks(poll)
                                handler.post(poll)
                            }

                            override fun onReceivedHttpError(
                                view: WebView,
                                request: WebResourceRequest,
                                response: WebResourceResponse,
                            ) {
                                if (allowFallback && request.isForMainFrame) {
                                    timing?.mark("httpError")
                                    fail(IllegalStateException("抖音网页请求失败（HTTP ${response.statusCode}）"))
                                }
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                if (request.isForMainFrame && (allowFallback || error.errorCode == ERROR_HOST_LOOKUP)) {
                                    timing?.mark("loadError")
                                    fail(IllegalStateException("抖音网页加载失败：${error.description}"))
                                }
                            }
                        }
                    }
                    webView = createdWebView
                    // Allow autoplay only after muting the WebView. Older WebViews require a gesture.
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) {
                        WebViewCompat.setAudioMuted(createdWebView, true)
                        createdWebView.settings.mediaPlaybackRequiresUserGesture = false
                    }
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(createdWebView, true)
                    }
                    continuation.invokeOnCancellation {
                        handler.post {
                            finished = true
                            handler.removeCallbacksAndMessages(null)
                            cleanup()
                        }
                    }
                    handler.post(poll)
                    timing?.mark("load")
                    createdWebView.loadUrl(url, mapOf("Accept-Language" to "zh-CN,zh;q=0.9"))
                } catch (error: Throwable) {
                    fail(error)
                }
            }
        }

    private fun decodeJavascriptString(encoded: String?): String? {
        if (encoded.isNullOrBlank() || encoded == "null") return null
        return runCatching { JSONArray("[$encoded]").getString(0) }.getOrNull()
    }

    internal fun playerDataScript(expectedId: String): String = """
        (() => {
          const urlsFrom = (playAddr) => {
            const result = [];
            const append = (value) => {
              if (typeof value === 'string' && /^https?:\/\//i.test(value)) result.push(value);
              else if (Array.isArray(value)) value.forEach(append);
              else if (value && typeof value === 'object') {
                ['url_list', 'urlList', 'src', 'url'].forEach(key => append(value[key]));
              }
            };
            if (Array.isArray(playAddr)) playAddr.forEach(append);
            else if (playAddr && Array.isArray(playAddr.urlList)) playAddr.urlList.forEach(append);
            else append(playAddr);
            return [...new Set(result)];
          };
          const simplify = (item, fallback = {}) => ({
            urls: urlsFrom(item?.playAddr || item?.play_addr || item?.urlList || item?.url_list || item?.playApi),
            width: Number(item?.width || item?.playAddr?.width || item?.play_addr?.width || fallback?.width || 0),
            height: Number(item?.height || item?.playAddr?.height || item?.play_addr?.height || fallback?.height || 0),
            fps: Number(item?.fps || 0),
            bitrate: Number(item?.realBitrate || item?.bitRate || item?.bit_rate || 0),
            filesize: Number(item?.dataSize || item?.data_size || item?.size || 0),
            isH265: [true, 1, '1'].includes(item?.isH265 || item?.is_h265),
            gearName: String(item?.gearName || item?.gear_name || ''),
            sampleRate: Number(item?.audioSampleRate || item?.audio_sample_rate || 0),
            channels: Number(item?.audioChannels || item?.audio_channels || 0)
          });
          const expectedId = ${JSONObject.quote(expectedId)};
          if (!/^\d+$/.test(expectedId)) return null;
          const match = location.href.match(/\/(?:share\/)?(?:video|note|slides)\/(\d+)|[?&]modal_id=(\d+)/);
          const pageId = match ? (match[1] || match[2]) : '';
          if (pageId && pageId !== expectedId) return null;
          const notePage = /\/(?:share\/)?(?:note|slides)\/\d+/.test(location.pathname);
          const playerInfo = window.player?.config?.awemeInfo;
          const idOf = value => {
            const id = value?.awemeId || value?.aweme_id || value?.groupId || '';
            return typeof id === 'string' ? id : (Number.isSafeInteger(id) ? String(id) : '');
          };
          const matches = value => value && idOf(value) === expectedId;
          const imagesOf = value => [value?.images, value?.imagePostInfo?.images, value?.image_post_info?.images]
            .find(images => Array.isArray(images) && images.length);
          const candidates = [];
          if (matches(playerInfo)) candidates.push(playerInfo);
          // Hydrated detail data can contain the original images even when the player exposes a slideshow video.
          const visited = new Set();
          const visit = (value, depth) => {
            if (!value || typeof value !== 'object' || depth > 8 || visited.size >= 3000 || visited.has(value)) return;
            visited.add(value);
            if (matches(value)) candidates.push(value);
            Object.values(value).forEach(child => visit(child, depth + 1));
          };
          visit(window._ROUTER_DATA, 0);
          const routerEnd = candidates.length;
          try {
            const data = document.getElementById('RENDER_DATA')?.textContent;
            if (data) visit(JSON.parse(decodeURIComponent(data)), 0);
          } catch (_) {}
          // Read existing browser timings only when returning a result. No extra request or page hook.
          const pageTiming = info => {
            const stats = { source: info === playerInfo ? 'player' :
              (candidates.indexOf(info) < routerEnd ? 'router' : 'render') };
            try {
              const perf = window.performance;
              const nav = perf.getEntriesByType('navigation')[0];
              if (nav?.responseStart > 0) stats.response = Math.round(nav.responseStart);
              if (nav?.domContentLoadedEventEnd > 0) stats.dom = Math.round(nav.domContentLoadedEventEnd);
              stats.sample = Math.round(perf.now());
              for (const entry of perf.getEntriesByType('resource')) {
                if (!entry.name.includes('/aweme/detail/')) continue;
                const url = new URL(entry.name);
                if (!/(^|\.)douyin\.com$/i.test(url.hostname) || !url.pathname.endsWith('/aweme/detail/') ||
                    url.searchParams.get('aweme_id') !== expectedId || entry.responseEnd <= 0) continue;
                stats.detailStart = Math.round(entry.startTime);
                stats.detailEnd = Math.round(entry.responseEnd);
                break;
              }
            } catch (_) {}
            return stats;
          };
          const galleryInfo = candidates.find(value => Array.isArray(imagesOf(value)) && imagesOf(value).length);
          if (galleryInfo) return JSON.stringify({
            timing: pageTiming(galleryInfo),
            mediaKind: 'gallery', id: idOf(galleryInfo), detail: {
              aweme_id: idOf(galleryInfo), desc: galleryInfo.desc || document.title || '',
              author: galleryInfo.author || galleryInfo.authorInfo || {}, images: imagesOf(galleryInfo)
            }
          });
          const galleryType = value => Number(value?.awemeType || value?.aweme_type || 0);
          if (notePage || candidates.some(value => [68, 150].includes(galleryType(value)))) return 'gallery-pending';
          // Read formats from the matched work itself, never from an unrelated DOM video.
          for (const info of candidates) {
            const video = info.video;
            if (!video) continue;
            const rates = [video.bitRateList, video.bit_rate].find(value => Array.isArray(value) && value.length) || [];
            let videos = rates.map(item => simplify(item, video)).filter(item => item.urls.length);
            if (!videos.length) videos = [simplify(video)].filter(item => item.urls.length);
            if (!videos.length) continue;
            const audioRates = [video.bitRateAudioList, video.bit_rate_audio_list]
              .find(value => Array.isArray(value) && value.length) || [];
            const covers = [...urlsFrom(video.cover), ...urlsFrom(video.originCover || video.origin_cover),
              ...urlsFrom(video.dynamicCover || video.dynamic_cover)];
            const author = info.authorInfo || info.author || {};
            return JSON.stringify({
              timing: pageTiming(info),
              id: idOf(info), title: String(info.desc || document.title || 'Douyin video'),
              author: String(author.nickname || author.name || ''),
              durationMs: Number(video.duration || 0), thumbnail: String(covers[0] || ''),
              videos, audios: audioRates.map(simplify).filter(item => item.urls.length)
            });
          }
          // Hidden verification frames are also present on normal player pages.
          if (!playerInfo && !document.querySelector('video')) {
            const frames = document.querySelectorAll('iframe[src*="captcha"],iframe[src*="verify"]');
            for (const frame of frames) {
              const style = getComputedStyle(frame);
              if (frame.offsetWidth >= 160 && frame.offsetHeight >= 100 &&
                  style.visibility === 'visible' && Number(style.opacity) > 0) return 'verification-required';
            }
          }
          return candidates.length ? 'target-pending' : null;
        })()
    """.trimIndent()
}
