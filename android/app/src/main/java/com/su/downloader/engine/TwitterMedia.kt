package com.su.downloader.engine

import android.content.Context
import android.media.MediaScannerConnection
import android.util.Log
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedVideo
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext

/** X 单图、多图、多视频和图文混合解析/下载。 */
object TwitterMedia {
    private const val TAG = "TwitterMedia"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val BEARER_TOKEN =
        "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
    private const val GUEST_ACTIVATE_API = "https://api.x.com/1.1/guest/activate.json"
    private const val GRAPHQL_TWEET_API =
        "https://x.com/i/api/graphql/2ICDjqPd81tulZcYrtpTuQ/TweetResultByRestId"
    private const val FXTWITTER_API_BASE = "https://api.fxtwitter.com/i/status/"
    private const val GUEST_TOKEN_TTL_NANOS = 30L * 60L * 1_000_000_000L

    private val hosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")
    private val statusPath = Regex("/(?:i/web/)?status/(\\d+)")
    private val playlistLine = Regex("Downloading item (\\d+) of (\\d+)", RegexOption.IGNORE_CASE)
    private val trailingShortLink = Regex("\\s*https?://t\\.co/\\S+\\s*$")

    private val guestTokenLock = Any()
    private var cachedGuestToken: CachedGuestToken? = null

    private data class CachedGuestToken(
        val token: String,
        val expiresAtNanos: Long,
        val proxyKey: String,
    )

    class TwitterMediaException(
        message: String,
        cause: Throwable? = null,
        val httpCode: Int? = null,
        val isUnavailable: Boolean = false,
    ) : Exception(message, cause)

    internal data class Asset(
        val type: String,
        val url: String,
        val width: Int,
        val height: Int,
        val durationMillis: Long,
        val maxBitrate: Long = 0L,
        val hasPlayableUrl: Boolean = false,
    )

    internal data class StatusInfo(
        val id: String,
        val uploader: String,
        val text: String,
        val assets: List<Asset>,
    )

    internal data class XAuth(
        val cookieHeader: String,
        val ct0: String,
    )

    data class DownloadProgress(
        val percent: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speed: Long,
    )

    data class DownloadResult(
        val folder: File,
        val totalBytes: Long,
        val fileCount: Int,
        val imageCount: Int,
        val videoCount: Int,
    )

    internal fun statusIdFromUrl(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return null
        if (uri.host.orEmpty().lowercase() !in hosts) return null
        return statusPath.find(uri.path.orEmpty())?.groupValues?.get(1)
    }

    internal fun mediaKindForCounts(imageCount: Int, videoCount: Int): MediaKind? = when {
        imageCount > 0 && videoCount > 0 -> MediaKind.MIXED_MEDIA
        videoCount > 1 -> MediaKind.MULTI_VIDEO
        imageCount > 0 -> MediaKind.GALLERY
        else -> null // 单视频和单 GIF 继续走原有 yt-dlp 流程。
    }

    internal fun extractXAuth(
        cookieFile: File?,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
    ): XAuth? {
        if (cookieFile?.isFile != true) return null
        val preferredX = LinkedHashMap<String, String>()
        val fallbackTwitter = LinkedHashMap<String, String>()
        runCatching {
            cookieFile.useLines(Charsets.UTF_8) { lines ->
                lines.forEach { raw ->
                    val line = raw.trim()
                    if (line.isBlank() || (line.startsWith("#") && !line.startsWith("#HttpOnly_"))) {
                        return@forEach
                    }
                    val fields = line.split('\t')
                    if (fields.size < 7) return@forEach
                    val domain = fields[0].removePrefix("#HttpOnly_").removePrefix(".").lowercase()
                    val isXDomain = domain == "x.com" || domain == "api.x.com"
                    val isTwitterDomain = domain == "twitter.com" || domain == "api.twitter.com"
                    if (!isXDomain && !isTwitterDomain) return@forEach
                    val expires = fields[4].trim().toLongOrNull() ?: 0L
                    if (expires in 1 until nowSeconds) return@forEach
                    val name = fields[5].trim()
                    val value = fields[6].trim()
                    if (name.isBlank() || value.isBlank()) return@forEach
                    if (isXDomain) preferredX[name] = value else fallbackTwitter[name] = value
                }
            }
        }.onFailure {
            logWarn("failed reading X cookies: ${it.message}")
            return null
        }
        val merged = LinkedHashMap<String, String>(fallbackTwitter.size + preferredX.size).apply {
            putAll(fallbackTwitter)
            putAll(preferredX)
        }
        val authToken = merged["auth_token"]
        val ct0 = merged["ct0"]
        if (authToken.isNullOrBlank() || ct0.isNullOrBlank()) return null
        val cookieHeader = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        return XAuth(cookieHeader = cookieHeader, ct0 = ct0)
    }

