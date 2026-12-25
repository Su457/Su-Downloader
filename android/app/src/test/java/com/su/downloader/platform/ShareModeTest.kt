package com.su.downloader.platform

import com.su.downloader.data.model.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareModeTest {
    @Test fun settingsDefaultToSheetAndAcceptOnlyKnownModes() {
        assertEquals("sheet", AppConfig().shareMode)
        for (mode in listOf("sheet", "preview", "quick")) {
            assertEquals(mode, validatedShareMode(mode))
            assertEquals(mode, AppConfig(shareMode = mode).toUi()["shareMode"])
        }
        for (invalid in listOf(null, true, 1, "", "QUICK", "unknown")) {
            assertThrows(IllegalArgumentException::class.java) { validatedShareMode(invalid) }
        }
    }

    @Test fun quickRequiresOneUnacceptedLinkAndWriteAccessOnlyForLegacyPublicStorage() {
        val quick = AppConfig(shareMode = "quick")
        val one = listOf("https://b23.tv/one")
        fun eligible(
            config: AppConfig = quick,
            urls: List<String> = one,
            accepted: Boolean = false,
            sdk: Int = 29,
            granted: Boolean = false,
        ) = shouldAutoDownloadShare(config, urls, accepted, sdk, granted)

        assertTrue(eligible())
        assertFalse(eligible(AppConfig()))
        assertFalse(eligible(quick.copy(shareMode = "preview")))
        assertFalse(eligible(urls = emptyList()))
        assertFalse(eligible(urls = one + "https://youtu.be/two"))
        assertFalse(eligible(accepted = true))
        assertFalse(eligible(sdk = 28))
        assertTrue(eligible(sdk = 28, granted = true))
        assertTrue(eligible(quick.copy(storageMode = "private"), sdk = 28))
        assertTrue(eligible(quick.copy(storageMode = "custom"), sdk = 28))
    }
}
