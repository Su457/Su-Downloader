package com.su.downloader.engine

import android.content.Context
import android.media.MediaScannerConnection
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedVideo
import com.su.downloader.data.model.DownloadBackend
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext
import kotlin.math.max

/** X 单图、多图、多视频和图文混合解析/下载。 */
object TwitterMedia {
    private const val API = "https://cdn.syndication.twimg.com/tweet-result"
    private const val USER_AGENT = "Googlebot"
    private val hosts = setOf("x.com", "www.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com")
    private val statusPath = Regex("/(?:i/web/)?status/(\\d+)")
    private val playlistLine = Regex("Downloading item (\\d+) of (\\d+)", RegexOption.IGNORE_CASE)

    class TwitterMediaException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private data class Asset(
        val type: String,
        val url: String,
        val width: Int,
        val height: Int,
        val durationMillis: Long,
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

    /** 与 X syndication 前端的 JS token 算法保持一致。 */
    internal fun syndicationToken(postId: String): String {
        val value = (postId.toLong().toDouble() / 1e15) * Math.PI
        return jsNumberToString(value, 36).replace("0", "").replace(".", "")
    }

    private fun jsNumberToString(rawValue: Double, radix: Int): String {
        if (rawValue == 0.0) return "0"
        var value = kotlin.math.abs(rawValue)
        var integer = value.toLong()
        var fraction = value - integer
        var delta = max(Double.MIN_VALUE, Math.ulp(value) / 2.0)
        val digits = mutableListOf<Int>()
        if (fraction >= delta) digits += -2 // 小数点
        while (fraction >= delta) {
            delta *= radix
            val scaled = fraction * radix
            val digit = scaled.toInt()
            fraction = scaled - digit
            digits += digit
            val needsRounding = fraction > 0.5 || (fraction == 0.5 && digit and 1 == 1)
            if (needsRounding && fraction + delta > 1.0) {
                var carried = false
                for (index in digits.lastIndex downTo 1) {
                    if (digits[index] + 1 < radix) {
                        digits[index] += 1
                        carried = true
                        break
                    }
                    digits.removeAt(index)
                }
                if (!carried) integer += 1
                break
            }
        }
        do {
            digits.add(0, (integer % radix).toInt())
            integer /= radix
        } while (integer > 0)
        if (rawValue < 0) digits.add(0, -1)
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz.-"
        return buildString { digits.forEach { append(alphabet[it.coerceIn(-2, 35) + if (it < 0) 38 else 0]) } }
    }

    suspend fun tryParse(rawUrl: String, config: AppConfig): ParsedVideo? = withContext(Dispatchers.IO) {
        val id = statusIdFromUrl(rawUrl) ?: return@withContext null
        val root = runCatching { fetchStatus(id, config) }.getOrNull() ?: return@withContext null
        parsedVideo(root, rawUrl)
    }

    internal fun parsedVideo(root: JSONObject, originalUrl: String): ParsedVideo? {
        val assets = assetsFrom(root)
        val imageCount = assets.count { it.type == "photo" }
        val videoCount = assets.count { it.type == "video" }
        val kind = mediaKindForCounts(imageCount, videoCount) ?: return null
        val user = root.optJSONObject("user")
        val uploader = user?.optString("name").orEmpty().ifBlank {
            user?.optString("screen_name").orEmpty()
        }.ifBlank { "未知作者" }
        val text = root.optString("text")
            .replace(Regex("\\s*https?://t\\.co/\\S+\\s*$"), "")
            .trim()
        val id = root.optString("id_str").ifBlank { statusIdFromUrl(originalUrl).orEmpty() }
        val title = buildString {
            if (uploader.isNotBlank()) append(uploader).append(" - ")
            append(text.ifBlank { "X 媒体-$id" })
        }
        val duration = assets.maxOfOrNull { it.durationMillis }?.div(1000L) ?: 0L
        val bestEdge = assets.filter { it.type == "video" }
            .maxOfOrNull { minOf(it.width, it.height) } ?: 0
        return ParsedVideo(
            id = id,
            title = title,
            uploader = uploader,
            duration = duration,
            thumbnail = assets.firstOrNull()?.url.orEmpty(),
            webpageUrl = originalUrl,
            site = "Twitter",
            formats = emptyList(),
            estimatedSize = 0,
            bestVideoEdge = bestEdge,
            mediaKind = kind,
            downloadBackend = DownloadBackend.TWITTER_MEDIA,
            imageCount = imageCount,
            videoCount = videoCount,
        )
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
        val root = runCatching { fetchStatus(id, config) }.getOrElse { error ->
            if (task.imageCount > 0) {
                throw TwitterMediaException("X 图片信息获取失败：${error.message.orEmpty()}", error)
            }
            JSONObject()
        }
        val assets = assetsFrom(root)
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

    private fun fetchStatus(postId: String, config: AppConfig): JSONObject {
        val query = "id=${URLEncoder.encode(postId, "UTF-8")}" +
            "&token=${URLEncoder.encode(syndicationToken(postId), "UTF-8")}" +
            "&lang=zh-cn"
        val connection = openConnection("$API?$query", config)
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) throw TwitterMediaException("X 请求失败（HTTP $code）")
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val root = runCatching { JSONObject(payload) }.getOrElse {
                throw TwitterMediaException("X 返回了无效的媒体信息", it)
            }
            if (root.length() == 0) throw TwitterMediaException("X 没有返回该作品的媒体信息")
            return root
        } finally {
            connection.disconnect()
        }
    }

