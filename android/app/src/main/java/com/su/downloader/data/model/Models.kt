package com.su.downloader.data.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 任务状态机,字符串与桌面版 core/models.py 完全一致。
 */
object TaskStatus {
    const val QUEUED = "queued"
    const val STARTING = "starting"
    const val DOWNLOADING = "downloading"
    const val PAUSED = "paused"
    const val PROCESSING = "processing"
    const val CANCELLING = "cancelling"
    const val CANCELLED = "cancelled"
    const val COMPLETED = "completed"
    const val FAILED = "failed"

    val TERMINAL = setOf(COMPLETED, FAILED, CANCELLED)
    val ACTIVE = setOf(STARTING, DOWNLOADING, PAUSED, PROCESSING)
    val RUNNING = ACTIVE + QUEUED + CANCELLING

    fun label(status: String): String = when (status) {
        QUEUED -> "等待中"
        STARTING -> "准备中"
        DOWNLOADING -> "下载中"
        PAUSED -> "已暂停"
        PROCESSING -> "处理中"
        CANCELLING -> "正在取消"
        CANCELLED -> "已取消"
        COMPLETED -> "已完成"
        FAILED -> "失败"
        else -> status
    }
}

enum class DownloadType(val label: String) {
    VIDEO("仅视频"),
    VIDEO_SUBS("视频+字幕"),
    AUDIO("仅音频"),
    MP3("MP3");

    companion object {
        fun from(name: String?): DownloadType = entries.firstOrNull { it.name == name } ?: VIDEO
    }
}

enum class MediaKind(val label: String) {
    VIDEO("视频"),
    GALLERY("图集"),
    GIF("GIF 动图"),
    LIVE_PHOTO("实况图"),
    MIXED_GALLERY("混合图集");

    val isGallery: Boolean get() = this != VIDEO

    companion object {
        fun from(name: String?): MediaKind = entries.firstOrNull { it.name == name } ?: VIDEO
    }
}

enum class GallerySelection(val label: String) {
    ALL("全部内容"),
    STATIC_ONLY("仅原图"),
    MOTION_ONLY("仅动态视频");

    companion object {
        fun from(name: String?): GallerySelection =
            entries.firstOrNull { it.name == name } ?: ALL
    }
}

data class DownloadTask(
    val taskId: String = UUID.randomUUID().toString().replace("-", ""),
    val url: String,
    val title: String,
    val outputDir: String,
    val filename: String,
    val downloadType: DownloadType = DownloadType.VIDEO,
    val quality: String = "best",
    val fileFormat: String = "mp4",
    val subtitleLanguages: List<String> = listOf("zh-Hans", "en"),
    /** 创建任务时固化，避免排队/重启后受全局设置变化影响。 */
    val subtitleDownload: Boolean = false,
    val subtitleEmbed: Boolean = true,
    val site: String = "Other",
    val thumbnail: String = "",
    val mediaKind: MediaKind = MediaKind.VIDEO,
    val gallerySelection: GallerySelection = GallerySelection.ALL,
    val imageCount: Int = 0,
    val motionCount: Int = 0,
    val gifCount: Int = 0,
    val resultFileCount: Int = 0,
    val conflictAction: String = "rename",
    /** 首次启动时完成唯一文件名分配后固化；字幕阶段 0% 退出后恢复也不能再次改名。 */
    val filenameAllocated: Boolean = false,
    val status: String = TaskStatus.QUEUED,
    val progress: Float = 0f,
    val speed: Long = 0L,
    val eta: Int = -1,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val createdAt: String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date()),
    val resultPath: String = "",
    val error: String = "",
    /** 处理阶段说明(合并/嵌入字幕等)或完成后的附加提示(未找到字幕等);不参与持久化 */
    val stageNote: String = "",
) {
    val isActive: Boolean get() = status in TaskStatus.ACTIVE

    /** 与桌面版 task_detail_text 相同的状态描述 */
    fun detailText(): String = when (status) {
        TaskStatus.QUEUED -> "等待空闲下载槽位"
        TaskStatus.STARTING -> "正在准备下载…"
        TaskStatus.PROCESSING ->
            if (stageNote.isNotBlank()) "下载完成,正在$stageNote…" else "下载完成,正在合并音视频或转换格式…"
        TaskStatus.COMPLETED -> if (mediaKind.isGallery) {
            "下载完成 · $imageCount 张内容 · $resultFileCount 个文件 · ${Formatter.humanBytes(totalBytes)}"
        } else if (stageNote.isNotBlank()) {
            "下载完成 · 文件大小 ${Formatter.humanBytes(totalBytes)} · $stageNote"
        } else {
            "下载完成 · 文件大小 ${Formatter.humanBytes(totalBytes)}"
        }
        TaskStatus.CANCELLED -> "任务已取消 · 已下载 ${Formatter.humanBytes(downloadedBytes)}"
        TaskStatus.CANCELLING -> "正在停止并释放文件…"
        TaskStatus.PAUSED -> "已暂停 · ${Formatter.humanBytes(downloadedBytes)} / ${Formatter.humanBytes(totalBytes)} · ${Formatter.humanPercent(progress)}"
        TaskStatus.FAILED -> error.ifBlank { "下载失败" }
        else -> if (mediaKind.isGallery && imageCount > 0) {
            val done = (progress * imageCount / 100f).toInt().coerceIn(0, imageCount)
            "${Formatter.humanPercent(progress)}   $done / $imageCount 张   ${Formatter.humanSpeed(speed)}"
        } else {
            "${Formatter.humanPercent(progress)}   ${Formatter.humanBytes(downloadedBytes)} / ${Formatter.humanBytes(totalBytes)}   ${Formatter.humanSpeed(speed)}   剩余 ${Formatter.humanDuration(eta)}"
        }
    }
}

