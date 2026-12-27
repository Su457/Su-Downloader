package com.su.downloader.service

import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadServiceTest {
    @Test
    fun `minimal foreground notification omits identifying details and processing omits speed`() {
        val active = DownloadTask(
            url = "https://example.org", title = "private title", filename = "clip", outputDir = "test",
            status = TaskStatus.DOWNLOADING, progress = 45.3f, speed = 1024,
        )
        assertEquals(null, progressDetails(active, enabled = false))
        val details = requireNotNull(progressDetails(active, enabled = true))
        assertEquals(active.title, details.name)
        assertEquals(45, details.percent)
        assertTrue(!details.speedLabel.isNullOrBlank())
        assertEquals(null, progressDetails(active.copy(status = TaskStatus.PROCESSING), true)?.speedLabel)
    }


    @Test
    fun `timeout pauses and schedules persistence before cleanup even when notifications are denied`() {
        val calls = mutableListOf<String>()
        handleServiceTimeout(
            pause = { calls += "pause" },
            schedulePersistence = { calls += "persist" },
            notifyUser = { calls += "notify"; throw SecurityException("denied") },
            removeForeground = { calls += "remove" },
            releaseLock = { calls += "release" },
            stop = { calls += "stop" },
        )
        assertEquals(listOf("pause", "persist", "notify", "remove", "release", "stop"), calls)
    }

    @Test
    fun `service stays alive for either parsing or download work`() {
        assertFalse(DownloadService.shouldStayForeground(hasActiveWork = false, parsingActive = false))
        assertTrue(DownloadService.shouldStayForeground(hasActiveWork = true, parsingActive = false))
        assertTrue(DownloadService.shouldStayForeground(hasActiveWork = false, parsingActive = true))
        assertTrue(DownloadService.shouldStayForeground(hasActiveWork = true, parsingActive = true))
    }

    @Test
    fun `parse session tracker isolates concurrent sessions and preserves auto download`() {
        val tracker = ParseSessionTracker()
        assertEquals(ParsingState(active = true, autoDownload = false), tracker.begin("main", false))
        assertEquals(ParsingState(active = true, autoDownload = true), tracker.begin("share-1", true))
        // Starting a failing session and rolling it back must not stop other active sessions.
        tracker.begin("share-2", false)
        assertEquals(ParsingState(active = true, autoDownload = true), tracker.end("share-2"))
        // Ending the auto-download session leaves the preview session active without autoDownload.
        assertEquals(ParsingState(active = true, autoDownload = false), tracker.end("share-1"))
        assertEquals(ParsingState(active = false, autoDownload = false), tracker.end("main"))
    }
}
