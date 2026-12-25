package com.su.downloader.engine

import android.content.Context
import android.util.Log
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.FormatInfo
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedVideo
import com.su.downloader.data.model.TaskStatus
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * yt-dlp 引擎封装:初始化、解析、下载请求构建(镜像桌面版 build_ydl_options)、
 * 进度行解析、yt-dlp 更新。
 */
object YdlEngine {

    private const val TAG = "YdlEngine"
    private const val PARSE_TIMEOUT_MS = 60_000L
    private const val DOUYIN_FALLBACK_MIN_MS = 15_000L
    private const val TRANSIENT_PARSE_RETRY_DELAY_MS = 1_500L
    private const val PARSE_CACHE_TTL_NANOS = 5L * 60L * 1_000_000_000L
    private const val PARSE_CACHE_MAX_ENTRIES = 12

    private val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val operationalReady = kotlinx.coroutines.CompletableDeferred<Unit>()
    private lateinit var appContext: Context
    private val parseProcessSequence = AtomicLong(0)
    private val parseCacheLock = Any()
    private val parseCache = LinkedHashMap<ParseCacheKey, CachedParse>(16, 0.75f, true)

    internal data class ParseCacheKey(
        val url: String,
        val proxyEnabled: Boolean,
        val proxyType: String,
        val proxyUrl: String,
        val advancedArgs: String,
        val cookieSignature: String,
        val douyinParseMode: String = "",
    )

    private data class CachedParse(
        val result: ParsedVideo,
        val expiresAtNanos: Long,
    )

    /** 等待引擎就绪;初始化失败会抛出异常,调用方按失败处理 */
    suspend fun awaitReady() {
        ready.await()
        operationalReady.await()
    }

    /** 启动时的 yt-dlp 静默更新完成后放行解析与下载，避免读取正在替换的引擎文件。 */
    fun markOperationalReady() {
        operationalReady.complete(Unit)
    }

    private val AUDIO_CODEC_WHITELIST = setOf("mp3", "flac", "m4a", "opus", "wav")

    fun init(context: Context) {
        try {
            appContext = context.applicationContext
            CookieStore.snapshotDir(appContext).apply {
                deleteRecursively()
                mkdirs()
            }
            YoutubeDL.init(context)
            com.yausername.ffmpeg.FFmpeg.init(context)
            ready.complete(Unit)
        } catch (t: Throwable) {
            ready.completeExceptionally(t)
            throw t
        }
    }

    fun versionName(context: Context): String =
        runCatching { YoutubeDL.getInstance().versionName(context) }.getOrNull() ?: "未知"

    /** 返回新版本号；已是最新返回 null，更新失败向调用方抛出明确错误。 */
    suspend fun update(context: Context, config: AppConfig): String? = withContext(Dispatchers.IO) {
        val status = ProxyPolicy.withUpdateProxy(config) {
            YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
        }
        when (status) {
            YoutubeDL.UpdateStatus.DONE -> {
                clearParseCache()
                YoutubeDL.getInstance().versionName(context)
            }
            else -> null
        }
    }

    private fun applySharedOptions(
        request: YoutubeDLRequest,
        config: AppConfig,
        cookieFile: File?,
        targetUrl: String,
        site: String? = null,
    ) {
        ProxyPolicy.ytDlpProxyUrl(config, targetUrl, site)?.let { proxy ->
            request.addOption("--proxy", proxy)
        }
        if (cookieFile != null && cookieFile.exists()) {
            request.addOption("--cookies", cookieFile.absolutePath)
        }
        // 高级参数:shlex 风格切分,支持引号包裹
        val args = config.ytDlpArgs.trim()
        if (args.isNotEmpty()) {
            Regex("\"([^\"]*)\"|(\\S+)").findAll(args).forEach { m ->
                val token = m.groupValues[1].ifEmpty { m.groupValues[2] }
                if (token.isNotBlank()) {
                    if (token.startsWith("--") && token.contains('=')) {
                        val (k, v) = token.split("=", limit = 2)
                        request.addOption(k, v)
                    } else {
                        request.addOption(token)
                    }
                }
            }
        }
    }

    /**
     * 解析视频信息,字段与桌面版 core/parser.py _normalize 对齐。
     * 与桌面版 cookie_fallback 一致:带 Cookie 解析失败且疑似登录/Cookie 问题时,
     * 自动匿名重试一次。
     */
    suspend fun parse(
        url: String,
        config: AppConfig,
        cookieFile: File?,
        processId: String = newParseProcessId(),
        forceDouyinHd: Boolean = false,
    ): ParsedVideo {
        val startedAt = System.nanoTime()
        val timing = if (DouyinWebResolver.supports(url)) DouyinParseTiming() else null
        var outcome = "error"
        try {
            val result = parseInternal(url, config, cookieFile, processId, startedAt, timing, forceDouyinHd)
            outcome = "ok"
            return result
        } catch (e: ParseTimeoutException) {
            outcome = "timeout"
            throw e
        } catch (e: CancellationException) {
            outcome = if (e is TimeoutCancellationException) "timeout" else "cancelled"
            throw e
        } finally {
            if (timing != null) Log.i("DouyinTiming", timing.summary(outcome))
        }
    }

