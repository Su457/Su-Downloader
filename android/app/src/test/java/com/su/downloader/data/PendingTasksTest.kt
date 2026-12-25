package com.su.downloader.data

import com.su.downloader.data.PendingTasks.itemIndices
import com.su.downloader.data.PendingTasks.putItemIndices
import com.su.downloader.data.model.DownloadTask
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PendingTasksTest {
    @Test fun itemIndicesRoundTripAndLegacySnapshotsUseThePreset() {
        val task = DownloadTask(
            url = "post", title = "album", filename = "album", outputDir = "test",
            selectedIndices = listOf(5, 1, 3, 1), failedIndices = listOf(5, 3, 5),
        )
        val snapshot = JSONObject().apply { putItemIndices(task) }
        val restored = JSONObject(snapshot.toString())
        assertEquals(listOf(1, 3, 5), restored.itemIndices("selected_indices"))
        assertEquals(listOf(3, 5), restored.itemIndices("failed_indices"))
        assertEquals(emptyList<Int>(), JSONObject().itemIndices("selected_indices"))
        assertEquals(emptyList<Int>(), JSONObject().itemIndices("failed_indices"))
    }
}
