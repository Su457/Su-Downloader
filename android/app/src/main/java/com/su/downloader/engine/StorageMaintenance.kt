package com.su.downloader.engine

import android.content.Context
import android.os.StatFs
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.SiteDirectories
import com.su.downloader.platform.isAssociatedSubtitle
import java.io.File

internal class StorageMaintenance(private val context: Context, private val history: HistoryDb) {
    private val root get() = context.getExternalFilesDir(null) ?: context.filesDir

    fun stats(): Map<String, Long> {
        val storage = StatFs(root.absolutePath)
        val downloads = PrivateFiles.media(root).toList()
        return mapOf(
            "freeBytes" to storage.availableBytes,
            "totalBytes" to storage.totalBytes,
            "privateCount" to downloads.size.toLong(),
            "privateBytes" to downloads.sumOf { it.length() },
            "tempBytes" to PrivateFiles.size(context.cacheDir) + PrivateFiles.tempRoots(root).sumOf(PrivateFiles::size),
        )
    }

    fun clean(ids: Set<String>) = PrivateFiles.clean(root, File(context.cacheDir, "flutter-thumbnails"), ids)

    /** Export never overwrites another copy, even when downloads normally use overwrite. */
    fun export(
        config: AppConfig,
        protectedTasks: List<DownloadTask>,
        moved: MutableMap<String, Pair<String, List<String>>>,
    ): Map<String, Long> {
        val publisher = StoragePublisher(context)
        val records = history.privateRecords(root.absolutePath).associateBy { it.savePath }
        val folders = PrivateFiles.media(root).filterNot { file ->
            protectedTasks.any { task ->
                val dir = File(task.outputDir)
                when {
                    task.downloadBackend.isCollection ->
                        file.path.startsWith(File(dir, task.filename).path + File.separator)
                    file.parentFile != dir -> false
                    else -> task.filename.contains("%(") || file.name.startsWith("${task.filename}.")
                }
            }
        }.groupBy { it.parentFile!! }
        var count = 0L
        var bytes = 0L
        var retained = 0L
        for ((dir, files) in folders) {
            val albumRecord = records[dir.absolutePath]
            // Numbered resources can survive after the corresponding history row was cleared.
            val album = albumRecord != null || (dir != root && files.all {
                it.nameWithoutExtension.matches(Regex("""\d+(?:_live|_motion|_MP)?"""))
            } && files.none { it.path in records })
            val groups = if (album) listOf(files) else {
                val media = files.filter { it.extension.lowercase() !in StoragePolicy.subtitles }
                files.groupBy { file ->
                    media.firstOrNull { isAssociatedSubtitle(it, file) }?.nameWithoutExtension ?: file.nameWithoutExtension
                }.values
            }
            for (group in groups) {
                val record = albumRecord ?: group.firstNotNullOfOrNull { records[it.path] }
                val parent = if (album) dir.parentFile else dir
                val siteName = parent?.name.orEmpty()
                val site = record?.site ?: when (siteName) {
                    "抖音" -> "Douyin"
                    "小红书" -> "Xiaohongshu"
                    else -> siteName.takeIf { SiteDirectories.forSite(it) != "Other" } ?: "Other"
                }
                val task = DownloadTask(
                    url = "", title = "", outputDir = "", filename = "", storageMode = "public",
                    site = site, autoClassify = config.autoClassify,
                    mediaKind = record?.let { HistoryDb.mediaKindOf(it.optionsJson) } ?: MediaKind.VIDEO,
                )
                if (group.any { it.length() == 0L }) {
                    retained += group.size
                    continue
                }
                val ordered = group.sortedBy { it.extension.lowercase() in StoragePolicy.subtitles }
                val outputs = publisher.publish(task, ordered, if (album) dir.name else "")
                val changes = mutableMapOf<String, Pair<String, List<String>>>()
                if (album) changes[dir.path] = outputs.first().path.substringBeforeLast('/') to outputs.map { it.ref }
                for (output in outputs) {
                    val associated = outputs.filter { isAssociatedSubtitle(output.source, it.source) }
                    changes[output.source.path] = output.path to (listOf(output.ref) + associated.map { it.ref })
                }
                // Do not delete any source until both provider and database writes have succeeded.
                history.relocate(changes)
                moved.putAll(changes)
                for (output in outputs) {
                    val size = output.source.length()
                    if (output.source.delete()) {
                        count++
                        bytes += size
                    } else retained++
                }
                if (album) dir.delete() // Empty directories only.
            }
        }
        return mapOf("count" to count, "bytes" to bytes, "retained" to retained)
    }
}
