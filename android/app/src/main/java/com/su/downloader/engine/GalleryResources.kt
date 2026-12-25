package com.su.downloader.engine

import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import java.io.File

internal class CollectionDownloadException(
    message: String,
    val failedIndices: List<Int>,
) : Exception(message)

internal data class GalleryResource(
    val index: Int,
    val candidates: List<String>,
    val motion: Boolean,
    val gif: Boolean = false,
) {
    fun stem(width: Int) = (index + 1).toString().padStart(width, '0') + if (motion) "_live" else ""
}

internal data class GalleryAsset(
    val images: List<String>,
    val motions: List<String>,
    val gif: Boolean = false,
)

internal fun galleryResources(task: DownloadTask, assets: List<GalleryAsset>): List<GalleryResource> = buildList {
    val selected = task.selectedIndices.toSet()
    val mode = task.gallerySelection
    assets.forEachIndexed { index, asset ->
        if (selected.isNotEmpty() && index !in selected) return@forEachIndexed
        // An explicitly added still is valid even with the motion preset.
        val includeStill = mode != GallerySelection.MOTION_ONLY || (index in selected && asset.motions.isEmpty())
        if (includeStill && asset.images.isNotEmpty()) {
            add(GalleryResource(index, asset.images, motion = false, gif = asset.gif))
        }
        if (mode != GallerySelection.STATIC_ONLY && asset.motions.isNotEmpty()) {
            add(GalleryResource(index, asset.motions, motion = true))
        }
    }
}

internal fun clearGalleryOutputs(folder: File, selectedIndices: List<Int>) {
    val owned = Regex("""(\d+)(?:_live|_motion|_MP)?\.[A-Za-z0-9]+(?:\.part)?""")
    folder.listFiles()?.forEach { file ->
        val match = owned.matchEntire(file.name) ?: return@forEach
        val position = match.groupValues[1].toIntOrNull() ?: return@forEach
        if (file.isFile && (selectedIndices.isEmpty() || position - 1 in selectedIndices)) file.delete()
    }
}
