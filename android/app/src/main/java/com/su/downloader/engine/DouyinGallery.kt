package com.su.downloader.engine

import android.content.Context
import android.util.Log
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedMediaItem
import com.su.downloader.data.model.ParsedVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext

/** 抖音图集、GIF 与实况图的解析和多文件下载。 */
object DouyinGallery {
    private const val TAG = "DouyinGallery"
    private const val DETAIL_API = "https://www.douyin.com/aweme/v1/web/aweme/detail/"
    private const val SHORT_LINK_CONNECT_TIMEOUT_MS = 4_000
    private const val SHORT_LINK_READ_TIMEOUT_MS = 6_000
    private const val MAX_SHORT_LINK_HOPS = 8
    private const val MAX_SHARE_HTML_BYTES = 2 * 1024 * 1024
    internal const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private val douyinHosts = setOf(
        "douyin.com", "www.douyin.com", "m.douyin.com", "v.douyin.com",
        "iesdouyin.com", "www.iesdouyin.com",
    )
    private val mobileShareHosts = setOf("iesdouyin.com", "www.iesdouyin.com", "m.douyin.com")
    private val shortHosts = setOf("v.douyin.com", "iesdouyin.com", "www.iesdouyin.com")
    private val notePath = Regex("^/(?:share/)?(?:note|slides)/(\\d+)")
    private val videoPath = Regex("^/(?:share/)?video/(\\d+)")

    data class PreflightSharePage(val finalUrl: String, val html: String?)

    class GalleryException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private enum class TargetKind { NOTE, VIDEO, SHORT }
    private data class Target(val id: String, val kind: TargetKind)

    data class Asset(
        val imageCandidates: List<String>,
        val motionCandidates: List<String>,
        val isGif: Boolean,
    )

    data class DownloadProgress(
        val completed: Int,
        val total: Int,
        val downloadedBytes: Long,
        val speed: Long,
    )

    data class DownloadResult(
        val folder: File,
        val files: List<File>,
        val totalBytes: Long,
        val fileCount: Int,
        val imageCount: Int,
        val motionPhotoCount: Int = 0,
        val fallbackPairCount: Int = 0,
        val failedIndices: List<Int> = emptyList(),
    )

    internal fun mediaKindForCounts(imageCount: Int, motionCount: Int, gifCount: Int): MediaKind =
        when {
            imageCount > 0 && motionCount == imageCount -> MediaKind.LIVE_PHOTO
            imageCount > 0 && gifCount == imageCount -> MediaKind.GIF
            motionCount > 0 || gifCount > 0 -> MediaKind.MIXED_GALLERY
            else -> MediaKind.GALLERY
        }

    internal fun awemeIdFromUrl(rawUrl: String): String? {
        val target = classify(rawUrl) ?: return null
        return target.id.ifBlank { null }
    }

    internal fun shouldFetchDetail(rawUrl: String): Boolean =
        classify(rawUrl)?.kind == TargetKind.NOTE

