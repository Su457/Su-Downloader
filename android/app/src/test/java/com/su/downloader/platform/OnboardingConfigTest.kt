package com.su.downloader.platform

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.markFirstDownload
import com.su.downloader.data.model.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingConfigTest {
    @Test fun freshInstallDefaultsMatchRecommendedBehavior() {
        val defaults = AppConfig()
        assertEquals(AppConfig.DOUYIN_PARSE_MODE_FAST, defaults.douyinParseMode)
        assertEquals("system", defaults.themeMode)
        assertFalse(defaults.autoUpdateYtdlp)
        val ui = defaults.toUi()
        assertEquals(AppConfig.DOUYIN_PARSE_MODE_FAST, ui["douyinParseMode"])
        assertEquals("system", ui["themeMode"])
        assertEquals(false, ui["autoUpdateYtdlp"])
    }

    @Test fun languageDefaultsToSystemAndAcceptsOnlySupportedStrings() {
        assertEquals("system", AppConfig().toUi()["appLanguage"])
        val prefs = mutablePreferencesOf()
        for (language in listOf("system", "zh", "en")) {
            updateSetting("appLanguage", language)(prefs)
            assertEquals(language, prefs[ConfigStore.Keys.appLanguage])
            assertEquals(language, AppConfig(appLanguage = language).toUi()["appLanguage"])
        }
        for (invalid in listOf(null, false, 1, "", "EN", "fr")) {
            assertThrows(IllegalArgumentException::class.java) {
                updateSetting("appLanguage", invalid)(prefs)
            }
            assertEquals("en", prefs[ConfigStore.Keys.appLanguage])
        }
    }

    @Test fun onlyFirstAdmissionOnFreshInstallEnablesTips() {
        val keys = ConfigStore.Keys
        val prefs = mutablePreferencesOf(keys.onboardingCompleted to false)
        markFirstDownload(prefs)
        assertEquals(true, prefs[keys.onboardingCompleted])
        assertEquals(true, prefs[keys.notificationTipPending])
        assertEquals(true, prefs[keys.completionTipPending])
        updateSetting("notificationTipPending", false)(prefs)
        updateSetting("completionTipPending", false)(prefs)
        markFirstDownload(prefs)
        assertEquals(false, prefs[keys.notificationTipPending])
        assertEquals(false, prefs[keys.completionTipPending])
        for (old in listOf(mutablePreferencesOf(), mutablePreferencesOf(keys.onboardingCompleted to true))) {
            markFirstDownload(old)
            assertFalse(old.contains(keys.notificationTipPending))
            assertFalse(old.contains(keys.completionTipPending))
        }
    }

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
