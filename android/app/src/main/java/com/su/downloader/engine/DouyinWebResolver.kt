package com.su.downloader.engine

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.FormatInfo
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedVideo
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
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
    private const val FAST_HTTP_CONNECT_TIMEOUT_MS = 4_000
    private const val FAST_HTTP_READ_TIMEOUT_MS = 6_000
    private const val VERIFICATION_GRACE_MS = 8_000L
    private const val OFF_TARGET_RELOAD_MS = 5_000L
    private const val NO_TARGET_AFTER_FINISH_RELOAD_MS = 8_000L
    private const val PENDING_AFTER_FINISH_RELOAD_MS = 10_000L
    private const val NO_FINISH_RELOAD_MS = 12_000L
    private const val SILENT_VERIFY_SHELL_PROBE_START_MS = 3_500L
    private const val SILENT_VERIFY_SHELL_PROBE_INTERVAL_MS = 1_500L
    private const val SILENT_VERIFY_SHELL_CONFIRM_MS = 1_500L
    private const val SILENT_VERIFY_SHELL_RELOAD_MS = 5_000L
    private const val NO_TARGET_AFTER_RELOAD_FAIL_MS = 10_000L
    private const val NO_FINISH_AFTER_RELOAD_FAIL_MS = 15_000L
    private const val DIAG_POLL_INTERVAL = 10
    private const val DESKTOP_VIEWPORT_WIDTH = 1280
    private const val DESKTOP_VIEWPORT_HEIGHT = 720
    private const val MOBILE_VIEWPORT_WIDTH = 390
    private const val MOBILE_VIEWPORT_HEIGHT = 844
    private const val DEFAULT_CHROME_MAJOR = 140
    private const val CACHE_TTL_MS = 10L * 60L * 1000L
    private const val POLL_INTERVAL_MS = 450L
    private val mobileHost = Regex("^https?://m\\.douyin\\.com(?=/)", RegexOption.IGNORE_CASE)
    private val chromeMajorRegex = Regex("""Chrome/(\d+)""")
    private val playRatioRegex = Regex("""[?&]ratio=(\d+)p(?:&|$)""", RegexOption.IGNORE_CASE)
    private val offTargetFeedPaths = setOf("", "/discover", "/jingxuan", "/recommend", "/hot", "/follow", "/friend")
    private val offTargetDiagPages = setOf("video_other", "note_other", "home")
    private val acceptLanguageHeaders = mapOf("Accept-Language" to "zh-CN,zh;q=0.9")
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    internal enum class DesktopReloadReason(val metric: String) {
        NO_TARGET_AFTER_FINISH("noTargetAfterFinish"),
        SILENT_VERIFY_SHELL("silentVerifyShell"),
        NO_FINISH("noFinish"),
        PENDING_AFTER_FINISH("pendingAfterFinish"),
        OFF_TARGET_PAGE("offTargetPage"),
    }

    internal fun desktopUserAgent(defaultWebViewUa: String?): String {
        val major = chromeMajorRegex.find(defaultWebViewUa.orEmpty())
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in 100..999 }
            ?: DEFAULT_CHROME_MAJOR
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }

    internal fun applyDesktopUserAgentMetadata(settings: WebSettings, effectiveUa: String) {
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
            val major = chromeMajorRegex.find(effectiveUa)
                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?.takeIf { it in 100..999 }
                ?: DEFAULT_CHROME_MAJOR
            val majorText = major.toString()
            val fullVersion = "$majorText.0.0.0"
            val brands = listOf(
                UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Chromium")
                    .setMajorVersion(majorText)
                    .setFullVersion(fullVersion)
                    .build(),
                UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Google Chrome")
                    .setMajorVersion(majorText)
                    .setFullVersion(fullVersion)
                    .build(),
                UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Not-A.Brand")
                    .setMajorVersion("99")
                    .setFullVersion("99.0.0.0")
                    .build(),
            )
            val metadata = UserAgentMetadata.Builder()
                .setBrandVersionList(brands)
                .setFullVersion(fullVersion)
                .setPlatform("Windows")
                .setPlatformVersion("10.0.0")
                .setArchitecture("x86")
                .setBitness(64)
                .setMobile(false)
                .setModel("")
                .build()
            WebSettingsCompat.setUserAgentMetadata(settings, metadata)
        }
    }

    internal fun isOffTargetUrl(pageUrl: String, expectedId: String): Boolean {
        if (expectedId.isBlank() || pageUrl.isBlank() || pageUrl == "about:blank") return false
        val pageId = extractVideoId(pageUrl)
        if (pageId.isNotBlank() && pageId != expectedId) return true
        val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return false
        val host = uri.host.orEmpty().lowercase()
        if (host != "douyin.com" && host != "www.douyin.com") return false
        val normalizedPath = uri.path.orEmpty().trimEnd('/').lowercase()
        return normalizedPath in offTargetFeedPaths
    }

    internal fun isSilentVerifyShellDiagnostic(stats: JSONObject?): Boolean {
        if (stats == null) return false
        val page = stats.optString("page")
        if (page != "video_match" && page != "note_match") return false
        if (stats.optString("ready") != "interactive") return false
        if (stats.optString("player") != "none") return false
        if (stats.optInt("router", -1) != 0) return false
        if (stats.optInt("render", -1) !in 0..1) return false
        if (stats.optInt("videos", -1) != 0) return false
        if (stats.optString("detail") != "none" || stats.optInt("detailCount", 0) != 0) return false
        val verify = stats.optString("verify")
        return verify == "iframe" || verify == "dom"
    }

    internal fun shouldProbeSilentVerifyShell(
        isDesktop: Boolean,
        alreadyReloaded: Boolean,
        hasVerification: Boolean,
        isGallery: Boolean,
        hasTarget: Boolean,
        elapsedSinceLoadMs: Long,
        elapsedSinceFinishMs: Long?,
        elapsedSinceLastProbeMs: Long?,
    ): Boolean {
        if (!isDesktop || alreadyReloaded || hasVerification) return false
        if (elapsedSinceFinishMs != null) return false
        if (hasTarget && !isGallery) return false
        if (elapsedSinceLoadMs < SILENT_VERIFY_SHELL_PROBE_START_MS) return false
        return elapsedSinceLastProbeMs == null ||
            elapsedSinceLastProbeMs >= SILENT_VERIFY_SHELL_PROBE_INTERVAL_MS
    }

    internal fun decideDesktopReload(
        isDesktop: Boolean,
        alreadyReloaded: Boolean,
        hasVerification: Boolean,
        isGallery: Boolean,
        hasTarget: Boolean,
        offTargetPage: Boolean,
        elapsedSinceLoadMs: Long,
        elapsedSinceFinishMs: Long?,
        silentVerifyShellConfirmedMs: Long? = null,
    ): DesktopReloadReason? {
        if (!isDesktop || alreadyReloaded || hasVerification) return null
        if (offTargetPage && !hasTarget && !isGallery && elapsedSinceLoadMs >= OFF_TARGET_RELOAD_MS) {
            return DesktopReloadReason.OFF_TARGET_PAGE
        }
        if (!isGallery && !hasTarget && elapsedSinceFinishMs != null &&
            elapsedSinceFinishMs >= NO_TARGET_AFTER_FINISH_RELOAD_MS
        ) {
            return DesktopReloadReason.NO_TARGET_AFTER_FINISH
        }
        if (elapsedSinceFinishMs == null && (!hasTarget || isGallery) &&
            elapsedSinceLoadMs >= SILENT_VERIFY_SHELL_RELOAD_MS &&
            silentVerifyShellConfirmedMs != null &&
            silentVerifyShellConfirmedMs >= SILENT_VERIFY_SHELL_CONFIRM_MS
        ) {
            return DesktopReloadReason.SILENT_VERIFY_SHELL
        }
        if (elapsedSinceFinishMs == null && elapsedSinceLoadMs >= NO_FINISH_RELOAD_MS) {
            return DesktopReloadReason.NO_FINISH
        }
        if (!isGallery && hasTarget && elapsedSinceFinishMs != null &&
            elapsedSinceFinishMs >= PENDING_AFTER_FINISH_RELOAD_MS
        ) {
            return DesktopReloadReason.PENDING_AFTER_FINISH
        }
        return null
    }

    internal fun decideDesktopEarlyFailAfterReload(
        isDesktop: Boolean,
        alreadyReloaded: Boolean,
        hasVerification: Boolean,
        isGallery: Boolean,
        hasTarget: Boolean,
        hasLockedTargetId: Boolean,
        offTargetPage: Boolean,
        elapsedSinceLoadMs: Long,
        elapsedSinceFinishMs: Long?,
    ): String? {
        if (!isDesktop || !alreadyReloaded || hasVerification || isGallery || hasTarget || !hasLockedTargetId) {
            return null
        }
        if (offTargetPage && elapsedSinceLoadMs >= OFF_TARGET_RELOAD_MS) {
            return "offTargetAfterReload"
        }
        if (elapsedSinceFinishMs != null && elapsedSinceFinishMs >= NO_TARGET_AFTER_RELOAD_FAIL_MS) {
            return "noTargetAfterReload"
        }
        if (elapsedSinceFinishMs == null && elapsedSinceLoadMs >= NO_FINISH_AFTER_RELOAD_FAIL_MS) {
            return "noFinishAfterReload"
        }
        return null
    }

    internal fun shouldAcceptPageFinished(reloaded: Boolean, reloadNavStarted: Boolean): Boolean =
        !reloaded || reloadNavStarted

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
        val isFastMobile: Boolean = false,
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
                douyinFastResult = isFastMobile,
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
        val host = runCatching { URI(url).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "douyin.com" || host.endsWith(".douyin.com") ||
            host == "iesdouyin.com" || host.endsWith(".iesdouyin.com")
    }

    internal suspend fun tryParse(
        url: String,
        config: AppConfig,
        parseTarget: TargetIdentity? = null,
        timing: DouyinParseTiming? = null,
        forceHd: Boolean = false,
        prefetchedFastPage: DouyinGallery.PreflightSharePage? = null,
    ): ParsedVideo? {
        if (!supports(url)) return null
        return try {
            resolve(
                url,
                config,
                parseTarget,
                timing,
                forceHd = forceHd,
                prefetchedFastPage = prefetchedFastPage,
            ).asParsedVideo(url)
        } catch (error: CancellationException) {
            throw error
        } catch (error: DouyinGallery.GalleryException) {
            throw error
        } catch (error: Exception) {
            coroutineContext.ensureActive()
            runCatching { Log.w(TAG, "WebView parse failed; falling back to yt-dlp: ${error.message}") }
            null
        }
    }

    internal suspend fun resolve(
        url: String,
        config: AppConfig,
        parseTarget: TargetIdentity? = null,
        timing: DouyinParseTiming? = null,
        forceHd: Boolean = false,
        prefetchedFastPage: DouyinGallery.PreflightSharePage? = null,
    ): ResolvedMedia {
        require(supports(url)) { "不是有效的抖音链接" }
        val target = parseTarget ?: TargetIdentity(url, normalizeMobileHost = true)
        val fastMode = !forceHd && config.douyinParseMode == AppConfig.DOUYIN_PARSE_MODE_FAST
        val allowFastCache = fastMode || (parseTarget == null && !forceHd)
        val cached = target.canonicalVideoUrl?.let { cachedMedia(it, allowFastMobile = allowFastCache) }
            ?: cachedMedia(url, allowFastMobile = allowFastCache)
        if (cached != null && (target.id.isBlank() || cached.id == target.id) &&
            (!target.isGallery || cached.galleryDetail != null)
        ) {
            timing?.begin("webCache")
            return cached
        }
        if (fastMode && !target.isGallery && (prefetchedFastPage != null || target.id.isNotBlank())) {
            timing?.begin("fastHttp")
            val fastMedia = try {
                when {
                    prefetchedFastPage == null ->
                        fetchMobileShareHttp(target.id, url, target.url, config)
                    prefetchedFastPage.html != null ->
                        parseMobileShareHtml(
                            prefetchedFastPage.html,
                            prefetchedFastPage.finalUrl,
                            url,
                            target.url,
                        )
                    else -> {
                        runCatching {
                            Log.w(TAG, "Fast HTTP preflight did not return HTML; falling back to WebView")
                        }
                        null
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: DouyinGallery.GalleryException) {
                throw error
            } catch (error: Exception) {
                coroutineContext.ensureActive()
                if (error.message == "gallery-hydration-required") target.markGallery()
                runCatching { Log.w(TAG, "Fast HTTP parse failed; falling back to WebView: ${error.message}") }
                null
            }
            if (fastMedia != null) {
                coroutineContext.ensureActive()
                return cacheResolvedMedia(url, fastMedia)
            }
        }
        val media = if (parseTarget == null) {
            withTimeout(TIMEOUT_MS) { loadInWebView(url, target, USER_AGENT, allowFallback = false) }
        } else {
            resolveWithFallback(url, target) { pageUrl, agent ->
                val mobile = agent == DouyinGallery.USER_AGENT
                if (mobile) runCatching { Log.d(TAG, "Trying Douyin mobile share page") }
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
        return mobile?.copy(userAgent = DouyinGallery.USER_AGENT, isFastMobile = true)
    }

    internal fun cachedMedia(url: String, allowFastMobile: Boolean = true): ResolvedMedia? = synchronized(cacheLock) {
        val now = System.currentTimeMillis()
        cache.entries.removeAll { it.value.expiresAt <= now }
        cache[url]?.media?.takeIf { media ->
            extractVideoId(url).let { it.isBlank() || it == media.id } &&
                (allowFastMobile || media.galleryDetail != null || !media.isFastMobile)
        }
    }

    internal fun invalidateMedia(url: String, mediaId: String) = synchronized(cacheLock) {
        val id = mediaId.ifBlank { cache[url]?.media?.id ?: extractVideoId(url) }
        cache.entries.removeAll { it.key == url || (id.isNotBlank() && it.value.media.id == id) }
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
            val incomingFast = media.isFastMobile || media.userAgent == DouyinGallery.USER_AGENT
            val cached = cache[media.canonicalUrl]?.takeIf {
                media.galleryDetail == null && incomingFast &&
                    it.expiresAt > now && !it.media.isFastMobile && it.media.userAgent != DouyinGallery.USER_AGENT
            } ?: Cached(media, now + CACHE_TTL_MS)
            cache[url] = cached
            cache[media.canonicalUrl] = cached
            // Never alias a home/recommendation page to the last video it happened to display.
            if (extractVideoId(media.webpageUrl) == media.id) cache[media.webpageUrl] = cached
            while (cache.size > 12) cache.remove(cache.entries.first().key)
            cached.media
        }
    }

    internal fun normalizeNoWatermarkUrl(rawUrl: String): String =
        rawUrl.replace("/playwm/", "/play/")

    internal fun extractRouterDataJson(html: String): String? {
        val marker = html.indexOf("window._ROUTER_DATA")
        if (marker < 0) return null
        val equalsIndex = html.indexOf('=', marker)
        if (equalsIndex < 0) return null
        val start = html.indexOf('{', equalsIndex + 1)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until html.length) {
            val ch = html[index]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return html.substring(start, index + 1)
                    }
                }
            }
        }
        return null
    }

    internal fun parseMobileShareHtml(
        html: String,
        finalUrl: String,
        originalUrl: String,
        expectedUrl: String = originalUrl,
    ): ResolvedMedia {
        val routerJson = extractRouterDataJson(html) ?: error("抖音极速页未包含作品数据")
        val explicitId = extractVideoId(originalUrl)
        val finalId = extractVideoId(finalUrl)
        val expectedId = extractVideoId(expectedUrl).ifBlank { explicitId.ifBlank { finalId } }
        check(expectedId.isNotBlank()) { "尚未确认分享链接的目标作品" }
        val root = JSONObject(routerJson)
        val item = findAwemeItem(root, expectedId) ?: error("抖音极速页未匹配到目标作品")
        val itemId = awemeIdOf(item)
        if (listOf(explicitId, finalId, expectedId).any { it.isNotBlank() && it != itemId }) {
            error("抖音极速页返回了其他视频，已拒绝错误下载")
        }
        val imageEntries = DouyinGallery.imageEntries(item)
        val hasImages = imageEntries != null && imageEntries.length() > 0
        val awemeType = item.optInt("aweme_type", item.optInt("awemeType"))
        val isGalleryType = awemeType in setOf(68, 150) ||
            listOf(originalUrl, finalUrl, expectedUrl).any(::isGalleryUrl)
        if (hasImages) {
            val galleryDetail = JSONObject()
                .put("aweme_id", itemId)
                .put("desc", item.optString("desc"))
                .put("author", item.optJSONObject("author") ?: item.optJSONObject("authorInfo") ?: JSONObject())
                .put("images", imageEntries)
            val assets = DouyinGallery.extractAssets(galleryDetail)
            if (assets.isEmpty()) throw IllegalStateException("gallery-hydration-required")
            return ResolvedMedia(
                id = itemId,
                title = galleryDetail.optString("desc"),
                author = galleryDetail.optJSONObject("author")?.optString("nickname").orEmpty(),
                durationSeconds = 0,
                thumbnail = assets.first().imageCandidates.firstOrNull().orEmpty(),
                webpageUrl = finalUrl.ifBlank { originalUrl },
                videos = emptyList(),
                audios = emptyList(),
                galleryDetail = galleryDetail,
                userAgent = DouyinGallery.USER_AGENT,
                isFastMobile = false,
            )
        }
        if (isGalleryType) {
            throw IllegalStateException("gallery-hydration-required")
        }
        val video = item.optJSONObject("video") ?: error("抖音极速页缺少视频数据")
        val bitRates = video.optJSONArray("bit_rate") ?: video.optJSONArray("bitRateList")
        val videos = mutableListOf<MediaFormat>()
        if (bitRates != null) {
            for (index in 0 until bitRates.length()) {
                val entry = bitRates.optJSONObject(index) ?: continue
                val playAddr = entry.optJSONObject("play_addr") ?: entry.optJSONObject("playAddr")
                val urls = collectHttpUrls(playAddr).map(::normalizeNoWatermarkUrl).distinct()
                if (urls.isEmpty()) continue
                val rawW = playAddr?.optInt("width")?.takeIf { it > 0 } ?: entry.optInt("width").takeIf { it > 0 } ?: video.optInt("width")
                val rawH = playAddr?.optInt("height")?.takeIf { it > 0 } ?: entry.optInt("height").takeIf { it > 0 } ?: video.optInt("height")
                val (width, height) = scaleDimensionsByRatio(rawW, rawH, urls)
                videos += MediaFormat(
                    urls = urls,
                    width = width,
                    height = height,
                    fps = entry.optDouble("fps", 0.0),
                    bitrate = entry.optLong("bit_rate").takeIf { it > 0L } ?: entry.optLong("bitRate"),
                    filesize = playAddr?.optLong("data_size")?.takeIf { it > 0L }
                        ?: playAddr?.optLong("dataSize")?.takeIf { it > 0L }
                        ?: entry.optLong("data_size"),
                    isH265 = entry.optInt("is_h265") == 1 || entry.optBoolean("isH265"),
                    gearName = entry.optString("gear_name").ifBlank { entry.optString("gearName") },
                    sampleRate = 0,
                    channels = 0,
                )
            }
        }
        if (videos.isEmpty()) {
            val playAddr = video.optJSONObject("play_addr") ?: video.optJSONObject("playAddr")
            val urls = collectHttpUrls(playAddr).map(::normalizeNoWatermarkUrl).distinct()
            require(urls.isNotEmpty()) { "抖音极速页没有返回视频地址" }
            val rawW = playAddr?.optInt("width")?.takeIf { it > 0 } ?: video.optInt("width")
            val rawH = playAddr?.optInt("height")?.takeIf { it > 0 } ?: video.optInt("height")
            val (width, height) = scaleDimensionsByRatio(rawW, rawH, urls)
            val filesize = playAddr?.optLong("data_size")?.takeIf { it > 0L }
                ?: playAddr?.optLong("dataSize")?.takeIf { it > 0L }
                ?: video.optLong("data_size")
            videos += MediaFormat(
                urls = urls,
                width = width,
                height = height,
                fps = 0.0,
                bitrate = 0L,
                filesize = filesize,
                isH265 = false,
                gearName = "mobile-fast",
                sampleRate = 0,
                channels = 0,
            )
        }
        val thumbnail = buildList {
            addAll(collectHttpUrls(video.opt("cover")))
            addAll(collectHttpUrls(video.opt("origin_cover")))
            addAll(collectHttpUrls(video.opt("originCover")))
            addAll(collectHttpUrls(video.opt("dynamic_cover")))
            addAll(collectHttpUrls(video.opt("dynamicCover")))
        }.firstOrNull().orEmpty()
        val author = item.optJSONObject("author")?.optString("nickname").orEmpty()
            .ifBlank { item.optJSONObject("authorInfo")?.optString("nickname").orEmpty() }
        val title = item.optString("desc").ifBlank { "抖音视频" }
        val durationSeconds = (video.optDouble("duration", 0.0) / 1000.0).toLong().coerceAtLeast(0L)
        return ResolvedMedia(
            id = itemId,
            title = title,
            author = author,
            durationSeconds = durationSeconds,
            thumbnail = thumbnail,
            webpageUrl = finalUrl.ifBlank { originalUrl },
            videos = videos,
            audios = emptyList(),
            userAgent = DouyinGallery.USER_AGENT,
            isFastMobile = true,
        )
    }

    private fun scaleDimensionsByRatio(rawW: Int, rawH: Int, urls: List<String>): Pair<Int, Int> {
        val ratioEdge = urls.firstNotNullOfOrNull {
            playRatioRegex.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
        return if (ratioEdge != null && ratioEdge > 0) {
            if (rawW > 0 && rawH > 0) {
                val shortEdge = minOf(rawW, rawH)
                if (shortEdge > ratioEdge) {
                    ((rawW.toLong() * ratioEdge) / shortEdge).toInt() to
                        ((rawH.toLong() * ratioEdge) / shortEdge).toInt()
                } else rawW to rawH
            } else 0 to ratioEdge
        } else rawW to rawH
    }

    private fun collectHttpUrls(value: Any?): List<String> = when (value) {
        is String -> listOf(value).filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
        is JSONArray -> buildList {
            for (index in 0 until value.length()) addAll(collectHttpUrls(value.opt(index)))
        }
        is JSONObject -> buildList {
            listOf("url_list", "urlList", "src", "url").forEach { key ->
                addAll(collectHttpUrls(value.opt(key)))
            }
        }
        else -> emptyList()
    }.distinct()

    private fun awemeIdOf(obj: JSONObject): String =
        obj.optString("aweme_id").ifBlank { obj.optString("awemeId") }.ifBlank { obj.optString("group_id_str") }

    private fun findAwemeItem(root: JSONObject, expectedId: String): JSONObject? {
        val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
        fun search(value: Any?, depth: Int): JSONObject? {
            if (value == null || depth > 8 || visited.size >= 3000 || !visited.add(value)) return null
            when (value) {
                is JSONObject -> {
                    if (awemeIdOf(value) == expectedId && (
                            value.has("video") || value.has("images") ||
                                value.has("imagePostInfo") || value.has("image_post_info") ||
                                value.has("aweme_type") || value.has("awemeType")
                            )
                    ) {
                        return value
                    }
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        search(value.opt(keys.next()), depth + 1)?.let { return it }
                    }
                }
                is JSONArray -> {
                    for (index in 0 until value.length()) {
                        search(value.opt(index), depth + 1)?.let { return it }
                    }
                }
            }
            return null
        }
        return search(root, 0)
    }

    private suspend fun fetchMobileShareHttp(
        videoId: String,
        originalUrl: String,
        expectedUrl: String,
        config: AppConfig,
    ): ResolvedMedia = withContext(Dispatchers.IO) {
        val mobileUrl = "https://www.iesdouyin.com/share/video/$videoId/"
        val connection = URL(mobileUrl)
            .openConnection(ProxyPolicy.javaProxy(config, mobileUrl, site = "Douyin")) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = FAST_HTTP_CONNECT_TIMEOUT_MS
            connection.readTimeout = FAST_HTTP_READ_TIMEOUT_MS
            connection.setRequestProperty("User-Agent", DouyinGallery.USER_AGENT)
            connection.setRequestProperty(
                "Accept",
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            )
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            val code = connection.responseCode
            if (code !in 200..299) error("抖音极速页请求失败（HTTP $code）")
            val html = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            coroutineContext.ensureActive()
            parseMobileShareHtml(html, connection.url.toString(), originalUrl, expectedUrl)
        } finally {
            connection.disconnect()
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
        // Match HTTP parsing before WebView candidates enter the cache or download info.
        val videos = parseFormats(root.optJSONArray("videos")).map { format ->
            format.copy(urls = format.urls.map(::normalizeNoWatermarkUrl).distinct())
        }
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
            WebViewProxyPolicy.awaitReadyForDirect()
            timing?.mark("main")
            suspendCancellableCoroutine { continuation ->
                val handler = Handler(Looper.getMainLooper())
                val isDesktopAttempt = agent != DouyinGallery.USER_AGENT
                val isDesktop = allowFallback && isDesktopAttempt
                var effectiveAgent = agent
                var finalUrl = url
                var finished = false
                var evaluating = false
                var verificationSince: Long? = null
                var loadStartedAt = SystemClock.elapsedRealtime()
                var pageFinishedAt: Long? = null
                var hasTarget = false
                var reloaded = false
                var reloadNavStarted = false
                var reloadInFlight = false
                var pollCount = 0
                var offTargetFromDiag = false
                var attemptGeneration = 0
                var shellProbeInFlight = false
                var lastShellProbeAt: Long? = null
                var silentVerifyShellSince: Long? = null
                var silentVerifyShellObservedAt: Long? = null
                var webView: WebView? = null

                fun clearSilentVerifyShell() {
                    silentVerifyShellSince = null
                    silentVerifyShellObservedAt = null
                }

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
                    if (continuation.isActive) continuation.resume(media.copy(userAgent = effectiveAgent))
                }

                fun parseDiagJson(encoded: String?): JSONObject? {
                    val text = decodeJavascriptString(encoded) ?: return null
                    return runCatching { JSONObject(text) }.getOrNull()
                }

                val poll = object : Runnable {
                    override fun run() {
                        val pollTask = this
                        if (finished || !continuation.isActive || evaluating || reloadInFlight) return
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
                            if (finished || !continuation.isActive || reloadInFlight) return@evaluateJavascript
                            val payload = decodeJavascriptString(encoded)
                            pollCount++
                            if (payload == "off-target") {
                                offTargetFromDiag = true
                            }
                            if (payload == "target-pending" || payload == "gallery-pending") {
                                hasTarget = true
                                timing?.mark("target")
                            }
                            if (payload == "gallery-pending" && allowFallback) target.markGallery()
                            if (allowFallback && !target.isGallery && payload == "verification-required") {
                                timing?.mark("verification")
                                val now = SystemClock.elapsedRealtime()
                                val since = verificationSince ?: now
                                verificationSince = since
                                if (now - since >= VERIFICATION_GRACE_MS) {
                                    reloadInFlight = true
                                    view.evaluateJavascript(pageDiagnosticScript(expectedId)) { diagEncoded ->
                                        if (finished || !continuation.isActive) return@evaluateJavascript
                                        timing?.recordDiagnostic("last", parseDiagJson(diagEncoded))
                                        fail(IllegalStateException("抖音网页需要验证"))
                                    }
                                    return@evaluateJavascript
                                }
                            } else {
                                verificationSince = null
                            }
                            if (payload?.startsWith("{") == true) {
                                hasTarget = true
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
                                return@evaluateJavascript
                            }
                            if (verificationSince != null || (hasTarget && !target.isGallery)) {
                                clearSilentVerifyShell()
                            }
                            val now = SystemClock.elapsedRealtime()
                            val elapsedLoad = now - loadStartedAt
                            val elapsedFinish = pageFinishedAt?.let { now - it }
                            val offTarget = offTargetFromDiag || isOffTargetUrl(finalUrl, expectedId)
                            val silentVerifyShellConfirmedMs =
                                if (silentVerifyShellSince != null && silentVerifyShellObservedAt != null) {
                                    silentVerifyShellObservedAt!! - silentVerifyShellSince!!
                                } else null
                            val reloadReason = decideDesktopReload(
                                isDesktop = isDesktop,
                                alreadyReloaded = reloaded,
                                hasVerification = verificationSince != null,
                                isGallery = target.isGallery,
                                hasTarget = hasTarget,
                                offTargetPage = offTarget,
                                elapsedSinceLoadMs = elapsedLoad,
                                elapsedSinceFinishMs = elapsedFinish,
                                silentVerifyShellConfirmedMs = silentVerifyShellConfirmedMs,
                            )
                            if (reloadReason != null) {
                                reloadInFlight = true
                                reloaded = true
                                reloadNavStarted = false
                                timing?.markReload(reloadReason.metric)
                                view.evaluateJavascript(pageDiagnosticScript(expectedId)) { diagEncoded ->
                                    if (finished || !continuation.isActive) return@evaluateJavascript
                                    timing?.recordDiagnostic("preReload", parseDiagJson(diagEncoded))
                                    pageFinishedAt = null
                                    hasTarget = false
                                    offTargetFromDiag = false
                                    pollCount = 0
                                    verificationSince = null
                                    attemptGeneration++
                                    shellProbeInFlight = false
                                    lastShellProbeAt = null
                                    clearSilentVerifyShell()
                                    finalUrl = url
                                    loadStartedAt = SystemClock.elapsedRealtime()
                                    reloadInFlight = false
                                    runCatching { view.stopLoading() }
                                    view.loadUrl(url, acceptLanguageHeaders)
                                    handler.postDelayed(this, POLL_INTERVAL_MS)
                                }
                                return@evaluateJavascript
                            }
                            val earlyFailReason = decideDesktopEarlyFailAfterReload(
                                isDesktop = isDesktop,
                                alreadyReloaded = reloaded,
                                hasVerification = verificationSince != null,
                                isGallery = target.isGallery,
                                hasTarget = hasTarget,
                                hasLockedTargetId = expectedId.isNotBlank(),
                                offTargetPage = offTarget,
                                elapsedSinceLoadMs = elapsedLoad,
                                elapsedSinceFinishMs = elapsedFinish,
                            )
                            if (earlyFailReason != null) {
                                reloadInFlight = true
                                timing?.markEarlyFail(earlyFailReason)
                                view.evaluateJavascript(pageDiagnosticScript(expectedId)) { diagEncoded ->
                                    if (finished || !continuation.isActive) return@evaluateJavascript
                                    timing?.recordDiagnostic("last", parseDiagJson(diagEncoded))
                                    fail(IllegalStateException("抖音桌面网页重试后仍未返回视频数据"))
                                }
                                return@evaluateJavascript
                            }
                            val elapsedSinceLastProbe = lastShellProbeAt?.let { now - it }
                            val runShellProbe = !shellProbeInFlight && shouldProbeSilentVerifyShell(
                                isDesktop = isDesktop,
                                alreadyReloaded = reloaded,
                                hasVerification = verificationSince != null,
                                isGallery = target.isGallery,
                                hasTarget = hasTarget,
                                elapsedSinceLoadMs = elapsedLoad,
                                elapsedSinceFinishMs = elapsedFinish,
                                elapsedSinceLastProbeMs = elapsedSinceLastProbe,
                            )
                            if (runShellProbe) {
                                shellProbeInFlight = true
                                lastShellProbeAt = now
                                val probeGeneration = attemptGeneration
                                val probeAt = now
                                view.evaluateJavascript(pageDiagnosticScript(expectedId)) { diagEncoded ->
                                    if (probeGeneration != attemptGeneration) return@evaluateJavascript
                                    shellProbeInFlight = false
                                    if (finished || !continuation.isActive || reloadInFlight) return@evaluateJavascript
                                    val stats = parseDiagJson(diagEncoded)
                                    timing?.recordDiagnostic("last", stats)
                                    if (stats != null) {
                                        offTargetFromDiag = stats.optString("page") in offTargetDiagPages
                                    }
                                    val stillCandidate = !reloaded && pageFinishedAt == null &&
                                        verificationSince == null && (!hasTarget || target.isGallery)
                                    if (stillCandidate && isSilentVerifyShellDiagnostic(stats)) {
                                        val since = silentVerifyShellSince ?: probeAt
                                        silentVerifyShellSince = since
                                        silentVerifyShellObservedAt = probeAt
                                        val confirmedMs = probeAt - since
                                        val currentElapsedLoad = SystemClock.elapsedRealtime() - loadStartedAt
                                        if (confirmedMs >= SILENT_VERIFY_SHELL_CONFIRM_MS &&
                                            currentElapsedLoad >= SILENT_VERIFY_SHELL_RELOAD_MS &&
                                            !evaluating
                                        ) {
                                            handler.removeCallbacks(pollTask)
                                            handler.post(pollTask)
                                        }
                                    } else {
                                        clearSilentVerifyShell()
                                    }
                                }
                            } else if (pollCount % DIAG_POLL_INTERVAL == 0) {
                                val probeGeneration = attemptGeneration
                                view.evaluateJavascript(pageDiagnosticScript(expectedId)) { diagEncoded ->
                                    if (probeGeneration != attemptGeneration || finished || !continuation.isActive || reloadInFlight) {
                                        return@evaluateJavascript
                                    }
                                    val stats = parseDiagJson(diagEncoded)
                                    timing?.recordDiagnostic("last", stats)
                                    if (stats != null) {
                                        offTargetFromDiag = stats.optString("page") in offTargetDiagPages
                                    }
                                }
                            }
                            handler.postDelayed(this, POLL_INTERVAL_MS)
                        }
                    }
                }

                try {
                    val createdWebView = WebView(SuApp.instance.applicationContext).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        effectiveAgent = if (isDesktopAttempt) {
                            desktopUserAgent(runCatching { settings.userAgentString }.getOrNull())
                        } else agent
                        settings.userAgentString = effectiveAgent
                        if (isDesktopAttempt) applyDesktopUserAgentMetadata(settings, effectiveAgent)
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        runCatching {
                            val vpWidth = if (isDesktopAttempt) DESKTOP_VIEWPORT_WIDTH else MOBILE_VIEWPORT_WIDTH
                            val vpHeight = if (isDesktopAttempt) DESKTOP_VIEWPORT_HEIGHT else MOBILE_VIEWPORT_HEIGHT
                            measure(
                                View.MeasureSpec.makeMeasureSpec(vpWidth, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(vpHeight, View.MeasureSpec.EXACTLY),
                            )
                            layout(0, 0, vpWidth, vpHeight)
                        }
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (request.isForMainFrame) target.observe(request.url.toString())
                                return false
                            }

                            override fun onPageStarted(view: WebView, pageUrl: String, favicon: Bitmap?) {
                                if (finished || !continuation.isActive || reloadInFlight) return
                                if (reloaded) reloadNavStarted = true
                                timing?.mark(if (reloaded) "reloadPageStart" else "pageStart")
                                finalUrl = pageUrl
                                target.observe(pageUrl)
                                handler.removeCallbacks(poll)
                                handler.post(poll)
                            }

                            override fun onPageFinished(view: WebView, pageUrl: String) {
                                if (finished || !continuation.isActive || reloadInFlight) return
                                if (!shouldAcceptPageFinished(reloaded, reloadNavStarted)) return
                                pageFinishedAt = SystemClock.elapsedRealtime()
                                clearSilentVerifyShell()
                                timing?.mark(if (reloaded) "reloadPageFinish" else "pageFinish")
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
                    loadStartedAt = SystemClock.elapsedRealtime()
                    createdWebView.loadUrl(url, acceptLanguageHeaders)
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
          if (pageId && pageId !== expectedId) return 'off-target';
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
            const host = location.hostname || '';
            if (/verify|captcha/i.test(location.pathname || '') || /verify/i.test(host)) return 'verification-required';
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

    internal fun pageDiagnosticScript(expectedId: String): String = """
        (() => {
          try {
            const expectedId = ${JSONObject.quote(expectedId)};
            const pathname = String(location.pathname || '');
            const host = String(location.hostname || '');
            const href = String(location.href || '');
            const normPath = pathname.replace(/\/+$/, '').toLowerCase();
            let page = 'other';
            if (/verify|captcha/i.test(pathname) || /verify/i.test(host)) {
              page = 'verify';
            } else if (/login|passport/i.test(pathname)) {
              page = 'login';
            } else {
              const noteMatch = href.match(/\/(?:share\/)?(?:note|slides)\/(\d+)/);
              const videoMatch = href.match(/\/(?:share\/)?video\/(\d+)|[?&]modal_id=(\d+)/);
              if (noteMatch) {
                page = noteMatch[1] === expectedId ? 'note_match' : 'note_other';
              } else if (videoMatch) {
                const vid = videoMatch[1] || videoMatch[2];
                page = vid === expectedId ? 'video_match' : 'video_other';
              } else if (['', '/discover', '/jingxuan', '/recommend', '/hot', '/follow', '/friend'].includes(normPath)) {
                page = 'home';
              }
            }
            const readyRaw = String(document.readyState || '');
            const ready = ['loading', 'interactive', 'complete'].includes(readyRaw) ? readyRaw : 'unknown';
            const idOf = value => {
              const id = value?.awemeId || value?.aweme_id || value?.groupId || '';
              return typeof id === 'string' ? id : (Number.isSafeInteger(id) ? String(id) : '');
            };
            const playerInfo = window.player?.config?.awemeInfo;
            let player = 'none';
            if (playerInfo) {
              const pid = idOf(playerInfo);
              player = !pid ? 'no_id' : (pid === expectedId ? 'match' : 'other');
            }
            const scan = root => {
              if (!root || typeof root !== 'object') return 0;
              const visited = new Set();
              let found = false;
              const visit = (value, depth) => {
                if (found || !value || typeof value !== 'object' || depth > 8 || visited.size >= 2000 || visited.has(value)) return;
                visited.add(value);
                if (idOf(value) === expectedId) { found = true; return; }
                const vals = Object.values(value);
                for (let i = 0; i < vals.length; i++) {
                  if (found) return;
                  visit(vals[i], depth + 1);
                }
              };
              visit(root, 0);
              return found ? 2 : 1;
            };
            const router = scan(window._ROUTER_DATA);
            let render = 0;
            try {
              const raw = document.getElementById('RENDER_DATA')?.textContent;
              if (raw) render = scan(JSON.parse(decodeURIComponent(raw)));
            } catch (_) {
              render = 1;
            }
            let videos = 0;
            let videoSrc = 0;
            try {
              const els = document.querySelectorAll('video') || [];
              videos = Math.min(9, els.length);
              for (const el of els) {
                if (el?.currentSrc || el?.src) { videoSrc = 1; break; }
              }
            } catch (_) {}
            let verify = 'none';
            if (/verify|captcha/i.test(pathname) || /verify/i.test(host)) {
              verify = 'route';
            } else {
              try {
                const frames = document.querySelectorAll('iframe[src*="captcha"],iframe[src*="verify"]');
                if (frames && frames.length) verify = 'iframe';
                else if (document.querySelector('[class*="captcha"],[id*="captcha"],[class*="verify-bar"],[id*="secsdk"]')) verify = 'dom';
              } catch (_) {}
            }
            let detail = 'none';
            let detailCount = 0;
            try {
              const entries = window.performance?.getEntriesByType?.('resource') || [];
              let anyDone = false;
              for (const entry of entries) {
                const name = String(entry?.name || '');
                if (!name.includes('/aweme/detail/')) continue;
                const parsed = new URL(name);
                if (!/(^|\.)douyin\.com$/i.test(parsed.hostname) || !parsed.pathname.endsWith('/aweme/detail/')) continue;
                detailCount++;
                if (Number(entry?.responseEnd || 0) > 0) anyDone = true;
              }
              if (detailCount > 0) detail = anyDone ? 'done' : 'pending';
              detailCount = Math.min(9, detailCount);
            } catch (_) {}
            const vw = Math.max(0, Math.min(10000, Math.round(Number(window.innerWidth || 0))));
            const vh = Math.max(0, Math.min(10000, Math.round(Number(window.innerHeight || 0))));
            return JSON.stringify({ page, ready, player, router, render, videos, videoSrc, verify, detail, detailCount, vw, vh });
          } catch (_) {
            return JSON.stringify({ page: 'other', ready: 'unknown', player: 'unknown', router: 0, render: 0, videos: 0, videoSrc: 0, verify: 'none', detail: 'none', detailCount: 0, vw: 0, vh: 0 });
          }
        })()
    """.trimIndent()
}
