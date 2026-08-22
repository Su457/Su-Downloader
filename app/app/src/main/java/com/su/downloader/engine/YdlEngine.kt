package com.su.downloader.engine

import android.content.Context
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.FormatInfo
import com.su.downloader.data.model.ParsedVideo
import com.su.downloader.data.model.TaskStatus
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * yt-dlp 引擎封装:初始化、解析、下载请求构建(镜像桌面版 build_ydl_options)、
 * 进度行解析、yt-dlp 更新。
 */
object YdlEngine {

    private val ready = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** 等待引擎就绪;初始化失败会抛出异常,调用方按失败处理 */
    suspend fun awaitReady() = ready.await()

    private val AUDIO_CODEC_WHITELIST = setOf("mp3", "flac", "m4a", "opus", "wav")

    fun init(context: Context) {
        try {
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

    /** 返回新版本号;已最新或失败返回 null */
    suspend fun update(context: Context): String? = withContext(Dispatchers.IO) {
        runCatching {
            when (YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)) {
                YoutubeDL.UpdateStatus.DONE -> YoutubeDL.getInstance().versionName(context)
                else -> null
            }
        }.getOrNull()
    }

    private fun applySharedOptions(request: YoutubeDLRequest, config: AppConfig, cookieFile: File?) {
        if (config.proxyEnabled && config.proxyUrl.isNotBlank()) {
            var proxy = config.proxyUrl.trim()
            if (!proxy.contains("://")) proxy = "${config.proxyType}://$proxy"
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
    suspend fun parse(url: String, config: AppConfig, cookieFile: File?): ParsedVideo {
        awaitReady()
        return try {
            parseOnce(url, config, cookieFile)
        } catch (e: Exception) {
            if (cookieFile != null && looksLikeAuthError(e.message.orEmpty())) {
                parseOnce(url, config, null)
            } else throw e
        }
    }

    /** 解析进程的固定 PID,用于"停止解析" */
    const val PARSE_PID = "su-parse"

    /** 停止正在进行的解析(杀掉解析进程) */
    fun cancelParseProcess() {
        runCatching { YoutubeDL.getInstance().destroyProcessById(PARSE_PID) }
    }

    private fun looksLikeAuthError(message: String): Boolean {
        val m = message.lowercase()
        return listOf(
            "sign in", "login", "log in", "cookies", "private", "members-only",
            "member-only", "age", "403", "account", "need to be logged",
        ).any { m.contains(it) }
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

    private suspend fun parseOnce(url: String, config: AppConfig, cookieFile: File?): ParsedVideo =
        withContext(Dispatchers.IO) {
            awaitReady()
            val request = YoutubeDLRequest(url)
            request.addOption("--no-playlist")
            request.addOption("--dump-single-json")
            request.addOption("--simulate")
            request.addOption("--socket-timeout", 20)
            request.addOption("--no-warnings")
            request.addOption("--no-color")
            applySharedOptions(request, config, cookieFile)

            // 带进程号执行,支持"停止解析";输出即单条 JSON,用 org.json 直接解析
            val response = YoutubeDL.getInstance().execute(request, PARSE_PID, null)
            coroutineContext.ensureActive()
            val root = org.json.JSONObject(response.out.trim())

            val formatsArr = root.optJSONArray("formats")
            val formats = buildList {
                if (formatsArr != null) {
                    for (i in 0 until formatsArr.length()) {
                        val f = formatsArr.optJSONObject(i) ?: continue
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

            var thumbnail = root.optString("thumbnail")
            if (thumbnail.isBlank()) {
                val thumbs = root.optJSONArray("thumbnails")
                if (thumbs != null && thumbs.length() > 0) {
                    thumbnail = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                }
            }

            ParsedVideo(
                id = root.optString("id"),
                title = root.optString("title").ifBlank { "未命名视频" },
                uploader = root.optString("uploader")
                    .ifBlank { root.optString("channel") }.ifBlank { "未知作者" },
                duration = root.optLong("duration", 0),
                thumbnail = thumbnail,
                webpageUrl = root.optString("webpage_url").ifBlank { url },
                site = root.optString("extractor_key").ifBlank { "Other" },
                formats = formats,
                estimatedSize = formats.maxOfOrNull { it.filesize } ?: 0L,
                bestHeight = formats.maxOfOrNull { it.height } ?: 0,
            )
        }

    /** 与桌面版 QUALITY_FORMATS 一致的画质 → yt-dlp 格式串映射 */
    private fun qualityFormat(quality: String): String = when (quality) {
        "best", "" -> "bv*+ba/b"
        else -> "bestvideo[height<=$quality]+bestaudio/best[height<=$quality]"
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
    ): YoutubeDLRequest {
        val request = YoutubeDLRequest(task.url)

        val isAudio = task.downloadType == DownloadType.AUDIO ||
            task.downloadType == DownloadType.MP3 ||
            task.fileFormat in AUDIO_CODEC_WHITELIST

        if (isAudio) {
            request.addOption("-f", "ba/b")
            request.addOption("--extract-audio")
            request.addOption("--audio-format", task.fileFormat)
            request.addOption("--audio-quality", "0")
        } else {
            request.addOption("-f", qualityFormat(task.quality))
            request.addOption("--merge-output-format", task.fileFormat)
        }

        request.addOption("-o", File(task.outputDir, "${task.filename}.%(ext)s").absolutePath)
        request.addOption("--no-playlist")
        request.addOption("--continue")
        request.addOption("--socket-timeout", 20)
        request.addOption("--retries", config.retries)
        request.addOption("--paths", "temp:${tempDir.absolutePath}")

        // 字幕(与桌面版一致:下载 srt/best,可选嵌入)
        if (task.downloadType == DownloadType.VIDEO_SUBS || config.subtitleDownload) {
            request.addOption("--write-subs")
            request.addOption("--write-auto-subs")
            request.addOption("--sub-langs", task.subtitleLanguages.joinToString(","))
            request.addOption("--sub-format", "srt/best")
            if (config.subtitleEmbed) request.addOption("--embed-subs")
        }

        // 文件冲突策略(rename 已在入队前通过唯一文件名处理)
        when (task.conflictAction) {
            "overwrite" -> request.addOption("--force-overwrites")
            "skip" -> request.addOption("--no-overwrites")
        }

        // 限速
        val rate = config.rateLimit.trim()
        if (rate.isNotEmpty() && rate != "0") request.addOption("--limit-rate", rate)

        applySharedOptions(request, config, cookieFile)
        return request
    }

    private val sizeUnit = mapOf("KiB" to 1024.0, "MiB" to 1024.0 * 1024, "GiB" to 1024.0 * 1024 * 1024, "TiB" to 1024.0 * 1024 * 1024 * 1024)

    /** 已知站点(与桌面版 parser.py 偏好主机一致) */
    private val KNOWN_HOSTS = listOf(
        "youtube.com", "youtu.be", "bilibili.com", "b23.tv", "douyin.com",
        "tiktok.com", "twitter.com", "x.com", "instagram.com", "facebook.com",
        "vimeo.com", "reddit.com", "twitch.tv", "soundcloud.com",
    )

    private val trailingJunk = charArrayOf(')', ']', '}', '》', '】', '"', '\'', '.', ',', ';', '。', '，', '、', '!', '?', '！', '？', '…', ' ', '\t', '\n', ':', '*')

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
        var best = withScheme.firstOrNull { u -> KNOWN_HOSTS.any { u.contains(it, ignoreCase = true) } }
            ?: withScheme.firstOrNull()
        if (best == null) {
            val bare = Regex("""(?i)\b[\w-]+(?:\.[\w-]+)*\.(?:com|net|org|cn|tv|be|io|cc|me|ai)(?:/[^\s<>"'()]*)?""")
                .findAll(text).map { it.value }.toList()
            best = bare.firstOrNull { u -> KNOWN_HOSTS.any { u.contains(it, ignoreCase = true) } }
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

    data class ProgressLine(val downloadedBytes: Long, val totalBytes: Long, val speed: Long)

    /** 解析 yt-dlp 进度行:[download]  45.3% of  ~283.45MiB at  3.21MiB/s ETA 00:01:21 */
    fun parseProgressLine(line: String): ProgressLine? {
        val m = Regex(
            "\\[download\\]\\s+(\\d+(?:\\.\\d+)?)%\\s+of\\s+~?\\s*([\\d.]+)(KiB|MiB|GiB|TiB)(?:\\s+at\\s+~?\\s*([\\d.]+)(KiB|MiB|GiB|TiB)/s)?"
        ).find(line) ?: return null
        val total = (m.groupValues[2].toDouble() * (sizeUnit[m.groupValues[3]] ?: 1.0)).toLong()
        val speed = if (m.groupValues[4].isNotBlank()) {
            (m.groupValues[4].toDouble() * (sizeUnit[m.groupValues[5]] ?: 1.0)).toLong()
        } else 0L
        return ProgressLine(
            downloadedBytes = (m.groupValues[1].toDouble() / 100.0 * total).toLong(),
            totalBytes = total,
            speed = speed,
        )
    }

    /** 是否进入合并/转码/嵌入阶段 */
    fun isProcessingLine(line: String): Boolean =
        line.contains("[Merger]") || line.contains("[ExtractAudio]") ||
            line.contains("[EmbedSubtitle]") || line.contains("[Metadata]")

    /**
     * 下载结束后在输出目录里找最终文件。
     * 普通文件名按前缀精确匹配;命名模板(%(xxx)s)无法预知结果,用「下载前已存在文件差集」兜底。
     */
    fun findResultFile(task: DownloadTask, existingBefore: Set<String> = emptySet()): File? {
        val dir = File(task.outputDir)
        if (!dir.isDirectory) return null
        val exact = dir.listFiles()
            ?.filter { it.isFile && it.nameWithoutExtension == task.filename && !it.name.endsWith(".part") }
            ?.maxByOrNull { it.lastModified() }
        if (exact != null) return exact
        if (task.filename.contains("%(")) {
            return dir.listFiles()
                ?.filter { it.isFile && !existingBefore.contains(it.absolutePath) && !it.name.endsWith(".part") && !it.name.contains(".ytdl") }
                ?.maxByOrNull { it.lastModified() }
        }
        return null
    }

    /** 取消/暂停后清理临时产物(与桌面版 cleanup_task_artifacts 一致;暂停时保留 .part) */
    fun cleanupTaskArtifacts(task: DownloadTask, keepPartial: Boolean) {
        val tempDir = File(task.outputDir, ".su-downloader/${task.taskId}")
        tempDir.deleteRecursively()
        if (!keepPartial) {
            File(task.outputDir).listFiles()?.forEach { f ->
                val stem = f.name.substringBeforeLast('.')
                if ((stem == task.filename || stem.startsWith("${task.filename}.")) &&
                    (f.name.endsWith(".part") || f.name.endsWith(".ytdl"))
                ) f.delete()
            }
        }
    }

    fun statusLabelOf(status: String): String = TaskStatus.label(status)
}
