package com.su.downloader.platform

import android.net.Uri
import com.su.downloader.data.model.*
import java.io.File
import org.json.JSONObject

data class DuplicateMatch(
    val source: String,
    val historyId: Long?,
    val taskId: String,
    val title: String,
    val status: String,
    val downloadTime: String,
    val quality: String,
    val recordedEdge: Int,
    val fileSize: Long,
    val savePath: String,
    val fileExists: Boolean,
    val canUpgradeQuality: Boolean,
    val currentBestEdge: Int,
)

internal object DuplicateChecker {
    fun find(parsed: ParsedVideo, tasks: List<DownloadTask>, history: List<HistoryRecord>): DuplicateMatch? {
        val identity = WorkIdentity(parsed.site, parsed.id, parsed.webpageUrl)
        val queued = tasks.asReversed().filter {
            (it.isActive || it.status == TaskStatus.QUEUED || it.status == TaskStatus.COMPLETED) &&
                identity.matches(it.site, it.mediaId, it.url)
        }
        queued.firstOrNull { it.status != TaskStatus.COMPLETED }?.let { return it.match(parsed) }

        val records = history.filter {
            it.status == TaskStatus.COMPLETED && identity.matches(it.site, it.mediaId, it.url)
        }
        val saved = records.mapTo(hashSetOf()) { it.taskId }
        val completed = records.map { it.match(parsed) } + queued.filterNot { it.taskId in saved }.map { it.match(parsed) }
        val best = completed.maxWithOrNull(compareBy<DuplicateMatch> { it.recordedEdge }
            .thenBy { it.downloadTime }.thenBy { it.historyId }) ?: return null
        if (best.historyId == null) return best
        val record = records.first { it.id == best.historyId }
        return best.copy(fileExists = runCatching { record.hasExistingFiles() }.getOrDefault(false))
    }

    private fun recordedEdge(quality: String, bestEdge: Int, fast: Boolean, kind: MediaKind, type: DownloadType): Int {
        if (kind != MediaKind.VIDEO || type == DownloadType.AUDIO || type == DownloadType.MP3) return 0
        val limit = quality.trim().removeSuffix("p").toIntOrNull()?.takeIf { it > 0 }
        val available = bestEdge.takeIf { it > 0 } ?: if (fast) 720 else null
        return listOfNotNull(limit, available).minOrNull() ?: 0
    }

    private fun ParsedVideo.canUpgrade(edge: Int) = mediaKind == MediaKind.VIDEO && edge > 0 && bestVideoEdge > edge

    private fun HistoryRecord.match(parsed: ParsedVideo): DuplicateMatch {
        val options = runCatching { JSONObject(optionsJson) }.getOrElse { JSONObject() }
        val quality = options.optString("quality").ifBlank { "best" }
        val edge = recordedEdge(quality, options.optInt("best_video_edge"), options.optBoolean("douyin_fast_result"),
            MediaKind.from(options.optString("media_kind")), DownloadType.from(options.optString("download_type")))
        return DuplicateMatch("history", id, taskId, title, status, downloadTime, quality, edge, fileSize,
            savePath, false, parsed.canUpgrade(edge), parsed.bestVideoEdge)
    }

    private fun DownloadTask.match(parsed: ParsedVideo): DuplicateMatch {
        val edge = recordedEdge(quality, bestVideoEdge, douyinFastResult, mediaKind, downloadType)
        val exists = outputFiles.ifEmpty { listOf(resultPath) }.any { path ->
            if (path.startsWith("content://")) contentExists(Uri.parse(path)) == true
            else path.isNotBlank() && File(path).isFile
        }
        return DuplicateMatch("queue", null, taskId, title, status, createdAt, quality, edge, totalBytes,
            resultPath, exists, status == TaskStatus.COMPLETED && parsed.canUpgrade(edge), parsed.bestVideoEdge)
    }
}
