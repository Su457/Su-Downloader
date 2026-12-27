package com.su.downloader.engine

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.model.AppConfig
import com.su.downloader.platform.BackupManager
import com.su.downloader.platform.RomKeepAlive
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {
    private val defaults = AppConfig()
    private val wifi = NetworkState()
    private val cellular = NetworkState(wifi = false, metered = true)
    private val offline = cellular.copy(connected = false)
    private val mb = 1024L * 1024L

    @Test fun wifiOnlyUsesTransportRegardlessOfMetering() {
        assertFalse(defaults.wifiOnly)
        assertTrue(defaults.autoResumeOnNetwork)
        assertEquals(100, defaults.mobileDataWarnMb)
        for (only in listOf(false, true)) {
            val config = defaults.copy(wifiOnly = only)
            assertTrue(NetworkPolicy.canDownload(config, wifi))
            assertTrue(NetworkPolicy.canDownload(config, wifi.copy(metered = true)))
            assertEquals("", NetworkPolicy.blockReason(config, wifi.copy(metered = true)))
            assertEquals("", NetworkPolicy.blockReason(config, wifi))
            assertFalse(NetworkPolicy.canDownload(config, offline))
            assertEquals("无网络连接，等待恢复", NetworkPolicy.blockReason(config, offline))
            for (state in listOf(cellular, cellular.copy(metered = false))) {
                assertEquals(!only, NetworkPolicy.canDownload(config, state))
                assertEquals(if (only) "等待 Wi-Fi 连接" else "", NetworkPolicy.blockReason(config, state))
            }
        }
    }

    @Test fun warningIncludesTheExactThresholdAndUsesLongArithmetic() {
        for (threshold in listOf(50, 100, 200, 500, 10240)) {
            val config = defaults.copy(mobileDataWarnMb = threshold)
            val size = threshold * mb
            assertFalse(NetworkPolicy.shouldWarnMobileData(config, cellular, size - 1))
            assertTrue(NetworkPolicy.shouldWarnMobileData(config, cellular, size))
            assertTrue(NetworkPolicy.shouldWarnMobileData(config, cellular, size + 1))
            assertFalse(NetworkPolicy.shouldWarnMobileData(config, offline, size))
            assertFalse(NetworkPolicy.shouldWarnMobileData(config, wifi, size))
            assertFalse(NetworkPolicy.shouldWarnMobileData(config.copy(wifiOnly = true), cellular, size))
        }
        assertFalse(NetworkPolicy.shouldWarnMobileData(defaults, cellular, -1))
        assertFalse(NetworkPolicy.shouldWarnMobileData(defaults.copy(mobileDataWarnMb = 0), cellular, Long.MAX_VALUE))
    }

    @Test fun backupRoundTripRejectsInvalidNetworkSettings() {
        val prefs = mutablePreferencesOf()
        val config = defaults.copy(wifiOnly = true, mobileDataWarnMb = 200, autoResumeOnNetwork = false)
        val backup = BackupManager.serialize(config, emptyList(), "test", "2026-12-25")
        BackupManager.applySettings(BackupManager.parse(backup).settings, prefs)
        assertEquals(true, prefs[ConfigStore.Keys.wifiOnly])
        assertEquals(200, prefs[ConfigStore.Keys.mobileDataWarnMb])
        assertEquals(false, prefs[ConfigStore.Keys.autoResumeOnNetwork])
        for (value in listOf(-1, 10241, 3.5, "100")) {
            val bad = JSONObject().put("wifiOnly", 0).put("autoResumeOnNetwork", "true")
                .put("mobileDataWarnMb", value)
            assertEquals(0, BackupManager.applySettings(bad, prefs))
        }
        for (value in listOf(0, 10240)) {
            assertEquals(1, BackupManager.applySettings(JSONObject().put("mobileDataWarnMb", value), prefs))
            assertEquals(value, prefs[ConfigStore.Keys.mobileDataWarnMb])
        }
    }

    @Test fun guidesRecognizeEitherManufacturerOrBrand() {
        val families = mapOf(
            "vivo" to listOf("vivo", "iQOO"),
            "xiaomi" to listOf("Xiaomi", "Redmi", "POCO"),
            "oppo" to listOf("OPPO", "OnePlus", "realme"),
            "huawei" to listOf("Huawei", "Honor"),
            "samsung" to listOf("Samsung"),
            "generic" to listOf("Google", "unknown", ""),
        )
        for ((family, brands) in families) for (brand in brands) {
            val guide = RomKeepAlive.detectRomGuide(brand)
            assertEquals(brand, family, guide.vendorKey)
            assertEquals(guide, RomKeepAlive.detectRomGuide("Other", " $brand "))
            assertTrue(guide.steps.size >= 2)
            assertTrue(guide.vendorTitle.isNotBlank() && guide.note.isNotBlank())
        }
    }
}
