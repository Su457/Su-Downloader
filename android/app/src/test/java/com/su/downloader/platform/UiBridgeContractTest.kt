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

    @Test fun onlySystemPausedTasksOfferBackgroundSettings() {
        assertEquals(false, task(TaskStatus.PAUSED).toUi()["pausedBySystem"])
        val stopped = task(TaskStatus.PAUSED).copy(pausedBySystem = true)
        assertEquals(true, stopped.toUi()["pausedBySystem"])
        assertEquals(false, stopped.copy(status = TaskStatus.DOWNLOADING).toUi()["pausedBySystem"])
    }

    @Test fun parseDiagnosisKeepsDetailsAndClearsWithTheError() {
        val snapshot = ParseSnapshot(url = "https://b23.tv/abcd", error = "Cookies have expired")
        val dto = snapshot.toUi()
        assertEquals(snapshot.error, dto["error"])
        assertEquals("expired", (dto["diagnosis"] as Map<*, *>)["kind"])
        assertEquals("Bilibili", snapshot.diagnosis?.get("site"))
        assertNull(snapshot.copy(error = null).toUi()["diagnosis"])
    }

    @Test fun diagnosisResolvesOnlyTrustedLoginSitesAndHttpLinks() {
        fun site(url: String) = diagnoseParseFailure(url, "Login required")["site"]
        assertEquals("X", site("https://mobile.twitter.com/status/1"))
        assertEquals("YouTube", site("https://youtu.be/abc"))
        assertEquals("小红书", site("https://xhslink.com/a/abc"))
        assertEquals("抖音", site("https://v.douyin.com/id/"))
        assertNull(site("https://x.com.example.org/?q=youtube.com"))
        for (url in listOf("file:///tmp/x.com", "intent://x.com", "https://foo@x.com/", "not a url")) {
            assertEquals(false, diagnoseParseFailure(url, "HTTP 404")["canOpen"])
            assertNull(site(url))
        }
    }

    @Test fun parseHelpDistinguishesAuthenticationNetworkAndOtherFailures() {
        for ((message, kind) in mapOf(
            "Sign in to confirm your age" to "login",
            "Private video. Sign in if you have access" to "restricted",
            "HTTP Error 403: Forbidden" to "forbidden",
            "HTTP Error 429: Too Many Requests" to "rateLimit",
            "解析超时，请检查网络、代理或 Cookie 后重试" to "network",
            "Connection reset by peer" to "network",
            "ProxyError: connection refused" to "proxy",
            "Unable to extract initial data" to "engine",
            "Unsupported URL" to "unsupported",
            "HTTP Error 404: Not Found" to "removed",
            "EACCES (Permission denied)" to "storage",
            "No space left on device" to "space",
            "unexpected response" to "unknown",
        )) assertEquals(message, kind, diagnoseParseFailure("https://example.org", message)["kind"])
    }

    private fun task(status: String) = DownloadTask(url = "https://example.com", title = "test",
        outputDir = "Download", filename = "test", status = status)

    @Test fun partialRetryRequiresTerminalFailuresAndExposesOriginalIndices() {
        for (status in listOf(TaskStatus.COMPLETED, TaskStatus.FAILED)) {
            val partial = task(status).copy(
                downloadBackend = DownloadBackend.DOUYIN_GALLERY,
                selectedIndices = listOf(0, 2), failedIndices = listOf(2),
            )
            assertTrue("retryFailedItems" in taskActions(partial))
            assertEquals(listOf(0, 2), partial.toUi()["selectedIndices"])
            assertEquals(listOf(2), partial.toUi()["failedIndices"])
            assertFalse("retryFailedItems" in taskActions(partial.copy(failedIndices = emptyList())))
            assertFalse("retryFailedItems" in taskActions(partial.copy(status = TaskStatus.PAUSED)))
        }
    }

    @Test fun failedDownloadsOfferTargetedRecoveryAndRetainTheOriginalError() {
        val failed = task(TaskStatus.FAILED).copy(url = "https://b23.tv/example")
        for ((message, kind) in mapOf(
            "HTTP Error 403: Forbidden" to "forbidden",
            "CDN signed URL has expired" to "forbidden",
            "Cookie 已过期" to "expired",
            "请先登录" to "login",
            "X 第 2 项下载失败，请重新解析或重试" to "partial",
            "ENOSPC" to "space",
            "请重新选择自定义目录" to "storage",
            "ProxyError: connection refused" to "proxy",
            "Connection reset by peer" to "network",
            "站点风控或 yt-dlp 过时" to "engine",
        )) {
            val dto = failed.copy(error = message).toUi()
            val diagnosis = dto["diagnosis"] as Map<*, *>
            assertEquals(message, kind, diagnosis["kind"])
            assertEquals("Bilibili", diagnosis["site"])
            assertEquals(message, dto["error"])
        }
        assertTrue("reparse" in taskActions(failed))
        val retry = failed.copy(status = TaskStatus.QUEUED)
        assertNull(retry.toUi()["diagnosis"])
        assertFalse("reparse" in taskActions(retry))
    }

    @Test fun sharingHandlesPublishedStreamsAndPrivateFiles() {
        val done = task(TaskStatus.COMPLETED)
        val published = done.copy(outputFiles = listOf("content://media/external/video/media/10"))
        assertTrue("share" in taskActions(published))
        assertFalse("saveToGallery" in taskActions(published))
        assertFalse("share" in taskActions(done))
        val media = Files.createTempFile("su-share", ".jpg").toFile()
        try {
            val local = done.copy(resultPath = media.path, storageMode = "private")
            val parent = checkNotNull(media.parent)
            assertTrue(taskActions(local, parent).containsAll(listOf("share", "saveToGallery")))
            assertFalse("saveToGallery" in taskActions(local, "$parent-other"))
        } finally { media.delete() }
        assertEquals("video/mp4", shareMime(listOf("video/mp4")))
        assertEquals("image/*", shareMime(listOf("image/jpeg", "image/png")))
        assertEquals("*/*", shareMime(listOf("image/jpeg", "video/mp4")))
    }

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
