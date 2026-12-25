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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** 小红书图文、实况图和静态/实况混合笔记的解析与多文件下载。 */
object XiaohongshuMedia {
    private const val TAG = "XiaohongshuMedia"
    private const val MAX_RESOURCE_CONCURRENCY = 3
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private val pageHosts = setOf("xiaohongshu.com", "www.xiaohongshu.com")
    private val shortHosts = setOf("xhslink.com", "www.xhslink.com", "xhslink.cn", "www.xhslink.cn")
    private val imageTraceNamespaces = setOf(
        "spectrum",
        "notes_pre_post",
        "notes_uhdr",
        "note_pre_post_uhdr",
    )
    private val imageUrlKeys = listOf(
        "original", "origin", "originImg", "origin_img",
        "urlOriginal", "url_original", "urlSizeOriginal", "url_size_original",
        "urlSizeLarge", "url_size_large", "urlMultiLevel", "url_multi_level",
        "urlDefault", "url_default", "urlPre", "url_pre",
        "downloadUrl", "download_url", "downloadUrlList", "download_url_list",
        "url", "src", "urlList", "url_list",
    )
    private val notePath = Regex("/(?:explore|discovery/item|search_result)/([0-9a-fA-F]{16,})")

    class MediaException(message: String, cause: Throwable? = null) : Exception(message, cause)

    internal data class Asset(
        val imageCandidates: List<String>,
        val motionCandidates: List<String>,
        val thumbnailUrl: String = "",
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
        val failedResourceCount: Int = 0,
        val failedIndices: List<Int> = emptyList(),
    )

    internal data class NotePage(
        val note: JSONObject,
        val noteId: String,
        val canonicalUrl: String,
    )

    private data class DownloadedResource(val resource: GalleryResource, val file: File)

    private data class ResourceOutcome(
        val downloaded: DownloadedResource? = null,
        val error: String = "",
    )

    private data class FinalizedDownload(
        val files: List<File>,
        val motionPhotoCount: Int,
        val fallbackPairCount: Int,
    )

    internal fun mediaKindForAssets(assets: List<Asset>): MediaKind {
        val motionCount = assets.count { it.motionCandidates.isNotEmpty() }
        return when {
            assets.isNotEmpty() && motionCount == assets.size &&
                assets.all { it.imageCandidates.isNotEmpty() } -> MediaKind.LIVE_PHOTO
            motionCount > 0 -> MediaKind.MIXED_GALLERY
            else -> MediaKind.GALLERY
        }
    }

    /**
     * 视频笔记继续交给 yt-dlp，以保留画质/编码选择；只有集合型媒体在这里接管。
     * 页面结构变化或风控导致读取失败时也回退 yt-dlp，避免破坏已有视频下载。
     */
    suspend fun tryParse(
        rawUrl: String,
        config: AppConfig,
        cookieFile: File?,
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        if (!isXiaohongshuUrl(rawUrl)) return@withContext null
        val page = try {
            loadNotePage(rawUrl, config, cookieFile)
        } catch (error: Exception) {
            Log.w(TAG, "collection probe failed; falling back to yt-dlp: ${error.message}")
            return@withContext null
        }
        if (isVideoNote(page.note)) return@withContext null
        val assets = extractAssets(page.note)
        if (assets.isEmpty()) {
            throw MediaException("小红书作品没有返回可下载的图片或实况内容")
        }
        parsedVideo(page, assets)
    }