    private fun assetsFrom(root: JSONObject): List<Asset> {
        val details = root.optJSONArray("mediaDetails") ?: return emptyList()
        return buildList {
            for (index in 0 until details.length()) {
                val detail = details.optJSONObject(index) ?: continue
                val type = detail.optString("type").lowercase()
                if (type !in setOf("photo", "video")) continue
                val original = detail.optJSONObject("original_info")
                val url = detail.optString("media_url_https")
                if (url.isBlank()) continue
                add(
                    Asset(
                        type = type,
                        url = url,
                        width = original?.optInt("width") ?: 0,
                        height = original?.optInt("height") ?: 0,
                        durationMillis = detail.optJSONObject("video_info")
                            ?.optLong("duration_millis") ?: 0L,
                    ),
                )
            }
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
        val originalUrl = rawUrl + if ('?' in rawUrl) "&name=orig" else "?name=orig"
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
        mapOf(
            "image/jpeg" to ".jpg", "image/jpg" to ".jpg", "image/png" to ".png",
            "image/webp" to ".webp", "image/gif" to ".gif", "image/avif" to ".avif",
        )[type]?.let { return it }
        val path = runCatching { URI(rawUrl).path.orEmpty().lowercase() }.getOrDefault("")
        return listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif")
            .firstOrNull(path::endsWith)?.let { if (it == ".jpeg") ".jpg" else it } ?: ".jpg"
    }

    private fun openConnection(rawUrl: String, config: AppConfig): HttpURLConnection {
        val url = URL(rawUrl)
        val proxy = proxyOf(config)
        return (if (proxy == null) url.openConnection() else url.openConnection(proxy)) as HttpURLConnection
    }

    private fun proxyOf(config: AppConfig): Proxy? {
        if (!config.proxyEnabled || config.proxyUrl.isBlank()) return null
        val raw = config.proxyUrl.trim().let {
            if (it.contains("://")) it else "${config.proxyType.lowercase()}://$it"
        }
        return runCatching {
            val uri = URI(raw)
            val type = if (config.proxyType.startsWith("socks", true)) Proxy.Type.SOCKS else Proxy.Type.HTTP
            val port = if (uri.port > 0) uri.port else if (uri.scheme == "https") 443 else 80
            Proxy(type, InetSocketAddress(uri.host, port))
        }.getOrNull()
    }
}
