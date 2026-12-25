package com.su.downloader.platform

import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.HistoryRecord
import com.su.downloader.data.model.SiteDirectories
import java.io.File
import org.json.JSONObject

internal val generatedItem = Regex("""(?:\d+(?:_live|_motion|_MP)?|\d{2}_(?:image|video|gif)(?:\.\d+)?)\.[A-Za-z0-9]+""")

private fun File.isDirectEntry(): Boolean {
    val parent = parentFile ?: return false
    return name != "." && name != ".." && canonicalFile == File(parent.canonicalFile, name)
}

private fun File.isAlbum(record: HistoryRecord): Boolean {
    if (!isDirectory || !isDirectEntry() || canonicalFile.parentFile == null) return false
    if (name.equals("Su Downloader", true) || name.equals(record.site, true) ||
        SiteDirectories.isCategory(name)) return false
    val outputDir = runCatching { JSONObject(record.optionsJson).optString("output_dir") }.getOrNull()
    return outputDir.isNullOrBlank() || outputDir.startsWith("content://") || canonicalFile != File(outputDir).canonicalFile
}

/** Preview and deletion use the same ownership rules. Never expand a manifest into a directory scan. */
internal data class HistoryFilePlan(val refs: List<String>, val album: File?) {
    fun delete(deleteContent: (String) -> Unit) {
        for (ref in refs) {
            if (ref.startsWith("content://")) {
                deleteContent(ref)
            } else {
                val file = File(ref)
                if (!file.exists()) continue
                check(file.isFile && file.isDirectEntry() && (file.delete() || !file.exists())) {
                    "文件删除失败，历史记录已保留"
                }
            }
        }
        val dir = album ?: return
        if (!dir.isDirectory || !dir.isDirectEntry()) return
        val marker = dir.listFiles()?.singleOrNull()
        if (marker?.name == ".su-downloader" && marker.isDirectory && marker.isDirectEntry() &&
            marker.list()?.isEmpty() == true) marker.delete()
        if (dir.list()?.isEmpty() == true) dir.delete()
    }
}

internal fun historyFilePlan(record: HistoryRecord): HistoryFilePlan {
    val gallery = HistoryDb.mediaKindOf(record.optionsJson).isGallery
    val saved = record.savePath.takeIf { it.isNotBlank() && !it.startsWith("content://") }
        ?.let(::File)?.takeIf { it.isAbsolute }
    val outputs = record.outputFiles.ifEmpty { HistoryDb.outputFiles(record.optionsJson) }
    val refs = linkedSetOf<String>()
    fun addFile(file: File, sidecars: Boolean) {
        if (!file.isAbsolute || !file.isFile || !file.isDirectEntry()) return
        refs.add(file.absolutePath)
        if (sidecars) file.parentFile?.listFiles()?.filter { isAssociatedSubtitle(file, it) && it.isDirectEntry() }
            ?.forEach { refs.add(it.absolutePath) }
    }

    var album: File? = null
    if (outputs.isNotEmpty()) {
        val singleVideo = !gallery && HistoryDb.downloadTypeOf(record.optionsJson) in
            setOf(DownloadType.VIDEO, DownloadType.VIDEO_SUBS)
        for ((index, ref) in outputs.withIndex()) {
            if (ref.startsWith("content://")) {
                refs.add(ref)
            } else {
                val file = File(ref)
                addFile(file, sidecars = singleVideo && index == 0)
                if (gallery && album == null && saved != null && file.parentFile == saved && saved.isAlbum(record)) {
                    album = saved
                }
            }
        }
    } else if (saved?.isFile == true) {
        addFile(saved, sidecars = true)
    } else if (gallery && saved != null && saved.isAlbum(record)) {
        album = saved
        saved.listFiles()?.filter { generatedItem.matches(it.name) }?.forEach { addFile(it, sidecars = false) }
    }
    return HistoryFilePlan(refs.toList(), album)
}

private val subtitleLanguage = Regex("[a-zA-Z]{2,3}(?:[-_][a-zA-Z0-9]{2,8})*")
/** Match the exact media name and language suffixes, never another part/chapter. */
internal fun isAssociatedSubtitle(media: File, candidate: File): Boolean {
    val stem = media.nameWithoutExtension
    if (stem.isBlank() || candidate == media || !candidate.isFile) return false
    if (candidate.canonicalFile.parentFile != media.canonicalFile.parentFile) return false
    if (candidate.extension.lowercase() !in setOf("srt", "vtt", "ass", "ssa", "lrc", "ttml")) return false
    val name = candidate.nameWithoutExtension
    return name == stem || (name.startsWith("$stem.") &&
        subtitleLanguage.matches(name.removePrefix("$stem.")))
}