    internal fun originalPhotoUrl(rawUrl: String): String {
        val hashIndex = rawUrl.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) rawUrl.substring(0, hashIndex) else rawUrl
        val fragment = if (hashIndex >= 0) rawUrl.substring(hashIndex) else ""
        val queryIndex = withoutFragment.indexOf('?')
        if (queryIndex < 0) return "$withoutFragment?name=orig$fragment"
        val base = withoutFragment.substring(0, queryIndex)
        val query = withoutFragment.substring(queryIndex + 1)
        val params = query.split('&')
            .filter { it.isNotEmpty() && it.substringBefore('=').lowercase() != "name" }
            .toMutableList()
        params += "name=orig"
        return "$base?${params.joinToString("&")}$fragment"
    }

    suspend fun tryParse(
        rawUrl: String,
        config: AppConfig,
        cookieFile: File? = null,
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        val id = statusIdFromUrl(rawUrl) ?: return@withContext null
        val status = try {
            fetchStatus(id, config, cookieFile)
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            logWarn("tryParse fallback to yt-dlp for $id: ${error.message}")
            return@withContext null
        }
        val parsed = parsedVideo(status, rawUrl)
        if (parsed == null) {
            logDebug("tryParse delegating non-direct/unplayable tweet $id to yt-dlp")
            return@withContext null
        }
        parsed
    }

    internal fun parsedVideo(status: StatusInfo, originalUrl: String): ParsedVideo? {
        val imageCount = status.assets.count { it.type == "photo" }
        val videoCount = status.assets.count { it.type == "video" }
        val gifCount = status.assets.count { it.type == "animated_gif" }
        val title = buildString {
            if (status.uploader.isNotBlank()) append(status.uploader).append(" - ")
            append(status.text.ifBlank { "X 媒体-${status.id}" })
        }
        val collectionKind = mediaKindForCounts(imageCount, videoCount)
        if (collectionKind != null) {
            val duration = status.assets.maxOfOrNull { it.durationMillis }?.div(1000L) ?: 0L
            val bestEdge = status.assets.filter { it.type == "video" }
                .maxOfOrNull { minOf(it.width, it.height) } ?: 0
            val thumbnail = status.assets.firstOrNull { it.type == "photo" }?.url
                ?: status.assets.firstOrNull()?.url.orEmpty()
            return ParsedVideo(
                id = status.id,
                title = title,
                uploader = status.uploader,
                duration = duration,
                thumbnail = thumbnail,
                webpageUrl = originalUrl,
                site = "Twitter",
                formats = emptyList(),
                estimatedSize = 0,
                bestVideoEdge = bestEdge,
                mediaKind = collectionKind,
                downloadBackend = DownloadBackend.TWITTER_MEDIA,
                imageCount = imageCount,
                videoCount = videoCount,
            )
        }
        val singleAsset = when {
            imageCount == 0 && videoCount == 1 && gifCount == 0 ->
                status.assets.single { it.type == "video" } to MediaKind.VIDEO
            imageCount == 0 && videoCount == 0 && gifCount == 1 ->
                status.assets.single { it.type == "animated_gif" } to MediaKind.ANIMATED_GIF
            else -> return null
        }
        val (asset, kind) = singleAsset
        if (!asset.hasPlayableUrl) return null
        val bestEdge = minOf(asset.width, asset.height).takeIf { it > 0 } ?: maxOf(asset.width, asset.height)
        val estimatedSize = if (asset.durationMillis > 0L && asset.maxBitrate > 0L) {
            (asset.durationMillis.toDouble() * asset.maxBitrate.toDouble() / 8000.0).toLong()
        } else 0L
        return ParsedVideo(
            id = status.id,
            title = title,
            uploader = status.uploader,
            duration = asset.durationMillis / 1000L,
            thumbnail = asset.url,
            webpageUrl = originalUrl,
            site = "Twitter",
            formats = emptyList(),
            estimatedSize = estimatedSize,
            bestVideoEdge = bestEdge,
            mediaKind = kind,
            downloadBackend = DownloadBackend.YTDLP,
            sourceExtension = "mp4",
            imageCount = 0,
            videoCount = if (kind == MediaKind.VIDEO) 1 else 0,
        )
    }

    internal fun parseGraphQlStatus(root: JSONObject, fallbackId: String): StatusInfo {
        val rawResult = root.optJSONObject("data")
            ?.optJSONObject("tweetResult")
            ?.optJSONObject("result")
        if (rawResult == null) {
            val apiError = extractGraphQlError(root)
            throw TwitterMediaException(apiError ?: "X GraphQL 未返回推文数据")
        }
        val result = unwrapTweet(rawResult)
        if (result == null) {
            throw TwitterMediaException("X 推文不可用", isUnavailable = true)
        }
        val typename = result.optString("__typename")
        if (result.has("tombstone") || typename == "TweetTombstone") {
            val cause = result.optJSONObject("tombstone")
                ?.optJSONObject("text")
                ?.optString("text")
                ?.removeSuffix(". Learn more")
                ?.trim()
                .orEmpty()
            throw TwitterMediaException(
                "X 推文不可访问：${cause.ifBlank { "TweetTombstone" }}",
                isUnavailable = true,
            )
        }
        if (typename == "TweetUnavailable") {
            val reason = result.optString("reason").ifBlank { "TweetUnavailable" }
            throw TwitterMediaException("X 推文不可用：$reason", isUnavailable = true)
        }

        val retweet = unwrapTweet(
            result.optJSONObject("legacy")
                ?.optJSONObject("retweeted_status_result")
                ?.optJSONObject("result"),
        )
        val target = if (retweet != null && retweet.optJSONObject("legacy") != null) retweet else result
        val legacy = target.optJSONObject("legacy")
            ?: throw TwitterMediaException("X GraphQL 响应缺少 legacy 字段")

        val userObj = target.optJSONObject("core")
            ?.optJSONObject("user_results")
            ?.optJSONObject("result")
        val userLegacy = userObj?.optJSONObject("legacy")
        val userCore = userObj?.optJSONObject("core")
        val uploader = userLegacy?.optString("name").orEmpty()
            .ifBlank { userCore?.optString("name").orEmpty() }
            .ifBlank { userLegacy?.optString("screen_name").orEmpty() }
            .ifBlank { userCore?.optString("screen_name").orEmpty() }
            .ifBlank { "未知作者" }

        val rawText = target.optJSONObject("note_tweet")
            ?.optJSONObject("note_tweet_results")
            ?.optJSONObject("result")
            ?.optString("text")
            .orEmpty()
            .ifBlank { legacy.optString("full_text") }
        val text = rawText.replace(trailingShortLink, "").trim()
        val id = legacy.optString("id_str")
            .ifBlank { target.optString("rest_id") }
            .ifBlank { fallbackId }

        val mediaArray = legacy.optJSONObject("extended_entities")?.optJSONArray("media")
            ?: legacy.optJSONObject("entities")?.optJSONArray("media")
        val assets = buildList {
            if (mediaArray != null) {
                for (index in 0 until mediaArray.length()) {
                    val item = mediaArray.optJSONObject(index) ?: continue
                    val type = item.optString("type").lowercase()
                    if (type !in setOf("photo", "video", "animated_gif")) continue
                    val url = item.optString("media_url_https")
                    if (url.isBlank()) continue
                    val sizeObj = item.optJSONObject("original_info")
                        ?: item.optJSONObject("sizes")?.optJSONObject("large")
                    val width = sizeObj?.optInt("width", 0)?.takeIf { it > 0 }
                        ?: sizeObj?.optInt("w", 0) ?: 0
                    val height = sizeObj?.optInt("height", 0)?.takeIf { it > 0 }
                        ?: sizeObj?.optInt("h", 0) ?: 0
                    val videoInfo = item.optJSONObject("video_info")
                    val durationMillis = videoInfo?.optLong("duration_millis", 0L) ?: 0L
                    var hasPlayableUrl = false
                    var maxBitrate = 0L
                    if (type == "video" || type == "animated_gif") {
                        val variants = videoInfo?.optJSONArray("variants")
                        if (variants != null) {
                            for (variantIndex in 0 until variants.length()) {
                                val variant = variants.optJSONObject(variantIndex) ?: continue
                                if (variant.optString("url").isNotBlank()) hasPlayableUrl = true
                                val bitrate = variant.optLong("bitrate", 0L)
                                if (bitrate > maxBitrate) maxBitrate = bitrate
                            }
                        }
                    }
                    add(
                        Asset(
                            type = type,
                            url = url,
                            width = width,
                            height = height,
                            durationMillis = durationMillis,
                            maxBitrate = maxBitrate,
                            hasPlayableUrl = hasPlayableUrl,
                        ),
                    )
                }
            }
        }
        return StatusInfo(id = id, uploader = uploader, text = text, assets = assets)
    }

    internal fun parseFxTwitterStatus(root: JSONObject, fallbackId: String): StatusInfo {
        val tweet = root.optJSONObject("tweet")
            ?: throw TwitterMediaException("FxTwitter 未返回推文数据")
        val author = tweet.optJSONObject("author")
        val uploader = author?.optString("name").orEmpty()
            .ifBlank { author?.optString("screen_name").orEmpty() }
            .ifBlank { "未知作者" }
        val text = tweet.optString("text").replace(trailingShortLink, "").trim()
        val id = tweet.optString("id").ifBlank { fallbackId }

        val media = tweet.optJSONObject("media")
        val items = mutableListOf<JSONObject>()
        val allArray = media?.optJSONArray("all")
        if (allArray != null && allArray.length() > 0) {
            appendObjects(allArray, items)
        } else {
            appendObjects(media?.optJSONArray("photos"), items)
            appendObjects(media?.optJSONArray("videos"), items)
        }

        val assets = buildList {
            for (item in items) {
                val rawType = item.optString("type").lowercase()
                val type = if (rawType == "gif") "animated_gif" else rawType
                if (type !in setOf("photo", "video", "animated_gif")) continue
                val isMotion = type == "video" || type == "animated_gif"
                val mediaUrl = item.optString("url")
                var variantHasUrl = false
                var variantMaxBitrate = 0L
                if (isMotion) {
                    val variants = item.optJSONArray("variants")
                    if (variants != null) {
                        for (variantIndex in 0 until variants.length()) {
                            val variant = variants.optJSONObject(variantIndex) ?: continue
                            if (variant.optString("url").isNotBlank()) variantHasUrl = true
                            val bitrate = variant.optLong("bitrate", 0L)
                            if (bitrate > variantMaxBitrate) variantMaxBitrate = bitrate
                        }
                    }
                }
                val url = if (isMotion) {
                    item.optString("thumbnail_url").ifBlank { mediaUrl }
                } else {
                    mediaUrl
                }
                if (url.isBlank()) continue
                val width = item.optInt("width", 0)
                val height = item.optInt("height", 0)
                val durationSec = item.optDouble("duration", 0.0)
                val durationMillis = if (!durationSec.isNaN() && durationSec > 0.0) {
                    (durationSec * 1000.0).toLong()
                } else 0L
                val maxBitrate = if (isMotion) {
                    maxOf(item.optLong("bitrate", 0L), variantMaxBitrate)
                } else 0L
                val hasPlayableUrl = isMotion && (mediaUrl.isNotBlank() || variantHasUrl)
                add(
                    Asset(
                        type = type,
                        url = url,
                        width = width,
                        height = height,
                        durationMillis = durationMillis,
                        maxBitrate = maxBitrate,
                        hasPlayableUrl = hasPlayableUrl,
                    ),
                )
            }
        }
        return StatusInfo(id = id, uploader = uploader, text = text, assets = assets)
    }

    private fun unwrapTweet(obj: JSONObject?): JSONObject? =
        if (obj?.optString("__typename") == "TweetWithVisibilityResults") {
            obj.optJSONObject("tweet")
        } else obj

    private fun extractGraphQlError(root: JSONObject): String? {
        val errors = root.optJSONArray("errors") ?: return null
        val messages = buildList {
            for (index in 0 until errors.length()) {
                val msg = errors.optJSONObject(index)?.optString("message").orEmpty().trim()
                if (msg.isNotEmpty() && !msg.equals("Dependency: Unspecified", ignoreCase = true)) {
                    add(msg)
                }
            }
        }
        return messages.takeIf { it.isNotEmpty() }?.distinct()?.joinToString("; ")
    }

    private fun appendObjects(source: JSONArray?, target: MutableList<JSONObject>) {
        if (source == null) return
        for (index in 0 until source.length()) {
            source.optJSONObject(index)?.let(target::add)
        }
    }

    suspend fun download(
        context: Context,
        task: DownloadTask,
        config: AppConfig,
        cookieFile: File?,
        folder: File,
        tempDir: File,
        processId: String,
        onProgress: (DownloadProgress) -> Unit,
    ): DownloadResult = withContext(Dispatchers.IO) {
        val id = statusIdFromUrl(task.url) ?: throw TwitterMediaException("无法识别该 X 作品链接")
        val status = runCatching { fetchStatus(id, config, cookieFile) }.getOrElse { error ->
            if (error is CancellationException) throw error
            if (task.imageCount > 0) {
                throw TwitterMediaException("X 图片信息获取失败：${error.message.orEmpty()}", error)
            }
            null
        }
        val assets = status?.assets.orEmpty()
        val photos = if (task.gallerySelection == GallerySelection.MOTION_ONLY) {
            emptyList()
        } else assets.filter { it.type == "photo" }
        val availableVideoCount = assets.count { it.type == "video" }.takeIf { it > 0 } ?: task.videoCount
        val videoCount = if (task.gallerySelection == GallerySelection.STATIC_ONLY) 0 else availableVideoCount
        val totalItems = photos.size + videoCount
        if (totalItems <= 0) throw TwitterMediaException("当前下载内容选择没有可用资源")

        folder.mkdirs()
        var photoBytes = 0L
        photos.forEachIndexed { index, asset ->
            coroutineContext.ensureActive()
            val stem = "${(index + 1).toString().padStart(2, '0')}_image"
            val file = downloadPhoto(asset.url, folder, stem, config) { current, total, speed ->
                val fraction = if (total > 0L) current.toDouble() / total else 0.0
                onProgress(
                    DownloadProgress(
                        percent = (((index + fraction) / totalItems) * 100.0).toFloat().coerceAtMost(99.5f),
                        downloadedBytes = photoBytes + current,
                        totalBytes = photoBytes + total,
                        speed = speed,
                    ),
                )
            }
            photoBytes += file.length()
        }

        if (videoCount > 0) {
            val videoTask = task.copy(videoCount = videoCount)
            val request = YdlEngine.buildDownloadRequest(videoTask, config, cookieFile, tempDir)
            var currentVideo = 1
            YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                playlistLine.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                    currentVideo = it.coerceIn(1, videoCount)
                }
                val parsed = YdlEngine.parseProgressLine(line)
                val itemProgress = parsed?.percent ?: progress
                val completed = photos.size + currentVideo - 1 + itemProgress.coerceIn(0f, 100f) / 100f
                onProgress(
                    DownloadProgress(
                        percent = (completed * 100f / totalItems).coerceAtMost(99.5f),
                        downloadedBytes = photoBytes + (parsed?.downloadedBytes ?: 0L),
                        totalBytes = photoBytes + (parsed?.totalBytes ?: 0L),
                        speed = parsed?.speed ?: 0L,
                    ),
                )
            }
        }

        val files = folder.listFiles()?.filter { file ->
            file.isFile && !file.name.endsWith(".part") && !file.name.endsWith(".ytdl") &&
                (file.name.contains("_image.") || file.name.contains("_video."))
        }.orEmpty()
        if (files.isEmpty()) throw TwitterMediaException("X 作品没有生成可用文件")
        MediaScannerConnection.scanFile(
            context,
            files.map { it.absolutePath }.toTypedArray(),
            null,
            null,
        )
        DownloadResult(
            folder = folder,
            totalBytes = files.sumOf { it.length() },
            fileCount = files.size,
            imageCount = files.count { it.name.contains("_image.") },
            videoCount = files.count { it.name.contains("_video.") },
        )
    }

    private fun fetchStatus(postId: String, config: AppConfig, cookieFile: File?): StatusInfo {
        val graphqlError = try {
            val info = fetchGraphQlStatus(postId, config, cookieFile)
            logDebug(
                "fetched $postId via graphql (photos=${info.assets.count { it.type == "photo" }}, " +
                    "videos=${info.assets.count { it.type == "video" }})",
            )
            return info
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            logWarn("GraphQL fetch failed for $postId: ${error.message}")
            error
        }

        return try {
            val info = fetchFxTwitterStatus(postId, config)
            logDebug(
                "fetched $postId via fxtwitter (photos=${info.assets.count { it.type == "photo" }}, " +
                    "videos=${info.assets.count { it.type == "video" }})",
            )
            info
        } catch (e: CancellationException) {
            throw e
        } catch (fxError: Throwable) {
            throw TwitterMediaException(
                "GraphQL: ${graphqlError.message}; FxTwitter: ${fxError.message}",
                fxError,
            )
        }
    }

    private fun fetchGraphQlStatus(postId: String, config: AppConfig, cookieFile: File?): StatusInfo {
        val xAuth = extractXAuth(cookieFile)
        if (xAuth != null) {
            val authHeaders = mapOf(
                "Authorization" to "Bearer $BEARER_TOKEN",
                "Cookie" to xAuth.cookieHeader,
                "x-csrf-token" to xAuth.ct0,
                "x-twitter-auth-type" to "OAuth2Session",
                "x-twitter-client-language" to "en",
                "x-twitter-active-user" to "yes",
                "User-Agent" to USER_AGENT,
                "Referer" to "https://x.com/",
                "Accept" to "application/json",
            )
            try {
                return requestGraphQl(postId, config, authHeaders)
            } catch (e: CancellationException) {
                throw e
            } catch (error: TwitterMediaException) {
                if (error.isUnavailable) throw error
                logWarn("Authenticated X GraphQL failed for $postId (${error.message}); retrying as guest")
            }
        }

        val (firstToken, usedCache) = fetchGuestToken(config, forceRefresh = false)
        return try {
            requestGraphQl(postId, config, guestGraphQlHeaders(firstToken))
        } catch (error: TwitterMediaException) {
            if (usedCache && error.httpCode in setOf(401, 403, 429)) {
                invalidateGuestToken()
                val (freshToken, _) = fetchGuestToken(config, forceRefresh = true)
                requestGraphQl(postId, config, guestGraphQlHeaders(freshToken))
            } else {
                throw error
            }
        }
    }

    private fun guestGraphQlHeaders(guestToken: String): Map<String, String> = mapOf(
        "Authorization" to "Bearer $BEARER_TOKEN",
        "x-guest-token" to guestToken,
        "User-Agent" to USER_AGENT,
        "Referer" to "https://x.com/",
        "Accept" to "application/json",
    )

    private fun requestGraphQl(
        postId: String,
        config: AppConfig,
        headers: Map<String, String>,
    ): StatusInfo {
        val url = buildGraphQlUrl(postId)
        val root = getJson(url, config, headers, sourceName = "X GraphQL")
        return parseGraphQlStatus(root, postId)
    }

    private fun buildGraphQlUrl(postId: String): String {
        val variables = JSONObject()
            .put("tweetId", postId)
            .put("withCommunity", false)
            .put("includePromotedContent", false)
            .put("withVoice", false)
            .toString()
        val features = JSONObject()
            .put("creator_subscriptions_tweet_preview_api_enabled", true)
            .put("tweetypie_unmention_optimization_enabled", true)
            .put("responsive_web_edit_tweet_api_enabled", true)
            .put("graphql_is_translatable_rweb_tweet_is_translatable_enabled", true)
            .put("view_counts_everywhere_api_enabled", true)
            .put("longform_notetweets_consumption_enabled", true)
            .put("responsive_web_twitter_article_tweet_consumption_enabled", false)
            .put("tweet_awards_web_tipping_enabled", false)
            .put("freedom_of_speech_not_reach_fetch_enabled", true)
            .put("standardized_nudges_misinfo", true)
            .put("tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled", true)
            .put("longform_notetweets_rich_text_read_enabled", true)
            .put("longform_notetweets_inline_media_enabled", true)
            .put("responsive_web_graphql_exclude_directive_enabled", true)
            .put("verified_phone_label_enabled", false)
            .put("responsive_web_media_download_video_enabled", false)
            .put("responsive_web_graphql_skip_user_profile_image_extensions_enabled", false)
            .put("responsive_web_graphql_timeline_navigation_enabled", true)
            .put("responsive_web_enhance_cards_enabled", false)
            .toString()
        val fieldToggles = JSONObject()
            .put("withArticleRichContentState", false)
            .toString()
        return "$GRAPHQL_TWEET_API" +
            "?variables=${URLEncoder.encode(variables, "UTF-8")}" +
            "&features=${URLEncoder.encode(features, "UTF-8")}" +
            "&fieldToggles=${URLEncoder.encode(fieldToggles, "UTF-8")}"
    }

    private fun fetchGuestToken(config: AppConfig, forceRefresh: Boolean): Pair<String, Boolean> {
        val proxyKey = "${config.proxyEnabled}|${config.proxyType}|${config.proxyUrl.trim()}"
        if (!forceRefresh) {
            synchronized(guestTokenLock) {
                val cached = cachedGuestToken
                if (cached != null && cached.proxyKey == proxyKey && System.nanoTime() < cached.expiresAtNanos) {
                    return cached.token to true
                }
            }
        }
        val connection = openConnection(GUEST_ACTIVATE_API, config)
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(0)
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Authorization", "Bearer $BEARER_TOKEN")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) {
                throw TwitterMediaException("获取 X guest token 失败（HTTP $code）", httpCode = code)
            }
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val token = runCatching { JSONObject(payload).optString("guest_token") }.getOrDefault("")
            if (token.isBlank()) throw TwitterMediaException("X guest token 响应为空")
            synchronized(guestTokenLock) {
                cachedGuestToken = CachedGuestToken(
                    token = token,
                    expiresAtNanos = System.nanoTime() + GUEST_TOKEN_TTL_NANOS,
                    proxyKey = proxyKey,
                )
            }
            return token to false
        } finally {
            connection.disconnect()
        }
    }

    private fun invalidateGuestToken() {
        synchronized(guestTokenLock) {
            cachedGuestToken = null
        }
    }

    private fun fetchFxTwitterStatus(postId: String, config: AppConfig): StatusInfo {
        val url = "$FXTWITTER_API_BASE${URLEncoder.encode(postId, "UTF-8")}"
        val headers = mapOf(
            "User-Agent" to USER_AGENT,
            "Accept" to "application/json",
        )
        val root = getJson(url, config, headers, sourceName = "FxTwitter")
        return parseFxTwitterStatus(root, postId)
    }

    private fun getJson(
        url: String,
        config: AppConfig,
        headers: Map<String, String>,
        sourceName: String,
    ): JSONObject {
        val connection = openConnection(url, config)
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw TwitterMediaException("$sourceName 请求失败（HTTP $code）", httpCode = code)
            }
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val root = runCatching { JSONObject(payload) }.getOrElse {
                throw TwitterMediaException("$sourceName 返回了无效的 JSON", it)
            }
            if (root.length() == 0) throw TwitterMediaException("$sourceName 返回了空响应")
            return root
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadPhoto(
        rawUrl: String,
        folder: File,
        stem: String,
        config: AppConfig,
        onProgress: (downloaded: Long, total: Long, speed: Long) -> Unit,
    ): File {
        folder.listFiles()?.firstOrNull {
            it.isFile && it.nameWithoutExtension == stem && !it.name.endsWith(".part")
        }?.let { return it }
        val originalUrl = originalPhotoUrl(rawUrl)
        val connection = openConnection(originalUrl, config)
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 45_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", "https://x.com/")
            val code = connection.responseCode
            if (code !in 200..299) throw TwitterMediaException("X 图片下载失败（HTTP $code）")
            val suffix = imageSuffix(connection.contentType, rawUrl)
            val output = File(folder, "$stem$suffix")
            val partial = File(folder, ".$stem.part$suffix")
            partial.delete()
            val total = connection.contentLengthLong.coerceAtLeast(0L)
            val started = System.nanoTime()
            var downloaded = 0L
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { outputStream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        outputStream.write(buffer, 0, read)
                        downloaded += read
                        val seconds = ((System.nanoTime() - started) / 1_000_000_000.0).coerceAtLeast(0.001)
                        onProgress(downloaded, total, (downloaded / seconds).toLong())
                    }
                }
            }
            if (downloaded <= 0L) throw TwitterMediaException("X 图片内容为空")
            if (output.exists()) output.delete()
            if (!partial.renameTo(output)) {
                partial.copyTo(output, overwrite = true)
                partial.delete()
            }
            return output
        } finally {
            connection.disconnect()
        }
    }

    private fun imageSuffix(contentType: String?, rawUrl: String): String {
        val type = contentType.orEmpty().substringBefore(';').lowercase()
        val extByType = mapOf(
            "image/jpeg" to ".jpg", "image/jpg" to ".jpg", "image/png" to ".png",
            "image/webp" to ".webp", "image/gif" to ".gif", "image/avif" to ".avif",
        )
        extByType[type]?.let { return it }
        val uri = runCatching { URI(rawUrl) }.getOrNull()
        val path = uri?.path.orEmpty().lowercase()
        listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif")
            .firstOrNull(path::endsWith)
            ?.let { return if (it == ".jpeg") ".jpg" else it }
        val formatParam = uri?.query.orEmpty().split('&')
            .firstOrNull { it.substringBefore('=').lowercase() == "format" }
            ?.substringAfter('=', "")
            ?.lowercase()
        if (!formatParam.isNullOrBlank()) {
            val normalized = if (formatParam == "jpeg") "jpg" else formatParam
            if (normalized in setOf("jpg", "png", "webp", "gif", "avif")) return ".$normalized"
        }
        return ".jpg"
    }

    private fun openConnection(rawUrl: String, config: AppConfig): HttpURLConnection {
        val url = URL(rawUrl)
        return url.openConnection(ProxyPolicy.javaProxy(config, rawUrl, site = "Twitter")) as HttpURLConnection
    }

    private fun logDebug(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    private fun logWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }
}
