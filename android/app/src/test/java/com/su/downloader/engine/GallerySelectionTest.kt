package com.su.downloader.engine

import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.TaskStatus
import com.su.downloader.platform.toUi
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GallerySelectionTest {
    private val task = DownloadTask(
        url = "https://example.org/post", title = "album", filename = "album", outputDir = "test",
        selectedIndices = listOf(1, 3),
    )

    @Test fun douyinKeepsLivePairsAndGifAtTheirOriginalPositions() {
        val assets = listOf(
            DouyinGallery.Asset(listOf("first"), emptyList(), false),
            DouyinGallery.Asset(listOf("cover", "backup"), listOf("motion"), false),
            DouyinGallery.Asset(listOf("third"), emptyList(), false),
            DouyinGallery.Asset(listOf("last.gif"), emptyList(), true),
        )
        val parsed = DouyinGallery.parsedVideo(JSONObject(), assets, task.url)
        assertEquals(listOf("image", "live", "image", "gif"), parsed.items.map { it.kind })
        assertEquals(listOf("first", "cover", "third", "last.gif"), parsed.items.map { it.thumbnail })
        assertEquals(assets.indices.toList(), parsed.items.map { it.index })
        val dto = parsed.toUi()["items"] as List<*>
        assertEquals("live", (dto[1] as Map<*, *>)["kind"])
        assertEquals(listOf("02", "02_live", "04"), DouyinGallery.plan(task, assets).map { it.stem(2) })
    }

    @Test fun xiaohongshuKeepsOriginalNumberingAndMotionPreset() {
        val assets = List(4) { index ->
            val motion = if (index == 3) listOf("motion") else emptyList()
            XiaohongshuMedia.Asset(listOf("photo$index"), motion, "other")
        }
        val page = XiaohongshuMedia.NotePage(JSONObject(), "note", task.url)
        val items = XiaohongshuMedia.parsedVideo(page, assets).items
        assertEquals(listOf("image", "image", "image", "live"), items.map { it.kind })
        assertEquals(assets.indices.map { "photo$it" }, items.map { it.thumbnail })
        assertEquals(assets.indices.toList(), items.map { it.index })
        assertEquals(listOf("02", "04", "04_live"), XiaohongshuMedia.plan(task, assets).map { it.stem(2) })
        val motion = task.copy(selectedIndices = emptyList(), gallerySelection = GallerySelection.MOTION_ONLY)
        assertEquals("04_live", XiaohongshuMedia.plan(motion, assets).single().stem(2))
    }

    @Test fun partialRetryKeepsTheOriginalHistoryAndResetsProgress() {
        val completed = task.copy(
            status = TaskStatus.COMPLETED, progress = 100f, failedIndices = listOf(3),
            resultFileCount = 1, downloadedBytes = 12, totalBytes = 12, outputFiles = listOf("02.jpg"),
            filenameAllocated = true, conflictAction = "overwrite",
        )
        val retry = completed.forRetry(true, "now")
        assertNotEquals(completed.taskId, retry.taskId)
        assertEquals(listOf(3), retry.selectedIndices)
        assertTrue(retry.failedIndices.isEmpty() && retry.outputFiles.isEmpty())
        assertEquals(TaskStatus.QUEUED, retry.status)
        assertEquals(0f, retry.progress, 0f)
        assertEquals(0L, retry.downloadedBytes)
        assertEquals("rename", retry.conflictAction)
        assertEquals(task.selectedIndices, completed.forRetry(false, "now").selectedIndices)
    }
}
