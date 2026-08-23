package com.su.downloader.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadServiceTest {

    @Test
    fun `service stays alive for either parsing or download work`() {
        assertFalse(DownloadService.shouldStayForeground(hasActiveWork = false, parsingActive = false))
        assertTrue(DownloadService.shouldStayForeground(hasActiveWork = true, parsingActive = false))
        assertTrue(DownloadService.shouldStayForeground(hasActiveWork = false, parsingActive = true))
        assertTrue(DownloadService.shouldStayForeground(hasActiveWork = true, parsingActive = true))
    }
}