    private suspend fun parseInternal(
        url: String,
        config: AppConfig,
        cookieFile: File?,
        processId: String,
        startedAt: Long,
        timing: DouyinParseTiming?,
        forceDouyinHd: Boolean,
    ): ParsedVideo {
        awaitReady()
        timing?.begin("prepare")
        // 不完整的 YouTube 登录 Cookie 容易污染公开视频请求；此时按匿名解析处理。
        val effectiveCookieFile = if (isYouTubeUrl(url) && cookieFile != null) {
            withContext(Dispatchers.IO) { cookieFile.takeIf { CookieStore.hasUsableYouTubeAuth(it) } }
        } else cookieFile
        val effectiveDouyinMode = effectiveDouyinParseMode(url, config, forceDouyinHd)
        val cacheKey = parseCacheKey(url, config, effectiveCookieFile, effectiveDouyinMode)
        cachedParse(cacheKey)?.let {
            timing?.begin("parseCache")
            Log.d(TAG, "parse cache hit")
            return it
        }
        val cookieSnapshot = CookieStore.snapshotFor(appContext, effectiveCookieFile, "parse")
        return try {
            TwitterMedia.tryParse(url, config, cookieSnapshot)?.let { twitterMedia ->
                cacheParse(cacheKey, twitterMedia)
                Log.d(TAG, "twitter media parse completed in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                return twitterMedia
            }
            val douyinTarget = if (DouyinWebResolver.supports(url)) {
                DouyinWebResolver.TargetIdentity(url, normalizeMobileHost = true)
            } else null
            val captureDouyinFastHtml = douyinTarget != null &&
                !douyinTarget.isGallery &&
                effectiveDouyinMode == AppConfig.DOUYIN_PARSE_MODE_FAST
            var prefetchedDouyinPage: DouyinGallery.PreflightSharePage? = null
            var galleryError: DouyinGallery.GalleryException? = null
            timing?.begin(if (douyinTarget?.isGallery == true) "gallery" else "preflight")
            val galleryResult = try {
                DouyinGallery.tryParse(
                    url,
                    config,
                    cookieSnapshot,
                    douyinTarget?.let { target ->
                        { pageUrl ->
                            target.observe(pageUrl)
                            if (target.isGallery) timing?.begin("gallery")
                        }
                    },
                    captureShareHtml = captureDouyinFastHtml,
                    onSharePageCaptured = { prefetchedDouyinPage = it },
                )
            } catch (error: DouyinGallery.GalleryException) {
                galleryError = error
                null
            }
            galleryResult?.let { gallery ->
                cacheParse(cacheKey, gallery)
                Log.d(TAG, "douyin gallery parse completed in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                return gallery
            }
            DouyinWebResolver.tryParse(
                url,
                config,
                douyinTarget,
                timing,
                forceHd = forceDouyinHd,
                prefetchedFastPage = prefetchedDouyinPage,
            )?.let { video ->
                galleryError?.let { if (!video.mediaKind.isGallery) throw it }
                cacheParse(cacheKey, video)
                Log.d(TAG, "douyin WebView parse completed in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                return video
            }
            galleryError?.let { throw it }
            XiaohongshuMedia.tryParse(url, config, cookieSnapshot)?.let { media ->
                cacheParse(cacheKey, media)
                Log.d(TAG, "xiaohongshu collection parse completed in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                return media
            }
            // A frozen WebView may resume after the original deadline. Reserve one shared
            // window for the extractor and its retries, including the anonymous retry.
            val extractorUrl = douyinTarget?.canonicalVideoUrl ?: url
            val deadline = parseDeadlineNanos(startedAt, System.nanoTime(), douyinTarget != null)
            timing?.begin("ytdlp")
            val result = try {
                parseWithTransientRetry(extractorUrl, config, cookieSnapshot, processId, deadline)
            } catch (e: Exception) {
                // X 的敏感内容必须保留登录态；匿名重试只会把真实认证错误覆盖成“No video”。
                val isX = isXUrl(url) || e.message.orEmpty().contains("[twitter]", ignoreCase = true)
                val youtube403 = isYouTubeUrl(url) && e.message.orEmpty().contains("403")
                if (cookieSnapshot != null && !isX &&
                    (looksLikeAuthError(e.message.orEmpty()) || youtube403)
                ) {
                    Log.i(TAG, "cookie authentication failed; retrying metadata anonymously")
                    timing?.begin("ytdlpAnonymous")
                    parseWithTransientRetry(extractorUrl, config, null, processId, deadline)
                } else throw e
            }
            if (douyinTarget != null && douyinTarget.id.isNotBlank()) {
                check(result.id == douyinTarget.id) { "备用解析返回了其他作品，已拒绝错误下载" }
            }
            cacheParse(cacheKey, result)
            Log.d(TAG, "parse completed in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
            result
        } catch (error: Exception) {
            Log.w(TAG, "parse failed after ${(System.nanoTime() - startedAt) / 1_000_000} ms: ${cleanError(error.message)}")
            throw error
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { cookieSnapshot?.delete() }
        }
    }

    fun newParseProcessId(): String = "su-parse-${parseProcessSequence.incrementAndGet()}"

    /** 停止正在进行的解析(杀掉解析进程) */
    fun cancelParseProcess(processId: String?) {
        if (processId.isNullOrBlank()) return
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
    }

    internal fun looksLikeAuthError(message: String): Boolean {
        val m = message.lowercase()
        return listOf(
            "sign in", "login required", "log in", "need to be logged", "authentication required",
            "fresh cookies", "cookies have expired", "cookies are no longer valid", "invalid cookies",
            "private video", "this video is private", "members-only", "member-only",
            "age-restricted", "age restricted", "confirm your age", "account is required",
        ).any { m.contains(it) } || (m.contains("403") && m.contains("cookie"))
    }

    /**
     * 切到后台或网络切换时，Android 可能中止当前 socket（常见为 Errno 103）。
     * yt-dlp 已做请求级重试；这里额外重跑一次完整提取，覆盖提取器入口连接已失效的情况。
     */
    private suspend fun parseWithTransientRetry(
        url: String,
        config: AppConfig,
        cookieFile: File?,
        processId: String,
        deadlineNanos: Long,
    ): ParsedVideo {
        try {
            return parseOnce(
                url, config, cookieFile, processId, remainingParseMillis(deadlineNanos),
            )
        } catch (error: Exception) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val retryable = generateSequence<Throwable>(error) { it.cause }
                .any { looksLikeTransientNetworkError(it.message.orEmpty()) }
            val remaining = remainingParseMillis(deadlineNanos)
            if (!retryable || remaining <= TRANSIENT_PARSE_RETRY_DELAY_MS + 5_000L) throw error

            Log.w(TAG, "transient parse network failure; retrying once: ${cleanError(error.message)}")
            delay(TRANSIENT_PARSE_RETRY_DELAY_MS)
            kotlin.coroutines.coroutineContext.ensureActive()
            return parseOnce(
                url, config, cookieFile, processId, remainingParseMillis(deadlineNanos),
            )
        }
    }

    internal fun looksLikeTransientNetworkError(message: String): Boolean {
        val value = message.lowercase()
        return listOf(
            "errno 103",
            "errno 104",
            "software caused connection abort",
            "connection aborted",
            "connection reset",
            "remote end closed connection",
            "network is unreachable",
            "temporary failure in name resolution",
            "connection timed out",
            "read timed out",
            "connect timeout",
            "broken pipe",
            "unexpected_eof_while_reading",
            "eof occurred in violation of protocol",
            "unexpected eof",
            "handshake operation timed out",
            "tls handshake timeout",
            "ssl handshake",
        ).any(value::contains)
    }

    /** 错误信息清理(对齐桌面版 clean_ydl_error):去 ANSI 码、去前缀、取最后一行 */
    fun cleanError(raw: String?): String {
        val text = (raw ?: "").replace(Regex("\u001b\\[[0-9;]*m"), "")
        val lastLine = text.lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
        return lastLine
            .removePrefix("ERROR:").removePrefix("WARNING:").removePrefix("error:")
            .trim()
            .ifBlank { "未知错误" }
    }

    internal fun buildParseRequest(url: String, config: AppConfig, cookieFile: File?): YoutubeDLRequest {
        val request = YoutubeDLRequest(url)
        applySharedOptions(request, config, cookieFile, url)
        // 核心解析参数最后追加，防止高级参数把解析变成下载或恢复播放列表。
        request.addOption(if (isXUrl(url)) "--yes-playlist" else "--no-playlist")
        request.addOption("--dump-single-json")
        request.addOption("--simulate")
        request.addOption("--socket-timeout", 20)
        request.addOption("--retries", config.retries)
        request.addOption("--extractor-retries", config.retries)
        request.addOption("--retry-sleep", "http:linear=1:5:1")
        request.addOption("--retry-sleep", "extractor:linear=1:5:1")
        request.addOption("--no-warnings")
        request.addOption("--no-color")
        return request
    }

    internal fun extractJsonPayload(output: String): String {
        val trimmed = output.trim()
        if (trimmed.startsWith('{') && trimmed.endsWith('}') &&
            trimmed.contains("\"id\"") && trimmed.contains("\"title\"")
        ) return trimmed

        return output.lineSequence()
            .map(String::trim)
            .lastOrNull { line ->
                line.startsWith('{') && line.endsWith('}') &&
                    line.contains("\"id\"") && line.contains("\"title\"")
            }
            ?: throw IllegalStateException("解析器没有返回有效的视频信息")
    }

    private suspend fun parseOnce(
        url: String,
        config: AppConfig,
        cookieFile: File?,
        processId: String,
        timeoutMillis: Long,
    ): ParsedVideo =
        withContext(Dispatchers.IO) {
            awaitReady()
            val request = buildParseRequest(url, config, cookieFile)

            val response = executeParseRequest(request, processId, timeoutMillis)
            coroutineContext.ensureActive()
            val root = org.json.JSONObject(extractJsonPayload(response.out))
            val playlistEntries = root.optJSONArray("entries")?.takeIf { isXUrl(url) }
            if (playlistEntries != null && playlistEntries.length() > 1) {
                val status = TwitterMedia.parsePlaylist(root, url)
                return@withContext checkNotNull(TwitterMedia.parsedVideo(status, url)) { "X 媒体列表解析失败" }
            }
            val mediaRoot = playlistEntries?.optJSONObject(0) ?: root

            val formatsArr = mediaRoot.optJSONArray("formats")
            val formatUrls = mutableListOf<String>()
            val formats = buildList {
                if (formatsArr != null) {
                    for (i in 0 until formatsArr.length()) {
                        val f = formatsArr.optJSONObject(i) ?: continue
                        f.optString("url").takeIf { it.isNotBlank() }?.let(formatUrls::add)
                        add(
                            FormatInfo(
                                formatId = f.optString("format_id"),
                                height = f.optInt("height", 0),
                                width = f.optInt("width", 0),
                                fps = f.optDouble("fps", 0.0),
                                ext = f.optString("ext"),
                                filesize = if (f.optLong("filesize", 0) > 0) {
                                    f.optLong("filesize", 0)
                                } else f.optLong("filesize_approx", 0),
                                vcodec = f.optString("vcodec"),
                                acodec = f.optString("acodec"),
                            ),
                        )
                    }
                }
            }
                .filter { !(it.height == 0 && it.vcodec == "none") }  // 与桌面版一致:跳过纯音频流
                .sortedWith(compareByDescending<FormatInfo> { it.height }.thenByDescending { it.fps })

            var thumbnail = mediaRoot.optString("thumbnail")
            if (thumbnail.isBlank()) {
                val thumbs = mediaRoot.optJSONArray("thumbnails")
                if (thumbs != null && thumbs.length() > 0) {
                    thumbnail = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                }
            }

            val rootWidth = mediaRoot.optInt("width", 0)
            val rootHeight = mediaRoot.optInt("height", 0)
            val webpageUrl = root.optString("webpage_url").ifBlank { url }
            val site = root.optString("extractor_key").ifBlank { "Other" }
            val sourceExtension = mediaRoot.optString("ext")
                .ifBlank { formats.firstOrNull()?.ext.orEmpty() }
                .lowercase()
            val mediaKind = mediaKindForYtdlp(
                extractorKey = site,
                webpageUrl = webpageUrl,
                extension = sourceExtension,
                directUrl = mediaRoot.optString("url"),
                thumbnail = thumbnail,
                formatUrls = formatUrls,
            )
            val duration = mediaRoot.optLong("duration", 0)

            ParsedVideo(
                id = root.optString("id"),
                title = root.optString("title").ifBlank { "未命名视频" },
                uploader = root.optString("uploader")
                    .ifBlank { root.optString("channel") }
                    .ifBlank { mediaRoot.optString("uploader") }
                    .ifBlank { "未知作者" },
                duration = duration,
                thumbnail = thumbnail,
                webpageUrl = webpageUrl,
                site = site,
                formats = formats,
                estimatedSize = estimatedMediaSize(mediaRoot, formats),
                bestVideoEdge = bestVideoEdge(formats, rootWidth, rootHeight),
                mediaKind = mediaKind,
                sourceExtension = sourceExtension,
                videoCount = if (playlistEntries != null && mediaKind == MediaKind.VIDEO) 1 else 0,
            )
        }

    /**
     * yt-dlp 将 X 的 GIF 作为 MP4 返回，并且不会保留原始 animated_gif 字段。
     * X 的动画资源路径使用 tweet_video，而普通视频使用 ext_tw_video/amplify_video。
     */
    internal fun mediaKindForYtdlp(
        extractorKey: String,
        webpageUrl: String,
        extension: String,
        directUrl: String,
        thumbnail: String,
        formatUrls: List<String>,
    ): MediaKind {
        val candidates = buildList {
            add(directUrl)
            add(thumbnail)
            addAll(formatUrls)
        }.filter { it.isNotBlank() }
        val isX = extractorKey.contains("twitter", ignoreCase = true) || isXUrl(webpageUrl)
        if (isX && candidates.any { raw ->
                val lower = raw.lowercase()
                "/tweet_video/" in lower || "/tweet_video_thumb/" in lower
            }
        ) {
            return MediaKind.ANIMATED_GIF
        }
        if (extension.equals("gif", ignoreCase = true) || candidates.any(::isGifUrl)) {
            return MediaKind.ANIMATED_GIF
        }
        return MediaKind.VIDEO
    }

    private fun isGifUrl(raw: String): Boolean = runCatching {
        URI(raw).path.orEmpty().endsWith(".gif", ignoreCase = true)
    }.getOrDefault(false)

    /** 优先使用 yt-dlp 已选流的总量；缺失时再按码率×时长估算，避免只取单个最大格式。 */
    private fun estimatedMediaSize(root: org.json.JSONObject, formats: List<FormatInfo>): Long {
        fun sizeOf(item: org.json.JSONObject): Long =
            item.optLong("filesize", 0L).takeIf { it > 0L }
                ?: item.optLong("filesize_approx", 0L).coerceAtLeast(0L)

        val requested = root.optJSONArray("requested_formats")
        var requestedSize = 0L
        var requestedBitrate = 0.0
        if (requested != null) {
            for (i in 0 until requested.length()) {
                val item = requested.optJSONObject(i) ?: continue
                requestedSize += sizeOf(item)
                requestedBitrate += item.optDouble("tbr", 0.0).coerceAtLeast(0.0)
            }
        }
        val duration = root.optDouble("duration", 0.0).coerceAtLeast(0.0)
        val bitrate = root.optDouble("tbr", 0.0).takeIf { it > 0.0 } ?: requestedBitrate
        val bitrateEstimate = if (duration > 0.0 && bitrate > 0.0) {
            (duration * bitrate * 1000.0 / 8.0).toLong()
        } else 0L
        return maxOf(
            sizeOf(root),
            requestedSize,
            bitrateEstimate,
            formats.maxOfOrNull { it.filesize } ?: 0L,
        )
    }

    internal suspend fun resolveTwitterAssets(
        url: String, config: AppConfig, cookieFile: File?, processId: String,
    ): List<TwitterMedia.Asset> {
        val response = executeParseRequest(buildParseRequest(url, config, cookieFile), processId, PARSE_TIMEOUT_MS)
        return TwitterMedia.parsePlaylist(org.json.JSONObject(extractJsonPayload(response.out)), url).assets
    }

    private suspend fun executeParseRequest(
        request: YoutubeDLRequest,
        processId: String,
        timeoutMillis: Long,
    ) = coroutineScope {
        if (timeoutMillis <= 0L) throw ParseTimeoutException()
        val timedOut = AtomicBoolean(false)
        val watchdog = launch {
            delay(timeoutMillis)
            timedOut.set(true)
            cancelParseProcess(processId)
        }
        try {
            val response = YoutubeDL.getInstance().execute(request, processId, null)
            if (timedOut.get()) throw ParseTimeoutException()
            response
        } catch (error: Exception) {
            if (timedOut.get()) throw ParseTimeoutException()
            throw error
        } finally {
            watchdog.cancel()
        }
    }

    private class ParseTimeoutException : IllegalStateException("解析超时，请检查网络、代理或 Cookie 后重试")

    private fun remainingParseMillis(deadlineNanos: Long): Long =
        (deadlineNanos - System.nanoTime()) / 1_000_000L

    internal fun parseDeadlineNanos(startedAtNanos: Long, nowNanos: Long, isDouyin: Boolean): Long {
        val deadline = startedAtNanos + PARSE_TIMEOUT_MS * 1_000_000L
        if (!isDouyin) return deadline
        return maxOf(deadline, nowNanos + DOUYIN_FALLBACK_MIN_MS * 1_000_000L)
    }

    private fun isXUrl(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().removePrefix("www.").lowercase() }.getOrDefault("")
        return host == "x.com" || host.endsWith(".x.com") ||
            host == "twitter.com" || host.endsWith(".twitter.com")
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty().removePrefix("www.").lowercase() }.getOrDefault("")
        return host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
    }

    internal fun effectiveDouyinParseMode(url: String, config: AppConfig, forceHd: Boolean): String =
        if (DouyinWebResolver.supports(url)) {
            if (forceHd) AppConfig.DOUYIN_PARSE_MODE_HD else config.douyinParseMode
        } else ""

    internal fun parseCacheKey(
        url: String,
        config: AppConfig,
        cookieFile: File?,
        douyinParseMode: String = "",
    ): ParseCacheKey {
        fun fileStamp(file: File): String = if (file.exists()) {
            "${file.length()}:${file.lastModified()}"
        } else "-"
        val cookieSignature = if (cookieFile == null) "none" else {
            "${fileStamp(cookieFile)}:${fileStamp(File(cookieFile.path + ".bak"))}"
        }
        return ParseCacheKey(
            url = url.trim(),
            proxyEnabled = config.proxyEnabled,
            proxyType = config.proxyType,
            proxyUrl = config.proxyUrl.trim(),
            advancedArgs = config.ytDlpArgs.trim(),
            cookieSignature = cookieSignature,
            douyinParseMode = douyinParseMode,
        )
    }

    private fun cachedParse(key: ParseCacheKey): ParsedVideo? = synchronized(parseCacheLock) {
        val cached = parseCache[key] ?: return@synchronized null
        if (System.nanoTime() >= cached.expiresAtNanos) {
            parseCache.remove(key)
            null
        } else cached.result
    }

    private fun cacheParse(key: ParseCacheKey, result: ParsedVideo) = synchronized(parseCacheLock) {
        parseCache[key] = CachedParse(result, System.nanoTime() + PARSE_CACHE_TTL_NANOS)
        while (parseCache.size > PARSE_CACHE_MAX_ENTRIES) {
            parseCache.remove(parseCache.entries.first().key)
        }
    }

    internal fun invalidateParse(task: DownloadTask) {
        synchronized(parseCacheLock) {
            parseCache.entries.removeAll { it.key.url == task.url || it.value.result.webpageUrl == task.url }
        }
        if (DouyinWebResolver.supports(task.url)) {
            DouyinWebResolver.invalidateMedia(task.url, task.mediaId)
        }
    }

    private fun clearParseCache() = synchronized(parseCacheLock) { parseCache.clear() }

    /**
     * 用画面短边描述清晰度，避免把 1080x1920 的竖屏视频误判成 2K。
     * 个别提取器只在顶层返回宽高，因此保留 rootWidth/rootHeight 作为回退。
     */
    fun bestVideoEdge(formats: List<FormatInfo>, rootWidth: Int = 0, rootHeight: Int = 0): Int {
        fun shortEdge(width: Int, height: Int): Int = when {
            width > 0 && height > 0 -> minOf(width, height)
            height > 0 -> height
            width > 0 -> width
            else -> 0
        }

        val formatEdge = formats.asSequence()
            .filter { it.vcodec != "none" }
            .maxOfOrNull { shortEdge(it.width, it.height) }
            ?: 0
        return maxOf(formatEdge, shortEdge(rootWidth, rootHeight))
    }

    /** 画质与目标容器共同约束格式；末尾保留通用回退以兼容非 YouTube 站点。 */
    private fun qualityFormat(quality: String, container: String): String {
        val height = if (quality.isBlank() || quality == "best") "" else "[height<=$quality]"
        val generic = "bv*$height+ba/b$height"
        return when (container.lowercase()) {
            "mp4" -> "bv*[ext=mp4]$height+ba[ext=m4a]/b[ext=mp4]$height/$generic"
            "webm" -> "bv*[ext=webm]$height+ba[ext=webm]/b[ext=webm]$height/$generic"
            else -> generic
        }
    }

    /**
     * 构建下载请求,逻辑镜像桌面版 build_ydl_options。
     * @param uniqueFilename 已处理冲突(自动重命名)后的最终文件名(不含扩展名)
     */
    fun buildDownloadRequest(
        task: DownloadTask,
        config: AppConfig,
        cookieFile: File?,
        tempDir: File,
        infoJsonFile: File? = null,
    ): YoutubeDLRequest {
        val request = if (infoJsonFile == null) {
            YoutubeDLRequest(task.url)
        } else {
            YoutubeDLRequest(emptyList<String>()).apply {
                addOption("--load-info-json", infoJsonFile.absolutePath)
            }
        }

        val isTwitterCollection = task.downloadBackend == DownloadBackend.TWITTER_MEDIA
        val isAudio = isAudioTask(task) && !isTwitterCollection

        if (isTwitterCollection) {
            request.addOption("-f", "b/bv")
            request.addOption("--remux-video", "mp4")
        } else if (task.mediaKind == MediaKind.ANIMATED_GIF) {
            request.addOption("-f", "best")
        } else if (isAudio) {
            request.addOption("-f", "ba/b")
            request.addOption("--extract-audio")
            request.addOption("--audio-format", task.fileFormat)
            request.addOption("--audio-quality", "0")
        } else {
            request.addOption(
                "-f",
                if (task.downloadBackend == DownloadBackend.DOUYIN_WEB) "bv*+ba/b" else {
                    qualityFormat(task.quality, task.fileFormat)
                },
            )
            request.addOption("--merge-output-format", task.fileFormat)
            // merge-output-format 在无需合并的单流上会被忽略；remux 保证字幕转换所依据的最终容器。
            request.addOption("--remux-video", task.fileFormat)
        }

        request.addOption("-o", File(task.outputDir, "${task.filename}.%(ext)s").absolutePath)
        request.addOption("--no-playlist")
        request.addOption("--continue")
        request.addOption("--socket-timeout", 20)
        request.addOption("--retries", config.retries)
        request.addOption("--fragment-retries", config.retries)
        request.addOption("--extractor-retries", config.retries)
        request.addOption("--file-access-retries", config.retries)
        request.addOption("--retry-sleep", "http:linear=1:5:1")
        request.addOption("--retry-sleep", "fragment:linear=1:5:1")
        request.addOption("--retry-sleep", "extractor:linear=1:5:1")
        request.addOption("--paths", "temp:${tempDir.absolutePath}")
        // 字幕配置在创建任务时固化，排队/重启期间修改全局设置不会改变旧任务行为。
        if (!isTwitterCollection && requestsSubtitles(task)) {
            request.addOption("--write-subs")
            request.addOption("--write-auto-subs")
            request.addOption("--sub-langs", task.subtitleLanguages.joinToString(","))
            val container = task.fileFormat.lowercase()
            request.addOption(
                "--sub-format",
                when (container) {
                    "webm" -> "vtt/best"
                    "mkv" -> "ass/srt/vtt/best"
                    else -> "srt/best"
                },
            )
            if (task.subtitleEmbed) {
                // MP4/WebM 对字幕编码有限制；MKV 可直接保留 ASS/VTT 样式，不强制转 SRT。
                when (container) {
                    "webm" -> request.addOption("--convert-subs", "vtt")
                    "mp4" -> request.addOption("--convert-subs", "srt")
                }
                request.addOption("--embed-subs")
                if (!task.subtitleDownload) {
                    // 嵌入后不保留 sidecar；与“同时保留独立字幕文件”开关语义一致。
                    request.addOption("--compat-options", "no-keep-subs")
                }
            }
        }

        // 文件冲突策略(rename 已在入队前通过唯一文件名处理)
        when (if (task.storageMode == "private" || task.storageMode.isEmpty()) task.conflictAction else "rename") {
            "overwrite" -> request.addOption("--force-overwrites")
            "skip" -> request.addOption("--no-overwrites")
        }

        // 限速
        val rate = config.rateLimit.trim()
        if (rate.isNotEmpty() && rate != "0") request.addOption("--limit-rate", rate)

        applySharedOptions(request, config, cookieFile, task.url, task.site)
        // 这些输出是队列进度正确性的协议，放在高级参数之后，避免 --quiet/--no-progress 覆盖。
        request.addOption("--print", ProgressOutputParser.PLAN_TEMPLATE)
        request.addOption("--progress-template", ProgressOutputParser.PROGRESS_TEMPLATE)
        request.addOption("--no-color")
        request.addOption("--no-quiet")
        request.addOption("--progress")
        request.addOption("--newline")
        request.addOption("--progress-delta", "0.2")
        return request
    }

    private fun isAudioTask(task: DownloadTask): Boolean =
        task.downloadType == DownloadType.AUDIO || task.downloadType == DownloadType.MP3 ||
            task.fileFormat.lowercase() in AUDIO_CODEC_WHITELIST

    fun requestsSubtitles(task: DownloadTask): Boolean =
        !isAudioTask(task) && task.downloadType == DownloadType.VIDEO_SUBS

    /** 已知站点(与桌面版 parser.py 偏好主机一致) */
    private val KNOWN_HOSTS = listOf(
        "youtube.com", "youtu.be", "bilibili.com", "b23.tv", "douyin.com",
        "tiktok.com", "xiaohongshu.com", "xhslink.com", "xhslink.cn", "twitter.com", "x.com",
        "instagram.com", "facebook.com",
        "vimeo.com", "reddit.com", "twitch.tv", "soundcloud.com",
    )

    private val trailingJunk = charArrayOf(')', ']', '}', '》', '】', '"', '\'', '.', ',', ';', '。', '，', '、', '!', '?', '！', '？', '…', ' ', '\t', '\n', ':', '*')

    private fun isKnownMediaUrl(candidate: String): Boolean {
        val normalized = if (candidate.startsWith("www.", ignoreCase = true)) {
            "https://$candidate"
        } else candidate
        val host = runCatching { URI(normalized).host.orEmpty().removePrefix("www.").lowercase() }
            .getOrDefault("")
        return KNOWN_HOSTS.any { known -> host == known || host.endsWith(".$known") }
    }

    /**
     * 从噪声文本中提取媒体链接,移植桌面版 parser.extract_media_url:
     * 去零宽字符 / HTML 反转义 / %3a%2f 解码 / 剥尾部标点与不成对括号 / 偏好已知站点。
     */
    fun extractMediaUrl(raw: String): String {
        var text = raw.replace(Regex("[\\u200b-\\u200d\\ufeff]"), "")
        text = text.replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        if (text.contains("%3a%2f", ignoreCase = true)) {
            text = runCatching { java.net.URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
        }

        val withScheme = Regex("""(?i)(?:https?://|www\.)[^\s<>"'()]+""").findAll(text).map { it.value }.toList()
        var best = withScheme.firstOrNull(::isKnownMediaUrl)
            ?: withScheme.firstOrNull()
        if (best == null) {
            val bare = Regex("""(?i)\b[\w-]+(?:\.[\w-]+)*\.(?:com|net|org|cn|tv|be|io|cc|me|ai)(?:/[^\s<>"'()]*)?""")
                .findAll(text).map { it.value }.toList()
            best = bare.firstOrNull(::isKnownMediaUrl)
                ?: bare.firstOrNull()
            if (best != null && !best.startsWith("http", ignoreCase = true) && !best.startsWith("www.", ignoreCase = true)) {
                best = "https://$best"
            }
        }
        if (best == null) return raw.trim()
        if (best.startsWith("www.", ignoreCase = true) && !best.startsWith("http", ignoreCase = true)) {
            best = "https://$best"
        }

        var url = best.trimEnd(*trailingJunk)
        // 去掉不成对的右括号
        while (url.count { it == ')' } > url.count { it == '(' } && url.isNotEmpty()) {
            url = url.dropLast(1).trimEnd(*trailingJunk)
        }
        return url
    }

    /** 解析 yt-dlp 进度行，包含百分比/字节/速度/ETA，覆盖完成行与 Unknown。 */
    fun parseProgressLine(line: String): ParsedProgressLine? = ProgressOutputParser.parseProgress(line)

    data class ProcessingInfo(val label: String, val isFinalMediaStage: Boolean)

    /** 后处理阶段；字幕/缩略图转换可能发生在媒体下载前，不能锁死后续下载进度。 */
    fun processingInfo(line: String): ProcessingInfo? = when {
        line.startsWith("[EmbedSubtitle]") -> ProcessingInfo("嵌入字幕", true)
        line.startsWith("[Merger]") -> ProcessingInfo("合并音视频", true)
        line.startsWith("[ExtractAudio]") -> ProcessingInfo("提取音频", true)
        line.startsWith("[Metadata]") -> ProcessingInfo("写入元数据", true)
        line.startsWith("[VideoRemuxer]") -> ProcessingInfo("转换封装", true)
        line.startsWith("[VideoConvertor]") -> ProcessingInfo("转换视频", true)
        line.startsWith("[Fixup") -> ProcessingInfo("修复媒体文件", true)
        line.startsWith("[ModifyChapters]") -> ProcessingInfo("写入章节", true)
        line.startsWith("[SplitChapters]") -> ProcessingInfo("拆分章节", true)
        line.startsWith("[MoveFiles]") -> ProcessingInfo("整理文件", true)
        line.startsWith("[SubtitleConvertor]") -> ProcessingInfo("转换字幕", false)
        line.startsWith("[ThumbnailsConvertor]") -> ProcessingInfo("转换封面", false)
        else -> null
    }

    fun isProcessingLine(line: String): Boolean = processingInfo(line) != null

    fun isProgressBoundaryLine(line: String): Boolean = ProgressOutputParser.isBoundaryLine(line)

    fun isSubtitleEmbedSuccessLine(line: String): Boolean =
        line.startsWith("[EmbedSubtitle]") && line.contains("Embedding subtitles in", ignoreCase = true)

    fun isNoSubtitlesLine(line: String): Boolean =
        line.contains("There are no subtitles", ignoreCase = true) ||
            line.contains("doesn't have subtitles", ignoreCase = true) ||
            line.contains("aren't any subtitles", ignoreCase = true)

    /**
     * 下载结束后在输出目录里找最终文件。
     * 普通文件名按前缀精确匹配;命名模板(%(xxx)s)无法预知结果,用「下载前已存在文件差集」兜底。
     */
    fun findResultFile(task: DownloadTask, existingBefore: Set<String> = emptySet()): File? {
        val dir = File(task.outputDir)
        if (!dir.isDirectory) return null
        val mediaExtensions = setOf(
            "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts", "m2ts", "gif",
            "mp3", "m4a", "flac", "opus", "ogg", "oga", "wav", "aac",
        )
        fun isMedia(file: File): Boolean =
            file.isFile && file.extension.lowercase() in mediaExtensions &&
                !file.name.endsWith(".part") && !file.name.contains(".ytdl")
        fun best(candidates: List<File>): File? = candidates.maxWithOrNull(
            compareBy<File> { if (it.extension.equals(task.fileFormat, true)) 1 else 0 }
                .thenBy { it.lastModified() },
        )
        val exact = dir.listFiles()
            ?.filter { isMedia(it) && it.nameWithoutExtension == task.filename }
            ?.let(::best)
        if (exact != null) return exact
        if (task.storageMode in setOf("public", "custom")) {
            // Dedicated staging also contains completed files from an interrupted publish.
            return dir.listFiles()?.filter(::isMedia)?.let(::best)
        }
        if (task.filename.contains("%(")) {
            return dir.listFiles()
                ?.filter { isMedia(it) && !existingBefore.contains(it.absolutePath) }
                ?.let(::best)
        }
        return null
    }

    /** 取消/暂停后清理临时产物(与桌面版 cleanup_task_artifacts 一致;暂停时保留 .part) */
    fun cleanupTaskArtifacts(task: DownloadTask, keepPartial: Boolean) {
        val tempDir = File(task.outputDir, ".su-downloader/${task.taskId}")
        tempDir.deleteRecursively()
        if (task.downloadBackend in setOf(
                DownloadBackend.DOUYIN_GALLERY,
                DownloadBackend.XIAOHONGSHU_MEDIA,
            )
        ) {
            if (!keepPartial) {
                val folder = File(task.outputDir, task.filename)
                val ownedName = Regex("^\\d+(?:_live|_motion|_MP)?\\.[A-Za-z0-9]+(?:\\.part)?$")
                folder.listFiles()?.forEach { file ->
                    if (file.isFile && ownedName.matches(file.name)) file.delete()
                }
                folder.delete() // 只会删除已经为空的任务目录，不触碰同目录中的其他文件。
            }
            return
        }
        if (task.downloadBackend == DownloadBackend.TWITTER_MEDIA) {
            if (!keepPartial && task.filenameAllocated && task.conflictAction != "skip") {
                val folder = File(task.outputDir, task.filename)
                TwitterMedia.clearOutputs(folder)
                folder.delete()
            }
            return
        }
        if (!keepPartial) {
            File(task.outputDir).listFiles()?.forEach { f ->
                val stem = f.name.substringBeforeLast('.')
                val temporaryDownload = (stem == task.filename || stem.startsWith("${task.filename}.")) &&
                    (f.name.endsWith(".part") || f.name.endsWith(".ytdl"))
                val animatedGifArtifact = task.mediaKind == MediaKind.ANIMATED_GIF &&
                    (f.nameWithoutExtension == task.filename ||
                        f.name == ".${task.filename}.part.gif")
                if (temporaryDownload || animatedGifArtifact) f.delete()
            }
        }
    }

    fun statusLabelOf(status: String): String = TaskStatus.label(status)
}