    internal fun isMobileShareUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val host = uri.host.orEmpty().lowercase()
        val path = uri.path.orEmpty().lowercase()
        return host in mobileShareHosts || path.startsWith("/share/video/")
    }

    internal fun shouldStopShortLinkAt(rawUrl: String, captureShareHtml: Boolean): Boolean {
        val target = classify(rawUrl) ?: return false
        if (target.id.isBlank()) return false
        if (target.kind == TargetKind.NOTE) return true
        if (!captureShareHtml) return true
        return !isMobileShareUrl(rawUrl)
    }

    suspend fun tryParse(
        rawUrl: String,
        config: AppConfig,
        cookieFile: File?,
        onShortLinkResolved: ((String) -> Unit)? = null,
        captureShareHtml: Boolean = false,
        onSharePageCaptured: ((PreflightSharePage) -> Unit)? = null,
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        val initial = classify(rawUrl) ?: return@withContext null
        var strict = initial.kind == TargetKind.NOTE
        try {
            val target = if (initial.kind == TargetKind.SHORT) {
                val (resolved, sharePage) = resolveShortLink(
                    rawUrl,
                    config,
                    captureShareHtml = captureShareHtml,
                )
                onShortLinkResolved?.invoke(resolved)
                if (sharePage != null) onSharePageCaptured?.invoke(sharePage)
                classify(resolved) ?: return@withContext null
            } else initial
            strict = target.kind == TargetKind.NOTE
            if (target.id.isBlank() || !strict) return@withContext null
            val detail = fetchDetail(target.id, config, cookieFile)
            val assets = extractAssets(detail)
            if (assets.isEmpty()) {
                if (strict || target.kind == TargetKind.NOTE) {
                    throw GalleryException("该链接没有返回可下载的图片内容")
                }
                return@withContext null
            }
            parsedVideo(detail, assets, rawUrl)
        } catch (error: CancellationException) {
            throw error
        } catch (error: GalleryException) {
            if (strict) throw error
            Log.w(TAG, "Gallery detail unavailable; trying browser data", error)
            null
        } catch (error: Exception) {
            if (strict) {
                throw GalleryException(
                    "抖音图集解析失败：${error.message.orEmpty().ifBlank { error.javaClass.simpleName }}",
                    error,
                )
            }
            Log.w(TAG, "Gallery detail unavailable; trying browser data", error)
            null
        }
    }

    internal fun plan(task: DownloadTask, assets: List<Asset>) = galleryResources(
        task, assets.map { GalleryAsset(it.imageCandidates, it.motionCandidates, it.isGif) },
    )

    suspend fun download(
        context: Context,
        task: DownloadTask,
        config: AppConfig,
        cookieFile: File?,
        folder: File,
        onComposeProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
        onProgress: (DownloadProgress) -> Unit,
    ): DownloadResult {
        val detail = detailForDownload(task.url, config, cookieFile)
        val assets = extractAssets(detail)
        if (assets.isEmpty()) throw GalleryException("作品没有返回可下载的图片内容")

        val resources = plan(task, assets)
        if (resources.isEmpty()) throw CollectionDownloadException("当前下载内容选择没有可用资源", task.selectedIndices)

        withContext(Dispatchers.IO) { folder.mkdirs() }
        val startedAt = System.nanoTime()
        val width = maxOf(2, assets.size.toString().length)
        val failed = (task.selectedIndices - resources.map { it.index }.toSet()).toSortedSet()
        var downloadedBytes = 0L
        val downloaded = mutableListOf<DownloadedResource>()
        var lastError = ""
        for ((completedBefore, resource) in resources.withIndex()) {
            coroutineContext.ensureActive()
            val stem = resource.stem(width)
            try {
                val file = downloadOne(
                    resource.candidates, folder, stem, resource.motion, resource.gif, config, cookieFile,
                )
                downloaded += DownloadedResource(resource, file)
                downloadedBytes += file.length()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                coroutineContext.ensureActive()
                failed += resource.index
                lastError = error.message.orEmpty()
                folder.listFiles()?.filter { it.isFile && it.name.startsWith("$stem.") && it.name.endsWith(".part") }
                    ?.forEach(File::delete)
            }
            val elapsedSeconds = ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
            onProgress(
                DownloadProgress(
                    completed = completedBefore + 1,
                    total = resources.size,
                    downloadedBytes = downloadedBytes,
                    speed = (downloadedBytes / elapsedSeconds).toLong(),
                ),
            )
        }
        if (downloaded.isEmpty()) {
            throw CollectionDownloadException("抖音全部资源下载失败：$lastError", failed.toList())
        }
        val finalized = if (task.gallerySelection == GallerySelection.SMART) {
            finalizeMotionPhotos(context, downloaded, folder, width, onComposeProgress)
        } else {
            FinalizedDownload(downloaded.map { it.file }, 0, 0)
        }
        return DownloadResult(
            folder = folder,
            files = finalized.files,
            totalBytes = finalized.files.sumOf { it.length() },
            fileCount = finalized.files.size,
            imageCount = assets.size,
            motionPhotoCount = finalized.motionPhotoCount,
            fallbackPairCount = finalized.fallbackPairCount,
            failedIndices = failed.toList(),
        )
    }

    private data class DownloadedResource(val resource: GalleryResource, val file: File)

    private data class FinalizedDownload(
        val files: List<File>,
        val motionPhotoCount: Int,
        val fallbackPairCount: Int,
    )

    private suspend fun finalizeMotionPhotos(
        context: Context,
        downloaded: List<DownloadedResource>,
        folder: File,
        width: Int,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): FinalizedDownload {
        val files = mutableListOf<File>()
        var motionPhotoCount = 0
        var fallbackPairCount = 0
        val groups = downloaded.groupBy { it.resource.index }.toSortedMap()
        val totalPairs = groups.values.count { group ->
            val image = group.firstOrNull { !it.resource.motion }
            image != null && !image.resource.gif && group.any { it.resource.motion }
        }
        var completedPairs = 0
        if (totalPairs > 0) onProgress(0, totalPairs)
        groups.forEach { (index, group) ->
            val image = group.firstOrNull { !it.resource.motion }
            val motion = group.firstOrNull { it.resource.motion }
            if (image != null && motion != null && !image.resource.gif) {
                val stem = (index + 1).toString().padStart(width, '0')
                val composedFiles = runCatching {
                    if (VivoLivePhotoComposer.isVivoDevice()) {
                        val pair = VivoLivePhotoComposer.compose(
                            context = context,
                            image = image.file,
                            video = motion.file,
                            outputImage = File(folder, "$stem.jpg"),
                            outputVideo = File(folder, "$stem.mp4"),
                        )
                        listOf(pair.image, pair.video)
                    } else {
                        // 标准 Motion Photo 读取器允许忽略文件名不以 MP 结尾的文件。
                        listOf(
                            MotionPhotoComposer.compose(
                                image.file,
                                motion.file,
                                File(folder, "${stem}_MP.jpg"),
                            ),
                        )
                    }
                }.onFailure { error ->
                    Log.w(TAG, "live photo compose failed for item ${index + 1}", error)
                }.getOrNull()
                if (composedFiles != null) {
                    val outputs = composedFiles.map { it.absolutePath }.toSet()
                    listOf(image.file, motion.file)
                        .filterNot { it.absolutePath in outputs }
                        .forEach(File::delete)
                    files += composedFiles
                    motionPhotoCount++
                } else {
                    files += group.map { it.file }
                    fallbackPairCount++
                }
                completedPairs++
                onProgress(completedPairs, totalPairs)
            } else {
                files += group.map { it.file }
            }
        }
        return FinalizedDownload(files.distinctBy { it.absolutePath }, motionPhotoCount, fallbackPairCount)
    }

    private fun classify(rawUrl: String): Target? {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return null
        val host = uri.host.orEmpty().lowercase()
        if (host !in douyinHosts) return null
        val path = uri.path.orEmpty().ifBlank { "/" }
        notePath.find(path)?.let { return Target(it.groupValues[1], TargetKind.NOTE) }
        videoPath.find(path)?.let { return Target(it.groupValues[1], TargetKind.VIDEO) }
        val modalId = uri.rawQuery.orEmpty().split('&')
            .mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 } }
            .firstOrNull { it[0] == "modal_id" }
            ?.get(1)
            .orEmpty()
        if (modalId.all(Char::isDigit) && modalId.isNotBlank()) {
            return Target(modalId, TargetKind.VIDEO)
        }
        if (host in shortHosts) return Target("", TargetKind.SHORT)
        return null
    }

    internal fun parsedVideo(
        detail: JSONObject,
        assets: List<Asset>,
        originalUrl: String,
    ): ParsedVideo {
        val id = detail.optString("aweme_id")
        val description = detail.optString("desc").trim()
        val uploader = detail.optJSONObject("author")?.optString("nickname").orEmpty()
            .ifBlank { "未知作者" }
        val motionCount = assets.count { it.motionCandidates.isNotEmpty() }
        val gifCount = assets.count { it.isGif }
        val kind = mediaKindForCounts(assets.size, motionCount, gifCount)
        val thumbnail = assets.firstNotNullOfOrNull { it.imageCandidates.firstOrNull() }.orEmpty()
        return ParsedVideo(
            id = id,
            title = description.ifBlank { "抖音图集-$id" },
            uploader = uploader,
            duration = 0,
            thumbnail = thumbnail,
            webpageUrl = "https://www.douyin.com/note/$id".takeIf { id.isNotBlank() } ?: originalUrl,
            site = "Douyin",
            formats = emptyList(),
            estimatedSize = 0,
            bestVideoEdge = 0,
            mediaKind = kind,
            downloadBackend = DownloadBackend.DOUYIN_GALLERY,
            items = assets.mapIndexed { index, asset ->
                ParsedMediaItem(
                    index = index,
                    kind = when {
                        asset.motionCandidates.isNotEmpty() -> "live"
                        asset.isGif -> "gif"
                        else -> "image"
                    },
                    thumbnail = asset.imageCandidates.firstOrNull().orEmpty(),
                )
            },
            imageCount = assets.size,
            motionCount = motionCount,
            gifCount = gifCount,
        )
    }

    internal fun imageEntries(detail: JSONObject): JSONArray? = listOfNotNull(
        detail.optJSONArray("images"),
        detail.optJSONObject("imagePostInfo")?.optJSONArray("images"),
        detail.optJSONObject("image_post_info")?.optJSONArray("images"),
    ).firstOrNull { it.length() > 0 }

    internal fun extractAssets(detail: JSONObject): List<Asset> {
        val images = imageEntries(detail) ?: return emptyList()
        return buildList {
            for (index in 0 until images.length()) {
                val item = images.optJSONObject(index) ?: continue
                var imageCandidates = urlCandidates(item.opt("url_list")) +
                    urlCandidates(item.opt("urlList"))
                if (imageCandidates.isEmpty()) {
                    imageCandidates = listOf("displayImage", "originImage", "imageURL", "imageUrl")
                        .flatMap { urlCandidates(item.opt(it)) }
                }
                if (imageCandidates.isEmpty()) {
                    imageCandidates = urlCandidates(item.opt("download_url_list")) +
                        urlCandidates(item.opt("downloadUrlList")) + urlCandidates(item.opt("downloadImage"))
                }
                val video = item.optJSONObject("video") ?: item.optJSONObject("livePhoto")
                val motionCandidates = if (video == null) emptyList() else buildList {
                    listOf("play_addr", "playAddr", "download_addr", "downloadAddr", "playApi").forEach { key ->
                        addAll(urlCandidates(video.opt(key)))
                    }
                    val rates = video.optJSONArray("bitRateList") ?: video.optJSONArray("bit_rate")
                    if (rates != null) for (rateIndex in 0 until rates.length()) {
                        val rate = rates.optJSONObject(rateIndex) ?: continue
                        addAll(urlCandidates(rate.opt("playAddr")))
                        addAll(urlCandidates(rate.opt("play_addr")))
                    }
                }.distinct()
                val markers = listOf(
                    "format", "image_type", "imageType", "mime_type", "mimeType", "type",
                ).map { item.optString(it) }
                val isGif = markers.any { it.contains("gif", ignoreCase = true) } ||
                    imageCandidates.any { runCatching { URI(it).path.orEmpty().endsWith(".gif", true) }.getOrDefault(false) }
                imageCandidates = imageCandidates.distinct()
                if (imageCandidates.isNotEmpty() || motionCandidates.isNotEmpty()) {
                    add(Asset(imageCandidates, motionCandidates, isGif))
                }
            }
        }
    }

    private fun urlCandidates(value: Any?): List<String> = when (value) {
        is String -> listOf(value).filter { it.startsWith("http") }
        is JSONArray -> buildList {
            for (index in 0 until value.length()) addAll(urlCandidates(value.opt(index)))
        }
        is JSONObject -> buildList {
            listOf("url_list", "urlList", "src", "url").forEach { key ->
                addAll(urlCandidates(value.opt(key)))
            }
        }
        else -> emptyList()
    }.distinct()

    private suspend fun detailForDownload(
        rawUrl: String,
        config: AppConfig,
        cookieFile: File?,
    ): JSONObject {
        DouyinWebResolver.cachedGalleryDetail(rawUrl)?.let { return it }
        try {
            val detail = withContext(Dispatchers.IO) {
                val initial = classify(rawUrl) ?: throw GalleryException("无法识别该抖音图集链接")
                val target = if (initial.kind == TargetKind.SHORT) {
                    classify(resolveShortLink(rawUrl, config).first)
                        ?: throw GalleryException("无法从抖音短链中识别作品 ID")
                } else initial
                if (target.id.isBlank()) throw GalleryException("无法从链接中识别作品 ID")
                fetchDetail(target.id, config, cookieFile)
            }
            if (extractAssets(detail).isNotEmpty()) return detail
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Gallery download detail unavailable; trying browser data", error)
        }
        return DouyinWebResolver.resolve(rawUrl, config).galleryDetail
            ?: throw GalleryException("浏览器没有返回可下载的图集资源，请重新解析该作品")
    }

    private fun fetchDetail(awemeId: String, config: AppConfig, cookieFile: File?): JSONObject {
        val query = listOf(
            "aweme_id" to awemeId,
            "device_platform" to "webapp",
            "aid" to "6383",
        ).joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        val payload = requestBytes("$DETAIL_API?$query", config, cookieFile).first
        val root = runCatching { JSONObject(payload.toString(Charsets.UTF_8)) }.getOrElse {
            throw GalleryException("抖音接口返回了无效数据", it)
        }
        return root.optJSONObject("aweme_detail")
            ?: throw GalleryException(
                "抖音未返回图集信息，请到“设置 → 网络与认证”打开抖音并保存 Cookie 后重试",
            )
    }

    private fun resolveShortLink(
        rawUrl: String,
        config: AppConfig,
        captureShareHtml: Boolean = false,
    ): Pair<String, PreflightSharePage?> {
        var currentUrl = rawUrl
        var lastClassifiedUrl: String? = null
        var shareFetchAttempted = false
        for (hop in 0 until MAX_SHORT_LINK_HOPS) {
            val fetchingShareHtml = captureShareHtml &&
                lastClassifiedUrl != null &&
                isMobileShareUrl(currentUrl)
            if (fetchingShareHtml) shareFetchAttempted = true
            val connection = try {
                openConnection(currentUrl, config)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (lastClassifiedUrl != null) {
                    runCatching { Log.w(TAG, "Short link hop failed after target lock: ${error.message}") }
                    return lastClassifiedUrl to if (shareFetchAttempted) {
                        PreflightSharePage(lastClassifiedUrl, null)
                    } else null
                }
                throw error
            }
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = SHORT_LINK_CONNECT_TIMEOUT_MS
                connection.readTimeout = SHORT_LINK_READ_TIMEOUT_MS
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Referer", "https://www.douyin.com/")
                connection.setRequestProperty(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                )
                connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isBlank()) {
                        val fallback = lastClassifiedUrl ?: currentUrl
                        return fallback to if (shareFetchAttempted) {
                            PreflightSharePage(fallback, null)
                        } else null
                    }
                    val nextUrl = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull()
                    val scheme = nextUrl?.let { runCatching { URI(it).scheme?.lowercase() }.getOrNull() }
                    if (nextUrl == null || scheme !in setOf("http", "https")) {
                        val fallback = lastClassifiedUrl ?: currentUrl
                        return fallback to if (shareFetchAttempted) {
                            PreflightSharePage(fallback, null)
                        } else null
                    }
                    if (classify(nextUrl)?.id?.isNotBlank() == true) {
                        lastClassifiedUrl = nextUrl
                    }
                    if (shouldStopShortLinkAt(nextUrl, captureShareHtml)) {
                        return nextUrl to if (shareFetchAttempted) {
                            PreflightSharePage(nextUrl, null)
                        } else null
                    }
                    currentUrl = nextUrl
                    continue
                }
                if (code in 200..299) {
                    val finalUrl = connection.url?.toString()?.ifBlank { currentUrl } ?: currentUrl
                    val shouldReadHtml = captureShareHtml &&
                        isMobileShareUrl(finalUrl) &&
                        classify(finalUrl)?.kind == TargetKind.VIDEO
                    if (shouldReadHtml) {
                        val html = readBoundedUtf8(connection, MAX_SHARE_HTML_BYTES)
                        return finalUrl to PreflightSharePage(finalUrl, html)
                    }
                    return finalUrl to if (shareFetchAttempted) {
                        PreflightSharePage(finalUrl, null)
                    } else null
                }
                if (lastClassifiedUrl != null) {
                    runCatching { Log.w(TAG, "Short link returned HTTP $code after target lock") }
                    return lastClassifiedUrl to if (shareFetchAttempted) {
                        PreflightSharePage(lastClassifiedUrl, null)
                    } else null
                }
                throw GalleryException("抖音请求失败（HTTP $code）")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (lastClassifiedUrl != null) {
                    runCatching { Log.w(TAG, "Short link hop failed after target lock: ${error.message}") }
                    return lastClassifiedUrl to if (shareFetchAttempted) {
                        PreflightSharePage(lastClassifiedUrl, null)
                    } else null
                }
                throw error
            } finally {
                connection.disconnect()
            }
        }
        val fallback = lastClassifiedUrl ?: currentUrl
        return fallback to if (shareFetchAttempted) PreflightSharePage(fallback, null) else null
    }

    private fun readBoundedUtf8(connection: HttpURLConnection, maxBytes: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        connection.inputStream.use { input ->
            var remaining = maxBytes
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun requestBytes(
        rawUrl: String,
        config: AppConfig,
        cookieFile: File?,
        headersOnly: Boolean = false,
    ): Pair<ByteArray, String> {
        val connection = openConnection(rawUrl, config)
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", "https://www.douyin.com/")
            connection.setRequestProperty("Accept", "application/json,text/plain,*/*")
            cookieHeader(cookieFile)?.let { connection.setRequestProperty("Cookie", it) }
            val code = connection.responseCode
            if (code !in 200..299) throw GalleryException("抖音请求失败（HTTP $code）")
            // The redirect chain has completed by the time responseCode is available.
            val bytes = if (headersOnly) ByteArray(0) else connection.inputStream.use { it.readBytes() }
            return bytes to connection.url.toString()
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadOne(
        candidates: List<String>,
        folder: File,
        stem: String,
        motion: Boolean,
        gif: Boolean,
        config: AppConfig,
        cookieFile: File?,
    ): File = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        for (rawUrl in candidates) {
            coroutineContext.ensureActive()
            val connection = openConnection(rawUrl, config)
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 45_000
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Referer", "https://www.douyin.com/")
                cookieHeader(cookieFile)?.let { connection.setRequestProperty("Cookie", it) }
                val code = connection.responseCode
                if (code !in 200..299) {
                    errors += "HTTP $code"
                    continue
                }
                val suffix = if (motion) {
                    motionSuffix(rawUrl, connection.contentType)
                } else {
                    imageSuffix(rawUrl, connection.contentType, gif)
                }
                val target = File(folder, "$stem$suffix")
                if (target.isFile && target.length() > 0L) return@withContext target
                val partial = File(folder, "$stem$suffix.part")
                partial.delete()
                connection.inputStream.use { input ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                if (partial.length() <= 0L) {
                    partial.delete()
                    errors += "返回空内容"
                    continue
                }
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                return@withContext target
            } catch (error: Exception) {
                coroutineContext.ensureActive()
                errors += error.message.orEmpty().ifBlank { error.javaClass.simpleName }
            } finally {
                connection.disconnect()
            }
        }
        throw GalleryException("资源下载失败：${errors.take(2).joinToString("；")}")
    }

    private fun imageSuffix(rawUrl: String, contentType: String?, gif: Boolean): String {
        val type = contentType.orEmpty().substringBefore(';').lowercase()
        val byType = mapOf(
            "image/jpeg" to ".jpg", "image/jpg" to ".jpg", "image/png" to ".png",
            "image/webp" to ".webp", "image/gif" to ".gif", "image/heic" to ".heic",
            "image/heif" to ".heif", "image/avif" to ".avif", "image/bmp" to ".bmp",
        )[type]
        if (byType != null) return byType
        val path = runCatching { URI(rawUrl).path.orEmpty().lowercase() }.getOrDefault("")
        val ext = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".heic", ".heif", ".avif", ".bmp")
            .firstOrNull(path::endsWith)
        return when {
            ext == ".jpeg" -> ".jpg"
            ext != null -> ext
            gif -> ".gif"
            else -> ".jpg"
        }
    }

    private fun motionSuffix(rawUrl: String, contentType: String?): String {
        val type = contentType.orEmpty().substringBefore(';').lowercase()
        mapOf("video/mp4" to ".mp4", "video/quicktime" to ".mov", "video/webm" to ".webm")[type]
            ?.let { return it }
        val path = runCatching { URI(rawUrl).path.orEmpty().lowercase() }.getOrDefault("")
        return listOf(".mp4", ".mov", ".webm").firstOrNull(path::endsWith) ?: ".mp4"
    }

    private fun openConnection(rawUrl: String, config: AppConfig): HttpURLConnection {
        val url = URL(rawUrl)
        return url.openConnection(ProxyPolicy.javaProxy(config, rawUrl, site = "Douyin")) as HttpURLConnection
    }

    private fun cookieHeader(cookieFile: File?): String? {
        if (cookieFile?.isFile != true) return null
        val now = System.currentTimeMillis() / 1000L
        val values = cookieFile.useLines { lines ->
            lines.mapNotNull { raw ->
                val line = raw.trim()
                if (line.isBlank() || (line.startsWith('#') && !line.startsWith("#HttpOnly_"))) {
                    return@mapNotNull null
                }
                val fields = line.split('\t')
                if (fields.size < 7) return@mapNotNull null
                val domain = fields[0].removePrefix("#HttpOnly_").lowercase()
                if (!domain.contains("douyin.com")) return@mapNotNull null
                val expires = fields[4].toLongOrNull() ?: 0L
                if (expires in 1 until now) return@mapNotNull null
                "${fields[5]}=${fields[6]}"
            }.toList()
        }
        return values.distinct().takeIf { it.isNotEmpty() }?.joinToString("; ")
    }
}