    internal fun plan(task: DownloadTask, assets: List<Asset>) = galleryResources(
        task, assets.map { GalleryAsset(it.imageCandidates, it.motionCandidates) },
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
        val page = withContext(Dispatchers.IO) {
            loadNotePage(task.url, config, cookieFile)
        }
        if (isVideoNote(page.note)) throw MediaException("该作品是视频笔记，请重新解析后下载")
        val assets = extractAssets(page.note)
        if (assets.isEmpty()) throw MediaException("作品没有返回可下载的图片或实况内容")

        val resources = plan(task, assets)
        if (resources.isEmpty()) throw CollectionDownloadException("当前下载内容选择没有可用资源", task.selectedIndices)

        withContext(Dispatchers.IO) { folder.mkdirs() }
        val width = maxOf(2, assets.size.toString().length)
        val failed = (task.selectedIndices - resources.map { it.index }.toSet()).toSortedSet()
        val startedAt = System.nanoTime()
        val downloadedBytes = AtomicLong(0L)
        val completedResources = AtomicInteger(0)
        val progressMutex = Mutex()
        val outcomes = coroutineScope {
            val semaphore = Semaphore(minOf(MAX_RESOURCE_CONCURRENCY, resources.size))
            resources.map { resource ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        val stem = resource.stem(width)
                        val outcome = try {
                            ResourceOutcome(
                                downloaded = downloadResourceWithRefresh(
                                    resource = resource,
                                    taskUrl = task.url,
                                    page = page,
                                    folder = folder,
                                    stem = stem,
                                    config = config,
                                    cookieFile = cookieFile,
                                ),
                            )
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            coroutineContext.ensureActive()
                            cleanupResourcePartials(folder, stem)
                            val message = error.message.orEmpty().ifBlank { error.javaClass.simpleName }
                            Log.w(
                                TAG,
                                "resource ${resource.index + 1}${if (resource.motion) " motion" else " image"} " +
                                    "failed after refresh: $message",
                            )
                            ResourceOutcome(error = message)
                        }
                        progressMutex.withLock {
                            val totalBytes = downloadedBytes.addAndGet(outcome.downloaded?.file?.length() ?: 0L)
                            val completed = completedResources.incrementAndGet()
                            val elapsedSeconds =
                                ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
                            onProgress(
                                DownloadProgress(
                                    completed = completed,
                                    total = resources.size,
                                    downloadedBytes = totalBytes,
                                    speed = (totalBytes / elapsedSeconds).toLong(),
                                ),
                            )
                        }
                        outcome
                    }
                }
            }.awaitAll()
        }
        val downloaded = outcomes.mapNotNull(ResourceOutcome::downloaded)
        outcomes.forEachIndexed { position, outcome ->
            if (outcome.downloaded == null) failed += resources[position].index
        }
        if (downloaded.isEmpty()) {
            val reasons = outcomes.map(ResourceOutcome::error).filter(String::isNotBlank).distinct().take(2)
            throw CollectionDownloadException("小红书全部资源下载失败：${reasons.joinToString("；")}", failed.toList())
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
            failedResourceCount = outcomes.count { it.downloaded == null },
        )
    }

    private suspend fun downloadResourceWithRefresh(
        resource: GalleryResource,
        taskUrl: String,
        page: NotePage,
        folder: File,
        stem: String,
        config: AppConfig,
        cookieFile: File?,
    ): DownloadedResource {
        try {
            return DownloadedResource(
                resource,
                downloadOne(
                    candidates = resource.candidates,
                    folder = folder,
                    stem = stem,
                    motion = resource.motion,
                    config = config,
                    cookieFile = cookieFile,
                    referer = page.canonicalUrl,
                ),
            )
        } catch (firstError: MediaException) {
            coroutineContext.ensureActive()
            cleanupResourcePartials(folder, stem)
            Log.i(TAG, "resource ${resource.index + 1} failed; refreshing note page before retry")
            val refreshedPage = try {
                withContext(Dispatchers.IO) { loadNotePage(taskUrl, config, cookieFile) }
            } catch (refreshError: Exception) {
                coroutineContext.ensureActive()
                throw MediaException(
                    "${firstError.message.orEmpty()}；刷新资源地址失败：${refreshError.message.orEmpty()}",
                    refreshError,
                )
            }
            val refreshedAsset = extractAssets(refreshedPage.note).getOrNull(resource.index)
            val refreshedCandidates = if (resource.motion) {
                refreshedAsset?.motionCandidates
            } else {
                refreshedAsset?.imageCandidates
            }.orEmpty()
            if (refreshedCandidates.isEmpty()) {
                throw MediaException("${firstError.message.orEmpty()}；刷新后没有找到对应资源", firstError)
            }
            val refreshedResource = resource.copy(candidates = refreshedCandidates)
            return try {
                DownloadedResource(
                    refreshedResource,
                    downloadOne(
                        candidates = refreshedCandidates,
                        folder = folder,
                        stem = stem,
                        motion = resource.motion,
                        config = config,
                        cookieFile = cookieFile,
                        referer = refreshedPage.canonicalUrl,
                    ),
                )
            } catch (retryError: MediaException) {
                throw MediaException("${retryError.message.orEmpty()}（刷新后仍失败）", retryError)
            }
        }
    }

    private fun cleanupResourcePartials(folder: File, stem: String) {
        folder.listFiles()
            ?.filter { it.isFile && it.name.startsWith("$stem.") && it.name.endsWith(".part") }
            ?.forEach(File::delete)
    }

    internal fun extractInitialState(html: String): JSONObject {
        val marker = Regex("(?:window\\.)?__INITIAL_STATE__\\s*=").find(html)
            ?: throw MediaException("页面没有返回小红书作品数据")
        val start = html.indexOf('{', marker.range.last + 1)
        if (start < 0) throw MediaException("页面中的作品数据格式不正确")
        val raw = balancedObject(html, start)
            ?: throw MediaException("页面中的作品数据不完整")
        return runCatching { JSONObject(sanitizeJsLiterals(raw)) }.getOrElse {
            throw MediaException("小红书作品数据解析失败", it)
        }
    }

    internal fun findNote(state: JSONObject, preferredId: String = ""): JSONObject? {
        val noteRoot = state.optJSONObject("note")
        val detailMap = noteRoot?.optJSONObject("noteDetailMap")
        if (detailMap != null) {
            if (preferredId.isNotBlank()) {
                unwrapNote(detailMap.optJSONObject(preferredId))?.let { return it }
            }
            val keys = detailMap.keys()
            while (keys.hasNext()) {
                unwrapNote(detailMap.optJSONObject(keys.next()))?.let { return it }
            }
        }
        listOf(
            noteRoot?.opt("noteDetail"),
            state.optJSONObject("noteData")?.opt("note"),
            state.optJSONObject("noteData")?.optJSONObject("data")?.opt("note"),
            state.optJSONObject("noteData")?.opt("data"),
            state.optJSONObject("data")?.opt("note"),
        ).forEach { candidate -> unwrapNote(candidate as? JSONObject)?.let { return it } }
        return findNoteRecursively(state, preferredId, depth = 0)
    }

    internal fun extractAssets(note: JSONObject): List<Asset> {
        val images = note.optJSONArray("imageList") ?: note.optJSONArray("images") ?: return emptyList()
        return buildList {
            for (index in 0 until images.length()) {
                val item = images.optJSONObject(index) ?: continue
                val imageCandidates = imageCandidates(item)
                val motionCandidates = motionCandidates(item)
                if (imageCandidates.isNotEmpty() || motionCandidates.isNotEmpty()) {
                    add(Asset(imageCandidates, motionCandidates, thumbnailCandidate(item, imageCandidates)))
                }
            }
        }
    }

    internal fun parsedVideo(page: NotePage, assets: List<Asset>): ParsedVideo {
        val note = page.note
        val title = note.optString("title").trim().ifBlank { note.optString("desc").trim() }
        val user = note.optJSONObject("user")
        val uploader = listOf("nickname", "nickName", "name")
            .firstNotNullOfOrNull { key -> user?.optString(key)?.takeIf(String::isNotBlank) }
            ?: "未知作者"
        val motionCount = assets.count { it.motionCandidates.isNotEmpty() }
        return ParsedVideo(
            id = page.noteId,
            title = title.ifBlank { "小红书作品-${page.noteId}" },
            uploader = uploader,
            duration = 0,
            thumbnail = assets.firstNotNullOfOrNull { asset ->
                asset.thumbnailUrl.takeIf(String::isNotBlank)
                    ?: asset.imageCandidates.firstOrNull()
            }.orEmpty(),
            webpageUrl = page.canonicalUrl,
            site = "Xiaohongshu",
            formats = emptyList(),
            estimatedSize = 0,
            bestVideoEdge = 0,
            mediaKind = mediaKindForAssets(assets),
            downloadBackend = DownloadBackend.XIAOHONGSHU_MEDIA,
            items = assets.mapIndexed { index, asset ->
                ParsedMediaItem(
                    index = index,
                    kind = if (asset.motionCandidates.isNotEmpty()) "live" else "image",
                    thumbnail = asset.imageCandidates.firstOrNull().orEmpty(),
                )
            },
            imageCount = assets.size,
            motionCount = motionCount,
        )
    }

    private fun loadNotePage(rawUrl: String, config: AppConfig, cookieFile: File?): NotePage {
        val initialResponse = requestPage(rawUrl, config, cookieFile)
        // 短链请求本身不能携带 xiaohongshu.com Cookie；跳转完成后重新请求正式页。
        val response = if (isShortUrl(rawUrl) && initialResponse.second != rawUrl) {
            requestPage(initialResponse.second, config, cookieFile)
        } else {
            initialResponse
        }
        val noteId = noteIdFromUrl(response.second) ?: noteIdFromUrl(rawUrl).orEmpty()
        val state = extractInitialState(response.first)
        val note = findNote(state, noteId)
            ?: throw MediaException("页面没有找到对应的小红书作品")
        val resolvedId = noteIdOf(note).ifBlank { noteId }
        return NotePage(note, resolvedId, response.second)
    }

    private fun requestPage(
        rawUrl: String,
        config: AppConfig,
        cookieFile: File?,
    ): Pair<String, String> {
        val connection = openConnection(rawUrl, config)
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", "https://www.xiaohongshu.com/")
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            cookieHeader(cookieFile, rawUrl)?.let { connection.setRequestProperty("Cookie", it) }
            val code = connection.responseCode
            if (code !in 200..299) throw MediaException("小红书请求失败（HTTP $code）")
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } to
                connection.url.toString()
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadOne(
        candidates: List<String>,
        folder: File,
        stem: String,
        motion: Boolean,
        config: AppConfig,
        cookieFile: File?,
        referer: String,
    ): File = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        for (rawUrl in candidates) {
            coroutineContext.ensureActive()
            val connection = openConnection(rawUrl, config)
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 45_000
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Referer", referer)
                cookieHeader(cookieFile, rawUrl)?.let { connection.setRequestProperty("Cookie", it) }
                val code = connection.responseCode
                if (code !in 200..299) {
                    Log.d(TAG, "candidate failed: HTTP $code ${diagnosticUrl(rawUrl)}")
                    errors += "HTTP $code"
                    continue
                }
                val suffix = if (motion) {
                    motionSuffix(rawUrl, connection.contentType)
                } else {
                    imageSuffix(rawUrl, connection.contentType)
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
                Log.d(TAG, "candidate succeeded: ${diagnosticUrl(rawUrl)}")
                return@withContext target
            } catch (error: Exception) {
                coroutineContext.ensureActive()
                Log.d(TAG, "candidate error: ${diagnosticUrl(rawUrl)} ${error.message.orEmpty()}")
                errors += error.message.orEmpty().ifBlank { error.javaClass.simpleName }
            } finally {
                connection.disconnect()
            }
        }
        throw MediaException("小红书资源下载失败：${errors.take(2).joinToString("；")}")
    }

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
            group.any { !it.resource.motion } && group.any { it.resource.motion }
        }
        var completedPairs = 0
        if (totalPairs > 0) onProgress(0, totalPairs)
        groups.forEach { (index, group) ->
            val image = group.firstOrNull { !it.resource.motion }
            val motion = group.firstOrNull { it.resource.motion }
            if (image != null && motion != null) {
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

    private fun imageCandidates(item: JSONObject): List<String> {
        val sourceUrls = mutableListOf<String>()
        val directOriginals = mutableListOf<String>()
        val explicitTraceIds = mutableListOf<String>()

        listOf("traceId", "trace_id", "fileId", "file_id").forEach { key ->
            sanitizeImageTraceId(item.optString(key))?.let(explicitTraceIds::add)
        }
        val infoList = item.optJSONArray("infoList") ?: item.optJSONArray("info_list")
        if (infoList != null) {
            for (index in 0 until infoList.length()) {
                val info = infoList.optJSONObject(index) ?: continue
                val urls = directUrlCandidates(info)
                sourceUrls += urls
                if (!info.optString("imageScene").contains("WM", true)) {
                    directOriginals += urls.filter(::isDirectOriginalImageUrl)
                }
            }
        }
        val itemUrls = directUrlCandidates(item)
        sourceUrls += itemUrls
        directOriginals += itemUrls.filter(::isDirectOriginalImageUrl)
        // URL 路径可能比 traceId 字段多出 notes_pre_post/spectrum 命名空间，必须优先使用。
        val traceIds = sourceUrls.mapNotNull(::traceIdFromImageUrl) + explicitTraceIds

        return buildList {
            // 平台原生返回的原图/大图地址通常包含当前有效签名，应优先于推导 CDN。
            addAll(directOriginals)
            sourceUrls.mapNotNull(::unwatermarkedSourceUrl)
                .filterNot(::isWatermarkedImageUrl)
                .forEach { add(it) }
            traceIds.distinct().forEach { addAll(originalImageCandidates(it)) }
        }.filter(::isHttpUrl).distinct()
    }

    /** UI 优先加载无水印 CDN 的缩放图，避免直接解码数 MB 原图或 HEIC 导致封面空白。 */
    private fun thumbnailCandidate(item: JSONObject, imageCandidates: List<String>): String {
        noWatermarkThumbnailCandidate(imageCandidates)?.let { return it }
        val infoList = item.optJSONArray("infoList") ?: item.optJSONArray("info_list")
        if (infoList != null) {
            for (index in 0 until infoList.length()) {
                val info = infoList.optJSONObject(index) ?: continue
                if (info.optString("imageScene").contains("WM", true)) continue
                thumbnailUrlCandidates(info).firstOrNull()?.let { return it }
            }
        }
        return thumbnailUrlCandidates(item).firstOrNull()
            ?: directUrlCandidates(item).firstOrNull().orEmpty()
    }

    private fun noWatermarkThumbnailCandidate(candidates: List<String>): String? {
        fun isPublicOriginal(rawUrl: String, preferredHostOnly: Boolean): Boolean = runCatching {
            val uri = URI(rawUrl)
            val host = uri.host.orEmpty().lowercase()
            uri.rawQuery.isNullOrBlank() && '!' !in rawUrl && isDirectOriginalImageUrl(rawUrl) &&
                (!preferredHostOnly || host == "sns-img-bd.xhscdn.com")
        }.getOrDefault(false)

        val original = candidates.firstOrNull { isPublicOriginal(it, preferredHostOnly = true) }
            ?: candidates.firstOrNull { isPublicOriginal(it, preferredHostOnly = false) }
            ?: return null
        return "$original?imageView2/2/w/720/format/jpg"
    }

    private fun thumbnailUrlCandidates(value: JSONObject): List<String> = buildList {
        listOf(
            "urlDefault", "url_default", "urlPre", "url_pre", "url", "src", "urlList", "url_list",
        ).forEach { key -> addAll(urlCandidates(value.opt(key))) }
    }.distinct()

    /** 去掉 sns-webpic 的 !nd_* 水印/缩放模板，同时保留签名目录和资源命名空间。 */
    private fun unwatermarkedSourceUrl(rawUrl: String): String? {
        val marker = rawUrl.indexOf('!')
        if (marker <= 0) return null
        val candidate = rawUrl.substring(0, marker)
        return candidate.takeIf(::isHttpUrl)
    }

    private fun diagnosticUrl(rawUrl: String): String = runCatching {
        val uri = URI(rawUrl)
        uri.host.orEmpty() + uri.path.orEmpty().substringBefore('!')
    }.getOrDefault(rawUrl.substringBefore('?').substringBefore('!'))

    private fun originalImageCandidates(traceId: String): List<String> {
        return listOf(
            "https://sns-img-bd.xhscdn.com/$traceId",
            "https://sns-img-hw.xhscdn.com/$traceId",
            "https://sns-img-qc.xhscdn.com/$traceId",
            "https://sns-img-qn.xhscdn.com/$traceId",
            "https://sns-img-al.xhscdn.com/$traceId",
            "https://ci.xiaohongshu.com/$traceId",
        )
    }

    private fun traceIdFromImageUrl(rawUrl: String): String? = runCatching {
        val segments = URI(rawUrl).path.orEmpty()
            .split('/')
            .filter(String::isNotBlank)
        val last = segments.lastOrNull()?.substringBefore('!') ?: return@runCatching null
        val namespace = segments.dropLast(1).lastOrNull()?.lowercase()
        val traceId = if (namespace in imageTraceNamespaces) "$namespace/$last" else last
        sanitizeImageTraceId(traceId)
    }.getOrNull()

    private fun sanitizeImageTraceId(value: String): String? {
        val traceId = value.trim().trim('/').substringBefore('?').substringBefore('#')
        if (traceId.isBlank() || traceId.contains("..") || traceId.any { it.isWhitespace() || it == '\\' }) {
            return null
        }
        if ('/' in traceId && imageTraceNamespaces.none { traceId.startsWith("$it/") }) return null
        return traceId.takeIf { candidate ->
            candidate.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '/' || it == '.' }
        }
    }

    private fun isDirectOriginalImageUrl(rawUrl: String): Boolean {
        if (isWatermarkedImageUrl(rawUrl)) return false
        val host = runCatching { URI(rawUrl).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.contains("webpic")) return false
        return host == "ci.xiaohongshu.com" ||
            host.endsWith(".xhscdn.com") || host.endsWith(".xhscdn.net")
    }

    private fun isWatermarkedImageUrl(rawUrl: String): Boolean {
        val normalized = rawUrl.lowercase()
        return normalized.contains("wlteh") || normalized.contains("watermark") ||
            normalized.contains("_wm") || normalized.contains("/wm/")
    }

    private fun motionCandidates(item: JSONObject): List<String> = buildList {
        listOf("livePhoto", "live_photo").forEach { key ->
            val live = item.optJSONObject(key) ?: return@forEach
            addAll(streamCandidates(live.optJSONObject("media")?.opt("stream")))
            addAll(streamCandidates(live.optJSONObject("video")?.optJSONObject("media")?.opt("stream")))
            addAll(streamCandidates(live.opt("stream")))
            listOf("masterUrl", "master_url", "liveUrl", "live_url", "url").forEach { directKey ->
                addAll(urlCandidates(live.opt(directKey)))
            }
        }
        addAll(streamCandidates(item.opt("stream")))
        addAll(streamCandidates(item.optJSONObject("video")?.optJSONObject("media")?.opt("stream")))
        listOf("livePhotoVideo", "live_photo_video", "liveUrl", "live_url").forEach { key ->
            addAll(streamCandidates(item.opt(key)))
        }
    }.filter(::isHttpUrl).distinct()

    private fun streamCandidates(value: Any?): List<String> = when (value) {
        is String -> listOf(value).filter(::isHttpUrl)
        is JSONArray -> buildList {
            for (index in 0 until value.length()) addAll(streamCandidates(value.opt(index)))
        }
        is JSONObject -> buildList {
            val priority = listOf(
                "h264", "avc", "h265", "hevc", "av1",
                "masterUrl", "master_url", "backupUrls", "backup_urls",
                "playUrl", "play_url", "downloadUrl", "download_url", "url", "urlList", "url_list",
            )
            priority.forEach { key -> addAll(streamCandidates(value.opt(key))) }
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key !in priority &&
                    (key.contains("stream", true) || key.contains("video", true) || key.contains("media", true))
                ) {
                    addAll(streamCandidates(value.opt(key)))
                }
            }
        }
        else -> emptyList()
    }.distinct()

    private fun directUrlCandidates(value: JSONObject): List<String> = buildList {
        imageUrlKeys.forEach { key ->
            addAll(urlCandidates(value.opt(key)))
        }
    }.distinct()

    private fun urlCandidates(value: Any?): List<String> = when (value) {
        is String -> listOf(value).filter(::isHttpUrl)
        is JSONArray -> buildList {
            for (index in 0 until value.length()) addAll(urlCandidates(value.opt(index)))
        }
        is JSONObject -> buildList {
            (imageUrlKeys + listOf(
                "masterUrl", "master_url", "backupUrls", "backup_urls", "playUrl", "play_url",
            )).distinct().forEach { key -> addAll(urlCandidates(value.opt(key))) }
        }
        else -> emptyList()
    }.distinct()

    private fun isVideoNote(note: JSONObject): Boolean {
        if (note.optString("type").equals("video", true)) return true
        val video = note.optJSONObject("video") ?: return false
        if (video.has("media") || video.has("consumer")) return true
        val stream = video.optJSONObject("media")?.opt("stream")
        return streamCandidates(stream).isNotEmpty()
    }

    private fun isXiaohongshuUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl).host.orEmpty().lowercase() }.getOrDefault("")
        return host in pageHosts || host in shortHosts ||
            pageHosts.any { host.endsWith(".$it") } || shortHosts.any { host.endsWith(".$it") }
    }

    private fun isShortUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl).host.orEmpty().lowercase() }.getOrDefault("")
        return host in shortHosts || shortHosts.any { host.endsWith(".$it") }
    }

    private fun noteIdFromUrl(rawUrl: String): String? = runCatching {
        notePath.find(URI(rawUrl).path.orEmpty())?.groupValues?.get(1)
    }.getOrNull()

    private fun noteIdOf(note: JSONObject): String =
        listOf("noteId", "note_id", "id")
            .firstNotNullOfOrNull { key -> note.optString(key).takeIf(String::isNotBlank) }
            .orEmpty()

    private fun unwrapNote(value: JSONObject?): JSONObject? {
        if (value == null) return null
        val nested = value.optJSONObject("note")
        return when {
            nested != null && looksLikeNote(nested) -> nested
            looksLikeNote(value) -> value
            else -> null
        }
    }

    private fun looksLikeNote(value: JSONObject): Boolean =
        value.optJSONArray("imageList") != null || value.optJSONArray("images") != null ||
            value.optJSONObject("video") != null

    private fun findNoteRecursively(value: Any?, preferredId: String, depth: Int): JSONObject? {
        if (depth > 8) return null
        when (value) {
            is JSONObject -> {
                if (looksLikeNote(value) &&
                    (preferredId.isBlank() || noteIdOf(value).isBlank() || noteIdOf(value) == preferredId)
                ) return value
                val keys = value.keys()
                while (keys.hasNext()) {
                    findNoteRecursively(value.opt(keys.next()), preferredId, depth + 1)?.let { return it }
                }
            }
            is JSONArray -> for (index in 0 until value.length()) {
                findNoteRecursively(value.opt(index), preferredId, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun balancedObject(source: String, start: Int): String? {
        var depth = 0
        var quote = '\u0000'
        var escaped = false
        for (index in start until source.length) {
            val ch = source[index]
            if (quote != '\u0000') {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == quote) quote = '\u0000'
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                continue
            }
            if (ch == '{') depth++
            if (ch == '}' && --depth == 0) return source.substring(start, index + 1)
        }
        return null
    }

    private fun sanitizeJsLiterals(source: String): String {
        val output = StringBuilder(source.length)
        var index = 0
        var quote = '\u0000'
        var escaped = false
        while (index < source.length) {
            val ch = source[index]
            if (quote != '\u0000') {
                output.append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == quote) quote = '\u0000'
                index++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                output.append(ch)
                index++
                continue
            }
            val literal = listOf("undefined", "NaN", "Infinity").firstOrNull { candidate ->
                source.regionMatches(index, candidate, 0, candidate.length) &&
                    (index == 0 || !source[index - 1].isLetterOrDigit()) &&
                    (index + candidate.length >= source.length || !source[index + candidate.length].isLetterOrDigit())
            }
            if (literal != null) {
                output.append("null")
                index += literal.length
            } else {
                output.append(ch)
                index++
            }
        }
        return output.toString()
    }

    private fun imageSuffix(rawUrl: String, contentType: String?): String {
        val type = contentType.orEmpty().substringBefore(';').lowercase()
        val byType = mapOf(
            "image/jpeg" to ".jpg", "image/jpg" to ".jpg", "image/png" to ".png",
            "image/webp" to ".webp", "image/heic" to ".heic", "image/heif" to ".heif",
            "image/avif" to ".avif", "image/gif" to ".gif", "image/bmp" to ".bmp",
        )[type]
        if (byType != null) return byType
        val path = runCatching { URI(rawUrl).path.orEmpty().lowercase() }.getOrDefault("")
        val ext = listOf(".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif", ".avif", ".gif", ".bmp")
            .firstOrNull(path::endsWith)
        return if (ext == ".jpeg") ".jpg" else ext ?: ".jpg"
    }

    private fun motionSuffix(rawUrl: String, contentType: String?): String {
        val type = contentType.orEmpty().substringBefore(';').lowercase()
        mapOf("video/mp4" to ".mp4", "video/quicktime" to ".mov", "video/webm" to ".webm")[type]
            ?.let { return it }
        val path = runCatching { URI(rawUrl).path.orEmpty().lowercase() }.getOrDefault("")
        return listOf(".mp4", ".mov", ".webm").firstOrNull(path::endsWith) ?: ".mp4"
    }

    private fun openConnection(rawUrl: String, config: AppConfig): HttpURLConnection =
        URL(rawUrl).openConnection(ProxyPolicy.javaProxy(config, rawUrl, site = "Xiaohongshu")) as HttpURLConnection

    private fun cookieHeader(cookieFile: File?, rawUrl: String): String? {
        if (cookieFile?.isFile != true) return null
        val host = runCatching { URI(rawUrl).host.orEmpty().lowercase() }.getOrDefault("")
        if (host.isBlank()) return null
        val now = System.currentTimeMillis() / 1000L
        val values = cookieFile.useLines { lines ->
            lines.mapNotNull { raw ->
                val line = raw.trim()
                if (line.isBlank() || (line.startsWith('#') && !line.startsWith("#HttpOnly_"))) {
                    return@mapNotNull null
                }
                val fields = line.split('\t')
                if (fields.size < 7) return@mapNotNull null
                val domain = fields[0].removePrefix("#HttpOnly_").removePrefix(".").lowercase()
                if (host != domain && !host.endsWith(".$domain")) return@mapNotNull null
                val expires = fields[4].toLongOrNull() ?: 0L
                if (expires in 1 until now) return@mapNotNull null
                "${fields[5]}=${fields[6]}"
            }.toList()
        }
        return values.distinct().takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun isHttpUrl(value: String): Boolean =
        value.startsWith("https://", true) || value.startsWith("http://", true)
}
