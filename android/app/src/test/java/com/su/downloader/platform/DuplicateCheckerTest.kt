package com.su.downloader.platform

import com.su.downloader.data.model.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class DuplicateCheckerTest {
    private val video = ParsedVideo(
        id = "123", title = "clip", uploader = "author", duration = 10, thumbnail = "",
        webpageUrl = "https://v.douyin.com/short/", site = "Douyin", formats = emptyList(),
        estimatedSize = 0, bestVideoEdge = 1080,
    )
    private val record = HistoryRecord(
        id = 7, taskId = "old", title = "clip", url = "https://www.douyin.com/video/123",
        savePath = "", fileSize = 4096, downloadTime = "2026-03-01 10:00:00", status = TaskStatus.COMPLETED,
        site = "抖音", thumbnail = "", optionsJson = "{}", error = "",
    )

    @Test fun parsedShortLinksMatchCanonicalLegacyUrlsAndStoredIdsAcrossAliases() {
        fun checkWork(site: String, alias: String, id: String, shortUrl: String, canonical: String) {
            val parsed = video.copy(site = site, id = id, webpageUrl = shortUrl)
            val separator = if ('?' in canonical) '&' else '?'
            val legacy = record.copy(site = alias, url = "$canonical${separator}utm_source=test")
            assertTrue(alias in WorkIdentity(site, id, shortUrl).siteAliases)
            assertEquals(site, 7L, DuplicateChecker.find(parsed, emptyList(), listOf(legacy))?.historyId)
            val stored = legacy.copy(url = shortUrl, mediaId = id)
            val full = parsed.copy(webpageUrl = canonical)
            assertEquals(site, 7L, DuplicateChecker.find(full, emptyList(), listOf(stored))?.historyId)
        }
        checkWork("douyin", "抖音", "123", video.webpageUrl, record.url)
        checkWork("抖音", "Douyin", "123", video.webpageUrl, "https://www.douyin.com/note/123")
        checkWork("X", "Twitter", "456", "https://t.co/abc", "https://x.com/user/status/456")
        checkWork("Bilibili", "BiliBili", "BV1aB23", "https://b23.tv/abc", "https://www.bilibili.com/video/BV1aB23/")
        checkWork("BiliBili", "Bilibili", "av123", "https://b23.tv/abc", "https://www.bilibili.com/video/av123")
        val youtube = "AbC123_4-56"
        checkWork("Youtube", "YouTube", youtube, "https://youtu.be/$youtube", "https://www.youtube.com/watch?v=$youtube")
        checkWork("YouTube", "Youtube", youtube, "https://youtu.be/$youtube", "https://youtube.com/shorts/$youtube")
        checkWork("小红书", "Xiaohongshu", "abc123", "https://xhslink.com/a", "https://www.xiaohongshu.com/explore/abc123")
        checkWork("Xiaohongshu", "小红书", "abc123", "https://xhslink.cn/a", "https://www.xiaohongshu.com/discovery/item/abc123")
    }

    @Test fun urlFallbackDropsTrackingButKeepsWorkParametersAndSiteBoundaries() {
        val parsed = video.copy(site = "Example", id = "", webpageUrl = "https://EXAMPLE.org/view/?id=1&utm_campaign=test")
        val legacy = record.copy(site = "example", url = "https://example.org/view?vd_source=a&id=1&spm_id_from=b&share_source=c#top")
        assertNotNull(DuplicateChecker.find(parsed, emptyList(), listOf(legacy)))
        assertNull(DuplicateChecker.find(parsed, emptyList(), listOf(legacy.copy(url = "https://example.org/view?id=2"))))
        assertNull(DuplicateChecker.find(video, emptyList(), listOf(record.copy(site = "X", mediaId = "123"))))
        assertNull(DuplicateChecker.find(video, emptyList(), listOf(record.copy(status = TaskStatus.FAILED))))
    }

    @Test fun comparesKnownVideoEdgesOnlyAndPrefersTheHighestCompletedVersion() {
        fun match(options: String, parsed: ParsedVideo = video) = checkNotNull(
            DuplicateChecker.find(parsed, emptyList(), listOf(record.copy(optionsJson = options))),
        )
        val low = """{"quality":"720","best_video_edge":2160}"""
        val full = """{"quality":"best","best_video_edge":1080}"""
        assertEquals(720, match(low).recordedEdge)
        assertTrue(match(low).canUpgradeQuality)
        assertTrue(match("""{"douyin_fast_result":true}""", video.copy(bestVideoEdge = 2160)).canUpgradeQuality)
        assertFalse(match(full).canUpgradeQuality)
        assertFalse(match("""{"quality":"1080"}""").canUpgradeQuality)
        assertFalse(match("""{"quality":"best"}""").canUpgradeQuality)
        assertFalse(match(low, video.copy(mediaKind = MediaKind.GALLERY)).canUpgradeQuality)
        assertFalse(match("""{"quality":"720","media_kind":"GALLERY"}""").canUpgradeQuality)
        assertFalse(match("""{"quality":"720","download_type":"AUDIO"}""").canUpgradeQuality)
        val records = listOf(record.copy(id = 8, optionsJson = low), record.copy(optionsJson = full))
        assertEquals(7L, DuplicateChecker.find(video, emptyList(), records)?.historyId)
    }

    @Test fun liveQueueTakesPriorityAndTerminalFailuresDoNotMatch() {
        val task = DownloadTask(url = record.url, title = "clip", site = "douyin", outputDir = "", filename = "clip")
        for (status in TaskStatus.ACTIVE + TaskStatus.QUEUED) {
            val match = DuplicateChecker.find(video, listOf(task.copy(status = status)), listOf(record))
            assertEquals("queue", match?.source)
            assertEquals(status, match?.status)
            assertNull(match?.historyId)
        }
        val done = task.copy(status = TaskStatus.COMPLETED, bestVideoEdge = 720)
        assertTrue(checkNotNull(DuplicateChecker.find(video, listOf(done), emptyList())).canUpgradeQuality)
        for (status in listOf(TaskStatus.CANCELLED, TaskStatus.FAILED)) {
            assertNull(DuplicateChecker.find(video, listOf(task.copy(status = status)), emptyList()))
        }
    }

    @Test fun snapshotReportsOnlyExistingOutputsAndClearsDuplicateWithoutPreview() {
        val file = Files.createTempFile("duplicate-test", ".mp4").toFile()
        val saved = record.copy(savePath = file.absolutePath)
        fun lookup() = checkNotNull(DuplicateChecker.find(video, emptyList(), listOf(saved)))
        try {
            val snapshot = ParseSnapshot(parsed = video, duplicate = lookup())
            val dto = snapshot.toUi()["duplicate"] as Map<*, *>
            assertEquals(true, dto["fileExists"])
            assertEquals(7L, dto["historyId"])
            assertEquals(1080, dto["currentBestEdge"])
            assertNull(snapshot.copy(parsed = null).toUi()["duplicate"])
        } finally {
            file.delete()
        }
        assertFalse(lookup().fileExists)
    }
}
