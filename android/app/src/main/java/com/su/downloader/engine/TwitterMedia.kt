package com.su.downloader.engine

import android.content.Context
import android.util.Log
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedMediaItem
import com.su.downloader.data.model.ParsedVideo
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/** X 图片、动图、视频及混合媒体解析/下载。 */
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
    private val dimensions = Regex("/(\\d+)x(\\d+)/")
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

    internal data class Variant(val url: String, val bitrate: Long, val edge: Int)

    internal data class Asset(
        val type: String,
        val url: String,
        val width: Int,
        val height: Int,
        val durationMillis: Long,
        val mediaId: String = "",
        val variants: List<Variant> = emptyList(),
    ) {
        val hasPlayableUrl get() = variants.isNotEmpty()
        val maxBitrate get() = variants.maxOfOrNull { it.bitrate } ?: 0L
        val key: String
            get() {
                val path = url.ifBlank { variants.firstOrNull()?.url.orEmpty() }
                    .substringBefore('?').substringBefore('#')
                val stem = path.substringAfterLast('/').substringBeforeLast('.')
                return "$type:$mediaId:$stem"
            }

        fun preferredVariant(quality: String): Variant? {
            val limit = if (type == "video") quality.toIntOrNull() else null
            val direct = variants.filterNot { isHlsUrl(it.url) }
            val options = direct.ifEmpty { variants }
            val ranked = compareBy<Variant> { it.bitrate }.thenBy { it.edge }
            if (limit != null) {
                options.filter { it.edge in 1..limit }.maxWithOrNull(ranked)?.let { return it }
                options.filter { it.edge > 0 }.minByOrNull { it.edge }?.let { return it }
            }
            return options.maxWithOrNull(ranked)
        }
    }

    private fun variants(array: JSONArray?, primary: JSONObject? = null): List<Variant> {
        val items = mutableListOf<JSONObject>()
        appendObjects(array, items)
        if (primary != null) items.add(primary)
        return items.mapNotNull { item ->
            val url = item.optString("url")
            val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
            if (uri.scheme != "https" || uri.host == null || item.optString("vcodec") == "none") {
                return@mapNotNull null
            }
            val path = uri.path.orEmpty()
            val mime = item.optString("content_type").substringBefore(';')
            if (!path.endsWith(".mp4", true) && !path.endsWith(".m3u8", true) &&
                mime != "video/mp4" && item.optString("ext") != "mp4"
            ) return@mapNotNull null
            val edge = dimensions.find(path)?.destructured?.let { (width, height) ->
                minOf(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
            } ?: minOf(item.optInt("width"), item.optInt("height"))
            val bitrate = item.optLong("bitrate", (item.optDouble("tbr", 0.0) * 1000).toLong())
            Variant(url, bitrate, edge)
        }.distinctBy { it.url }
    }

    internal data class StatusInfo(
        val id: String,
        val uploader: String,
        val text: String,
        val assets: List<Asset>,
        val extended: Boolean = true,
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
        val files: List<File>,
        val totalBytes: Long,
        val fileCount: Int,
        val imageCount: Int,
        val videoCount: Int,
        val gifCount: Int,
        val failedIndices: List<Int> = emptyList(),
    )

    internal fun isHlsUrl(rawUrl: String): Boolean {
        val path = runCatching { URI(rawUrl).path }.getOrNull()
            ?: rawUrl.substringBefore('?').substringBefore('#')
        return path.endsWith(".m3u8", ignoreCase = true)
    }

    private fun isTwitterGifUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase()
        return "/tweet_video/" in lower || "/tweet_video_thumb/" in lower
    }

    internal fun statusIdFromUrl(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return null
        if (uri.host.orEmpty().lowercase() !in hosts) return null
        return statusPath.find(uri.path.orEmpty())?.groupValues?.get(1)
    }

    internal fun mediaKindForCounts(imageCount: Int, videoCount: Int, gifCount: Int = 0): MediaKind? = when {
        imageCount > 0 && videoCount + gifCount > 0 -> MediaKind.MIXED_MEDIA
        videoCount > 0 && gifCount > 0 -> MediaKind.MIXED_MEDIA
        gifCount > 1 -> MediaKind.GIF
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
        val collectionKind = mediaKindForCounts(imageCount, videoCount, gifCount)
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
                gifCount = gifCount,
                twitterKeys = status.assets.map { it.key },
                items = status.assets.mapIndexed { index, asset ->
                    ParsedMediaItem(
                        index = index,
                        key = asset.key,
                        kind = when (asset.type) {
                            "photo" -> "image"
                            "animated_gif" -> "gif"
                            else -> "video"
                        },
                        thumbnail = asset.url,
                        duration = asset.durationMillis / 1000L,
                        width = asset.width,
                        height = asset.height,
                    )
                },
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

        val (ownAssets, ownExtended) = extractGraphQlMedia(legacy)
        val (assets, extended) = if (ownAssets.isNotEmpty()) {
            ownAssets to ownExtended
        } else {
            val quotedResult = unwrapTweet(
                (target.optJSONObject("quoted_status_result") ?: legacy.optJSONObject("quoted_status_result"))
                    ?.optJSONObject("result"),
            )
            val quotedLegacy = quotedResult
                ?.takeUnless {
                    it.has("tombstone") ||
                        it.optString("__typename") in setOf("TweetTombstone", "TweetUnavailable")
                }
                ?.optJSONObject("legacy")
            if (quotedLegacy != null) {
                extractGraphQlMedia(quotedLegacy)
            } else {
                ownAssets to ownExtended
            }
        }
        return StatusInfo(id = id, uploader = uploader, text = text, assets = assets, extended = extended)
    }

    private fun extractGraphQlMedia(legacy: JSONObject): Pair<List<Asset>, Boolean> {
        val extended = legacy.optJSONObject("extended_entities")?.optJSONArray("media")?.takeIf { it.length() > 0 }
        val mediaArray = extended ?: legacy.optJSONObject("entities")?.optJSONArray("media")
        val assets = buildList {
            if (mediaArray != null) {
                for (index in 0 until mediaArray.length()) {
                    val item = mediaArray.optJSONObject(index) ?: throw TwitterMediaException("X 媒体条目不完整")
                    val rawType = item.optString("type").lowercase()
                    if (rawType !in setOf("photo", "video", "animated_gif")) continue
                    val url = item.optString("media_url_https").takeUnless { it == "null" }.orEmpty()
                    if (rawType == "photo" && url.isBlank()) throw TwitterMediaException("X 图片缺少地址")
                    val sizeObj = item.optJSONObject("original_info")
                        ?: item.optJSONObject("sizes")?.optJSONObject("large")
                    val width = sizeObj?.optInt("width", 0)?.takeIf { it > 0 }
                        ?: sizeObj?.optInt("w", 0) ?: 0
                    val height = sizeObj?.optInt("height", 0)?.takeIf { it > 0 }
                        ?: sizeObj?.optInt("h", 0) ?: 0
                    val videoInfo = item.optJSONObject("video_info")
                    val durationMillis = videoInfo?.optLong("duration_millis", 0L) ?: 0L
                    val parsedVariants = variants(videoInfo?.optJSONArray("variants"))
                    val type = if (rawType == "video" &&
                        (isTwitterGifUrl(url) || parsedVariants.any { isTwitterGifUrl(it.url) })
                    ) {
                        "animated_gif"
                    } else {
                        rawType
                    }
                    add(
                        Asset(
                            type = type,
                            url = url,
                            width = width,
                            height = height,
                            durationMillis = durationMillis,
                            mediaId = item.optString("id_str").ifBlank { item.optString("media_key").substringAfter('_') },
                            variants = parsedVariants,
                        ),
                    )
                }
            }
        }
        return assets to (extended != null)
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

        val ownAssets = extractFxTwitterAssets(tweet.optJSONObject("media"))
        val assets = ownAssets.ifEmpty {
            extractFxTwitterAssets(tweet.optJSONObject("quote")?.optJSONObject("media"))
        }
        return StatusInfo(id = id, uploader = uploader, text = text, assets = assets)
    }

    private fun extractFxTwitterAssets(media: JSONObject?): List<Asset> {
        val items = mutableListOf<JSONObject>()
        val allArray = media?.optJSONArray("all")
        if (allArray != null && allArray.length() > 0) {
            appendObjects(allArray, items)
        } else {
            appendObjects(media?.optJSONArray("photos"), items)
            appendObjects(media?.optJSONArray("videos"), items)
        }

        return buildList {
            for (item in items) {
                val rawType = item.optString("type").lowercase()
                val initialType = if (rawType == "gif") "animated_gif" else rawType
                if (initialType !in setOf("photo", "video", "animated_gif")) continue
                val isMotion = initialType == "video" || initialType == "animated_gif"
                val mediaUrl = item.optString("url")
                val url = if (isMotion) {
                    item.optString("thumbnail_url")
                } else {
                    mediaUrl
                }
                if (!isMotion && url.isBlank()) throw TwitterMediaException("FxTwitter 图片缺少地址")
                val width = item.optInt("width", 0)
                val height = item.optInt("height", 0)
                val durationSec = item.optDouble("duration", 0.0)
                val durationMillis = if (!durationSec.isNaN() && durationSec > 0.0) {
                    (durationSec * 1000.0).toLong()
                } else 0L
                val parsedVariants = if (isMotion) variants(item.optJSONArray("variants"), item) else emptyList()
                val type = if (initialType == "video" &&
                    (isTwitterGifUrl(url) || isTwitterGifUrl(mediaUrl) || parsedVariants.any { isTwitterGifUrl(it.url) })
                ) {
                    "animated_gif"
                } else {
                    initialType
                }
                add(
                    Asset(
                        type = type,
                        url = url,
                        width = width,
                        height = height,
                        durationMillis = durationMillis,
                        mediaId = item.optString("id").ifBlank { item.optString("media_key").substringAfter('_') },
                        variants = parsedVariants,
                    ),
                )
            }
        }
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

    internal fun parsePlaylist(root: JSONObject, url: String): StatusInfo {
        val entries = root.optJSONArray("entries") ?: JSONArray().put(root)
        val assets = List(entries.length()) { index ->
            val item = entries.optJSONObject(index) ?: throw TwitterMediaException("X 播放列表缺少第 ${index + 1} 项")
            val formats = item.optJSONArray("formats")
            val thumbs = item.optJSONArray("thumbnails")
            val thumbnail = item.optString("thumbnail").ifBlank {
                thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
            }
            val sources = variants(formats, item)
            val kind = YdlEngine.mediaKindForYtdlp(
                "Twitter", url, item.optString("ext"), item.optString("url"), thumbnail, sources.map { it.url },
            )
            Asset(
                type = if (kind == MediaKind.ANIMATED_GIF) "animated_gif" else "video",
                url = thumbnail,
                width = item.optInt("width"),
                height = item.optInt("height"),
                durationMillis = (item.optDouble("duration", 0.0) * 1000).toLong(),
                mediaId = item.optString("id"),
                variants = sources,
            )
        }
        return StatusInfo(
            root.optString("id").ifBlank { statusIdFromUrl(url).orEmpty() },
            root.optString("uploader"), root.optString("title"), assets,
        )
    }

    internal data class Item(val position: Int, val asset: Asset) {
        val stem = position.toString().padStart(2, '0') + when (asset.type) {
            "photo" -> "_image"
            "animated_gif" -> "_gif"
            else -> "_video"
        }
    }

    internal fun matchingAsset(key: String, assets: List<Asset>): Asset? {
        val type = key.substringBefore(':')
        val id = key.substringAfter(':').substringBefore(':')
        val stem = key.substringAfterLast(':')
        val candidates = assets.filter { it.type == type }
        if (id.isNotEmpty()) candidates.singleOrNull { it.mediaId == id }?.let { return it }
        return candidates.singleOrNull {
            stem.isNotBlank() && it.key.substringAfterLast(':') == stem &&
                (id.isBlank() || it.mediaId.isBlank() || it.mediaId == id)
        }
    }

    internal fun plan(task: DownloadTask, assets: List<Asset>): List<Item> {
        val selectedSet = task.selectedIndices.toSet()
        fun selected(index: Int, type: String) = if (selectedSet.isEmpty()) {
            task.gallerySelection.includesTwitterType(type)
        } else index in selectedSet
        val ordered = if (task.twitterKeys.isNotEmpty()) {
            task.twitterKeys.mapIndexedNotNull { index, key ->
                if (!selected(index, key.substringBefore(':'))) return@mapIndexedNotNull null
                val asset = matchingAsset(key, assets) ?: throw TwitterMediaException("X 媒体清单已变化，请重新解析")
                Item(index + 1, asset)
            }
        } else {
            if (assets.count { it.type == "photo" } < task.imageCount ||
                assets.count { it.type != "photo" } < task.videoCount + task.gifCount
            ) throw TwitterMediaException("X 媒体清单不完整，请重新解析")
            assets.mapIndexed { index, asset -> Item(index + 1, asset) }
                .filter { selected(it.position - 1, it.asset.type) }
        }
        if (ordered.distinctBy { it.asset.key }.size != ordered.size) {
            throw TwitterMediaException("X 媒体标识重复，无法匹配资源")
        }
        return ordered.ifEmpty { throw TwitterMediaException("当前下载内容选择没有可用资源") }
    }

    internal suspend fun resolvePlan(
        task: DownloadTask,
        sources: List<suspend () -> List<Asset>>,
        missing: MutableSet<Int>? = null,
    ): List<Item> {
        val resolved = mutableMapOf<String, Asset>()
        var lastError: Exception? = null
        for (source in sources) {
            coroutineContext.ensureActive()
            try {
                val assets = source()
                coroutineContext.ensureActive()
                val candidates = if (task.twitterKeys.isEmpty()) {
                    assets
                } else {
                    for (key in task.twitterKeys) {
                        if (key in resolved) continue
                        val match = matchingAsset(key, assets) ?: continue
                        if (match.type == "photo" || match.hasPlayableUrl) resolved[key] = match
                    }
                    resolved.values.toList()
                }
                val items = plan(task, candidates)
                if (items.all { it.asset.type == "photo" || it.asset.hasPlayableUrl }) return items
            } catch (error: Exception) {
                if (error is CancellationException || error is YoutubeDL.CanceledException) throw error
                coroutineContext.ensureActive()
                lastError = error
            }
        }
        // Only a persisted key can identify a missing item without shifting later positions.
        if (missing != null && task.twitterKeys.isNotEmpty()) {
            val requested = task.selectedIndices.ifEmpty {
                task.twitterKeys.indices.filter { task.gallerySelection.includesTwitterType(task.twitterKeys[it].substringBefore(':')) }
            }
            val available = requested.filter { it in task.twitterKeys.indices && task.twitterKeys[it] in resolved }
            missing.addAll(requested - available.toSet())
            if (available.isNotEmpty()) return plan(task.copy(selectedIndices = available), resolved.values.toList())
            if (missing.isNotEmpty()) {
                throw CollectionDownloadException("X 媒体清单不完整或无法匹配，请重新解析", missing.sorted())
            }
        }
        throw TwitterMediaException("X 媒体清单不完整或无法匹配，请重新解析", lastError)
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
        val sources = listOf<suspend () -> List<Asset>>(
            { fetchGraphQlStatus(id, config, cookieFile).assets },
            { fetchFxTwitterStatus(id, config).assets },
            { YdlEngine.resolveTwitterAssets(task.url, config, cookieFile, processId) },
        )
        val failed = sortedSetOf<Int>()
        val items = resolvePlan(task, sources, failed)
        val files = mutableListOf<File>()
        var lastError = ""
        var completedBytes = 0L
        items.forEachIndexed { index, item ->
            coroutineContext.ensureActive()
            fun report(fraction: Float, bytes: Long, total: Long, speed: Long) {
                onProgress(
                    DownloadProgress(
                        ((index + fraction) * 100f / items.size).coerceAtMost(99.5f),
                        completedBytes + bytes, completedBytes + total, speed,
                    ),
                )
            }
            suspend fun transfer(asset: Asset): File {
                if (asset.type == "photo") {
                    return downloadPhoto(asset.url, folder, item.stem, config) { bytes, total, speed ->
                        report(if (total > 0) bytes.toFloat() / total else 0f, bytes, total, speed)
                    }
                }
                val gif = asset.type == "animated_gif"
                val output = File(folder, item.stem + if (gif) ".gif" else ".mp4")
                if (validMedia(output)) return output
                val source = asset.preferredVariant(task.quality) ?: throw TwitterMediaException("X 媒体缺少播放地址")
                val input = File(tempDir, "${item.stem}.mp4")
                if (!validMedia(input)) {
                    input.delete()
                    if (isHlsUrl(source.url)) {
                        val single = task.copy(
                            url = source.url, outputDir = tempDir.absolutePath, filename = item.stem,
                            conflictAction = "rename",
                        )
                        val request = YdlEngine.buildDownloadRequest(single, config, cookieFile, tempDir)
                        try {
                            YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                                val parsed = YdlEngine.parseProgressLine(line)
                                val fraction = (parsed?.percent ?: progress).coerceIn(0f, 100f) / 100f
                                report(
                                    fraction * if (gif) 0.8f else 0.99f,
                                    parsed?.downloadedBytes ?: 0L, parsed?.totalBytes ?: 0L, parsed?.speed ?: 0L,
                                )
                            }
                        } catch (error: Exception) {
                            if (error is CancellationException || error is YoutubeDL.CanceledException) throw error
                            coroutineContext.ensureActive()
                            throw java.io.IOException("X 第 ${item.position} 项下载失败，请重新解析或重试", error)
                        }
                        coroutineContext.ensureActive()
                        if (!validMedia(input)) throw TwitterMediaException("X 媒体文件无效")
                    } else {
                        downloadDirectMp4(source.url, input, config) { bytes, total, speed ->
                            val fraction = if (total > 0L) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
                            report(fraction * if (gif) 0.8f else 0.99f, bytes, total, speed)
                        }
                    }
                }
                if (gif) {
                    report(0.8f, input.length(), input.length(), 0)
                    GifConverter.convert(context, input, output, if (task.gifCompressionEnabled) task.gifTargetBytes else 0L)
                    if (validMedia(output)) input.delete()
                } else {
                    moveFile(input, output, "X 视频保存失败")
                }
                return output
            }

            suspend fun transferWithRefresh(): File = try {
                transfer(item.asset)
            } catch (error: Exception) {
                if (error is CancellationException || error is YoutubeDL.CanceledException) throw error
                coroutineContext.ensureActive()
                if (error !is java.io.IOException &&
                    (error !is TwitterMediaException || error.httpCode == null)
                ) throw error
                val refreshed = resolvePlan(task.copy(selectedIndices = listOf(item.position - 1)), sources)
                val match = matchingAsset(item.asset.key, refreshed.map { it.asset })
                    ?: throw TwitterMediaException("X 第 ${item.position} 项无法匹配")
                transfer(match)
            }
            try {
                val result = transferWithRefresh()
                coroutineContext.ensureActive()
                if (!validMedia(result)) throw TwitterMediaException("X 第 ${item.position} 项文件无效")
                files.add(result)
                completedBytes += result.length()
            } catch (error: Exception) {
                if (error is CancellationException || error is YoutubeDL.CanceledException) throw error
                coroutineContext.ensureActive()
                failed += item.position - 1
                lastError = error.message.orEmpty()
            }
            report(1f, 0, 0, 0)
        }
        if (files.isEmpty()) throw CollectionDownloadException("X 全部资源下载失败：$lastError", failed.toList())
        DownloadResult(
            folder = folder,
            files = files,
            totalBytes = files.sumOf { it.length() },
            fileCount = files.size,
            failedIndices = failed.toList(),
            imageCount = items.count { it.asset.type == "photo" },
            videoCount = items.count { it.asset.type == "video" },
            gifCount = items.count { it.asset.type == "animated_gif" },
        )
    }

    internal fun clearOutputs(folder: File, selectedIndices: List<Int> = emptyList()) {
        val owned = Regex("""\.?\d{2}_(?:image|video|gif)(?:\.\d+)?(?:\.part)?\.(?:jpg|jpeg|png|webp|avif|gif|mp4)(?:\.part|\.ytdl)?""")
        folder.listFiles()?.filter { it.isFile && owned.matches(it.name) }?.forEach {
            val index = it.name.removePrefix(".").substringBefore('_').toInt() - 1
            if (selectedIndices.isEmpty() || index in selectedIndices) it.delete()
        }
    }

    internal fun validMedia(file: File): Boolean {
        if (!file.isFile || file.length() <= 12L) return false
        val header = ByteArray(12)
        file.inputStream().use { if (it.read(header) != header.size) return false }
        val prefix = String(header, Charsets.ISO_8859_1)
        return when (file.extension.lowercase()) {
            "mp4" -> prefix.startsWith("ftyp", 4)
            "gif" -> prefix.startsWith("GIF89a") || prefix.startsWith("GIF87a")
            "jpg", "jpeg" -> prefix.startsWith("\u00ff\u00d8")
            "png" -> prefix.startsWith("\u0089PNG")
            "webp" -> prefix.startsWith("WEBP", 8)
            "avif" -> prefix.startsWith("ftyp", 4)
            else -> false
        }
    }

    private fun fetchStatus(postId: String, config: AppConfig, cookieFile: File?): StatusInfo {
        var partial: StatusInfo? = null
        val graphqlError = try {
            val info = fetchGraphQlStatus(postId, config, cookieFile)
            if (info.extended && info.assets.isNotEmpty() &&
                info.assets.all { it.type == "photo" || it.hasPlayableUrl }
            ) return info
            partial = info
            TwitterMediaException("X 媒体信息不完整")
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            logWarn("GraphQL fetch failed for $postId: ${error.message}")
            error
        }

        return try {
            val info = fetchFxTwitterStatus(postId, config)
            val primary = partial
            when {
                primary == null || primary.assets.isEmpty() -> info
                !primary.extended && info.assets.size > primary.assets.size -> info
                else -> primary.copy(assets = primary.assets.map { asset ->
                    if (asset.type == "photo" || asset.hasPlayableUrl) asset
                    else matchingAsset(asset.key, info.assets) ?: asset
                })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (fxError: Throwable) {
            partial?.let { return it }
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

    internal suspend fun downloadDirectMp4(
        rawUrl: String,
        target: File,
        config: AppConfig,
        onProgress: (downloaded: Long, total: Long, speed: Long) -> Unit,
    ): File {
        target.parentFile?.mkdirs()
        val ext = target.extension.ifBlank { "mp4" }
        val partial = File(target.parentFile, ".${target.nameWithoutExtension}.part.$ext")
        val connection = openConnection(rawUrl, config)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion {
            if (it is CancellationException) runCatching { connection.disconnect() }
        }
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 45_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", "https://x.com/")
            val code = connection.responseCode
            if (code !in 200..299) {
                throw TwitterMediaException("X 媒体下载失败（HTTP $code）", httpCode = code)
            }
            partial.delete()
            val total = connection.contentLengthLong.coerceAtLeast(0L)
            val started = System.nanoTime()
            var lastReport = started - 150_000_000L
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
                        val now = System.nanoTime()
                        if (now - lastReport >= 150_000_000L) {
                            lastReport = now
                            val seconds = ((now - started) / 1_000_000_000.0).coerceAtLeast(0.001)
                            onProgress(downloaded, total, (downloaded / seconds).toLong())
                        }
                    }
                }
            }
            if (total > 0 && downloaded != total) {
                throw java.io.IOException("X 媒体下载不完整（已下载 $downloaded / $total 字节）")
            }
            val finalSeconds = ((System.nanoTime() - started) / 1_000_000_000.0).coerceAtLeast(0.001)
            onProgress(downloaded, total, (downloaded / finalSeconds).toLong())
            if (!validMedia(partial)) {
                throw TwitterMediaException("X 媒体文件无效")
            }
            moveFile(partial, target, "X 媒体保存失败")
            return target
        } catch (error: Throwable) {
            partial.delete()
            coroutineContext.ensureActive()
            throw error
        } finally {
            cancelHandle?.dispose()
            connection.disconnect()
        }
    }

    internal suspend fun downloadPhoto(
        rawUrl: String,
        folder: File,
        stem: String,
        config: AppConfig,
        onProgress: (downloaded: Long, total: Long, speed: Long) -> Unit,
    ): File {
        folder.listFiles()?.firstOrNull {
            it.nameWithoutExtension == stem && validMedia(it)
        }?.let { return it }
        val originalUrl = originalPhotoUrl(rawUrl)
        val connection = openConnection(originalUrl, config)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion {
            if (it is CancellationException) runCatching { connection.disconnect() }
        }
        var partial: File? = null
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 45_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Referer", "https://x.com/")
            val code = connection.responseCode
            if (code !in 200..299) throw TwitterMediaException("X 图片下载失败（HTTP $code）", httpCode = code)
            val suffix = imageSuffix(connection.contentType, rawUrl)
            val output = File(folder, "$stem$suffix")
            val partialFile = File(folder, ".$stem.part$suffix")
            partial = partialFile
            partialFile.delete()
            val total = connection.contentLengthLong.coerceAtLeast(0L)
            val started = System.nanoTime()
            var downloaded = 0L
            connection.inputStream.use { input ->
                partialFile.outputStream().buffered().use { outputStream ->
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
            if ((total > 0 && downloaded != total) || !validMedia(partialFile)) {
                throw TwitterMediaException("X 图片内容无效或不完整")
            }
            moveFile(partialFile, output, "X 图片保存失败")
            return output
        } catch (error: Throwable) {
            partial?.delete()
            coroutineContext.ensureActive()
            throw error
        } finally {
            cancelHandle?.dispose()
            connection.disconnect()
        }
    }

    internal fun moveFile(source: File, target: File, failureMessage: String) {
        if (target.exists()) target.delete()
        if (source.renameTo(target)) return
        try {
            source.copyTo(target, overwrite = true)
            source.delete()
        } catch (error: Exception) {
            target.delete()
            throw TwitterMediaException(failureMessage, error)
        }
        if (!target.isFile) {
            throw TwitterMediaException(failureMessage)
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
