package com.su.downloader.platform

import com.su.downloader.data.model.*
import com.su.downloader.data.CookieStore
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class UiBridgeContractTest {
    @Test fun credentialSummaryDoesNotExposeSecrets() {
        val site = CookieStore.inspectSites(
            listOf("#HttpOnly_.bilibili.com\tTRUE\t/\tTRUE\t1100\tSESSDATA\tprivate-value"), 1000,
        ).first { it.name == "Bilibili" }.toUi()
        assertEquals("expiring", site["status"])
        assertEquals(true, site["saved"])
        assertEquals(1100L, site["expiresAt"])
        assertFalse(site.toString().contains("private-value"))
        assertFalse(site.toString().contains("SESSDATA"))
    }

    private fun task(status: String) = DownloadTask(url = "https://example.com", title = "test",
        outputDir = "Download", filename = "test", status = status)
    @Test fun processingCannotPauseAndCancellingCannotRetry() {
        assertFalse("pause" in taskActions(task(TaskStatus.PROCESSING)))
        assertFalse("retry" in taskActions(task(TaskStatus.CANCELLING)))
        assertEquals(listOf("resume", "cancel"), taskActions(task(TaskStatus.PAUSED)))
    }
    @Test fun completedFilesOpenAndTerminalRecordsRemove() {
        assertTrue(taskActions(task(TaskStatus.COMPLETED).copy(resultPath = "/test.mp4")).containsAll(listOf("open", "folder", "remove", "retry")))
        assertFalse("open" in taskActions(task(TaskStatus.FAILED)))
        assertFalse("remove" in taskActions(task(TaskStatus.DOWNLOADING)))
    }
    @Test fun taskSnapshotKeepsNativeStatusAndProgressSemantics() {
        val dto = task(TaskStatus.DOWNLOADING).copy(progress = 45.5f, speed = 2048L).toUi()
        assertEquals("downloading", dto["status"])
        assertEquals(45.5, dto["progress"])
        assertEquals(2048L, dto["speed"])
    }
    @Test fun sidecarsNeverMatchSimilarNamesOrDifferentDirectories() {
        val root = Files.createTempDirectory("su-history-test").toFile()
        try {
            val media = root.resolve("movie.mp4").apply { writeText("") }
            for (name in listOf("movie.srt", "movie.zh-Hans.srt", "movie.en-orig.vtt", "movie.eng.ass")) {
                assertTrue(name, isAssociatedSubtitle(media, root.resolve(name).apply { writeText("") }))
            }
            for (name in listOf("movie2.srt", "movie.part2.srt", "movie.zh-Hans.mp4", "movie_extra.srt")) {
                assertFalse(name, isAssociatedSubtitle(media, root.resolve(name).apply { writeText("") }))
            }
            val elsewhere = root.resolve("other").apply { mkdir() }.resolve("movie.srt").apply { writeText("") }
            assertFalse(isAssociatedSubtitle(media, elsewhere))
        } finally { root.deleteRecursively() }
    }
}
