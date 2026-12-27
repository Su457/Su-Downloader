package com.su.downloader.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageMigrationTest {
    private val release = "com.su.downloader"
    private val preview = "com.su.downloader.preview"
    private val both = mapOf(release to "2.0.0", preview to "1.6.3")

    @Test fun releaseDetectsPreview() {
        val info = checkNotNull(detectSiblingEdition(release, both))
        assertTrue(info.isPreviewToRelease)
        assertEquals(preview, info.siblingPackage)
        assertEquals("Su Downloader 预览版", info.siblingLabel)
        assertEquals("1.6.3", info.versionName)
        assertTrue(info.guidance.contains("设置 → 隐私与备份"))
    }

    @Test fun previewDetectsRelease() {
        val info = checkNotNull(detectSiblingEdition(preview, both))
        assertFalse(info.isPreviewToRelease)
        assertEquals(release, info.siblingPackage)
        assertEquals("Su Downloader 旧版 / 正式版", info.siblingLabel)
        assertEquals("2.0.0", info.versionName)
        assertTrue(info.guidance.contains("备份与恢复"))
    }

    @Test fun debugIgnoresBothEditions() {
        assertNull(detectSiblingEdition("com.su.downloader.debug", both))
    }

    @Test fun absentSiblingDoesNotTriggerMigration() {
        assertNull(detectSiblingEdition(release, mapOf(release to "2.0.0")))
        assertNull(detectSiblingEdition(preview, emptyMap()))
    }

    @Test fun unknownVersionStillCountsAsInstalled() {
        assertEquals("", detectSiblingEdition(release, mapOf(preview to ""))?.versionName)
    }
}
