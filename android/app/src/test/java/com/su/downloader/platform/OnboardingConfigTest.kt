package com.su.downloader.platform

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.model.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingConfigTest {
    @Test fun onlyLegacyPreferencesImplyCompletionWhenFlagIsAbsent() {
        assertFalse(AppConfig.resolveOnboardingCompleted(null, hasAnyExistingPrefs = false))
        assertTrue(AppConfig.resolveOnboardingCompleted(null, hasAnyExistingPrefs = true))
        assertFalse(AppConfig.resolveOnboardingCompleted(false, hasAnyExistingPrefs = true))
        assertTrue(AppConfig.resolveOnboardingCompleted(true, hasAnyExistingPrefs = false))
    }

    @Test fun onboardingSettingAcceptsOnlyBooleansAndRoundTripsToUi() {
        val prefs = mutablePreferencesOf()
        for (value in listOf(true, false)) {
            updateSetting("onboardingCompleted", value)(prefs)
            val saved = requireNotNull(prefs[ConfigStore.Keys.onboardingCompleted])
            assertEquals(value, saved)
            assertEquals(value, AppConfig(onboardingCompleted = saved).toUi()["onboardingCompleted"])
        }
        for (invalid in listOf(null, 1, "true")) {
            assertThrows(IllegalArgumentException::class.java) {
                updateSetting("onboardingCompleted", invalid)(prefs)
            }
        }
    }
}