/** 与桌面版 database/downloads 表一一对应的历史记录 */
data class HistoryRecord(
    val id: Long,
    val taskId: String,
    val title: String,
    val url: String,
    val savePath: String,
    val fileSize: Long,
    val downloadTime: String,
    val status: String,
    val site: String,
    val thumbnail: String,
    val optionsJson: String,
    val error: String,
)

data class FormatInfo(
    val formatId: String,
    val height: Int,
    val width: Int,
    val fps: Double,
    val ext: String,
    val filesize: Long,
    val vcodec: String,
    val acodec: String,
)

/** 解析结果,字段与桌面版 core/parser.py _normalize 对齐 */
data class ParsedVideo(
    val id: String,
    val title: String,
    val uploader: String,
    val duration: Long,
    val thumbnail: String,
    val webpageUrl: String,
    val site: String,
    val formats: List<FormatInfo>,
    val estimatedSize: Long,
    /** 最高视频清晰度的短边；竖屏 1080x1920 应按 1080p 展示。 */
    val bestVideoEdge: Int,
    val mediaKind: MediaKind = MediaKind.VIDEO,
    val imageCount: Int = 0,
    val motionCount: Int = 0,
    val gifCount: Int = 0,
)

/** 人类可读格式化,与桌面版 core/formatter.py 一致(1024 进制) */
object Formatter {
    private val units = listOf("B", "KB", "MB", "GB", "TB")

    fun humanBytes(value: Long): String {
        if (value <= 0L) return "--"
        var v = value.toDouble()
        var i = 0
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024
            i++
        }
        return if (i == 0) "${value} B" else String.format(Locale.US, "%.1f %s", v, units[i])
    }

    fun humanDuration(seconds: Int): String {
        if (seconds < 0) return "--:--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun humanSpeed(bytesPerSecond: Long): String =
        if (bytesPerSecond <= 0) "--" else humanBytes(bytesPerSecond) + "/s"

    fun humanPercent(progress: Float): String = String.format(Locale.US, "%.1f%%", progress)

    /** 文件名净化,与桌面版 safe_filename 一致 */
    fun safeFilename(name: String): String {
        val cleaned = name.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").trimEnd('.')
        return if (cleaned.length > 180) cleaned.substring(0, 180) else cleaned.ifBlank { "video" }
    }
}

/** 站点自动分类目录,与桌面版 formatter.SITE_DIRECTORIES 一致 */
object SiteDirectories {
    private val map = linkedMapOf(
        "youtube" to "YouTube", "youtu.be" to "YouTube",
        "bilibili" to "Bilibili", "b23.tv" to "Bilibili",
        "twitter" to "Twitter", "x.com" to "Twitter",
        "tiktok" to "TikTok", "douyin" to "抖音",
        "xiaohongshu" to "小红书", "xhslink.com" to "小红书",
        "instagram" to "Instagram", "facebook" to "Facebook",
        "reddit" to "Reddit", "vimeo" to "Vimeo",
    )

    fun forSite(site: String): String {
        val lower = site.lowercase()
        for ((key, dir) in map) if (lower.contains(key)) return dir
        return "Other"
    }

    fun forUrl(url: String): String {
        val lower = url.lowercase()
        for ((key, dir) in map) if (lower.contains(key)) return dir
        return "Other"
    }
}
