package com.su.downloader.platform

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.su.downloader.BuildConfig
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.HistoryRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManagerTest {
    private val source = "com.su.downloader.preview"
    private val time = "2026-12-25 14:00:00"
    private val row = HistoryRecord(
        id = 0L, taskId = "a", title = "视频", url = "https://example.org/video",
        savePath = "/downloads/video.mp4", fileSize = 12345678901L, downloadTime = time,
        status = "completed", site = "Other", thumbnail = "https://example.org/cover.jpg",
        optionsJson = """{"quality":"720"}""", error = "", mediaId = "video",
        outputFiles = listOf("/downloads/video.mp4", "/downloads/video.srt"),
    )

    @Test fun languageSurvivesBackupAndInvalidLanguageDoesNotReplaceIt() {
        val prefs = mutablePreferencesOf()
        for (language in listOf("system", "zh", "en")) {
            val config = AppConfig(appLanguage = language)
            val backup = BackupManager.parse(BackupManager.serialize(config, emptyList(), source, time))
            assertEquals(language, backup.settings.getString("appLanguage"))
            BackupManager.applySettings(backup.settings, prefs)
            assertEquals(language, prefs[ConfigStore.Keys.appLanguage])
        }
        assertEquals(0, BackupManager.applySettings(JSONObject().put("appLanguage", "fr"), prefs))
        assertEquals("en", prefs[ConfigStore.Keys.appLanguage])
    }

    @Test fun exportUsesPortableSettingsAndOmitsCredentialsAndDeviceGrants() {
        val config = AppConfig(
            proxyEnabled = true, proxyUrl = "http://alice:secret@127.0.0.1:7890",
            storageMode = "custom", customTreeUri = "content://device-only/tree/test",
            ytDlpArgs = "--add-header 'Cookie: sessionid=secret'", onboardingCompleted = true,
        )
        val history = row.copy(
            optionsJson = """{"quality":"720","cookies":"secret","output_folder_uri":"content://device-only"}""",
            error = "Cookie: sessionid=secret", url = "https://alice:secret@example.org/video?token=secret",
        )
        val text = BackupManager.serialize(config, listOf(history), source, time)
        val root = JSONObject(text)
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals(BuildConfig.VERSION_NAME, root.getString("appVersion"))
        assertEquals(source, root.getString("packageName"))
        assertEquals(time, root.getString("exportedAt"))
        val settings = root.getJSONObject("settings")
        assertEquals("http://127.0.0.1:7890", settings.getString("proxyUrl"))
        assertTrue(settings.getBoolean("proxyEnabled"))
        assertEquals("public", settings.getString("storageMode"))
        assertFalse(settings.has("customTreeUri"))
        assertTrue(BackupManager.parse(text).reselectFolder)
        assertFalse(settings.has("notificationTipPending"))
        assertFalse(settings.has("completionTipPending"))
        assertFalse(settings.has("migrationTipDismissed"))
        assertFalse(settings.has("onboardingCompleted"))
        for (privateValue in listOf("cookie", "alice", "secret", "device-only", "sessionid")) {
            assertFalse(text.contains(privateValue, ignoreCase = true))
        }
        assertEquals(row, BackupManager.parse(text).history.single())
        assertEquals("example.org:1234", sanitizeProxyUrlForBackup("user:pass@example.org:1234"))
        assertEquals("127.0.0.1:7890", sanitizeProxyUrlForBackup("127.0.0.1:7890"))
    }

    @Test fun fullHistoryRoundTripsAndMergeNeverOverwritesExistingOrEarlierRows() {
        val rows = List(501) { row.copy(taskId = "id-$it") }
        val config = AppConfig(ytDlpArgs = "--no-playlist", updateChannel = "prerelease")
        val backup = BackupManager.parse(BackupManager.serialize(config, rows, source, time))
        assertEquals(source, backup.sourcePackage)
        assertEquals(rows, backup.history)
        assertEquals("--no-playlist", backup.settings.getString("ytDlpArgs"))
        assertEquals("prerelease", backup.settings.getString("updateChannel"))
        val ids = mutableSetOf("id-0")
        val inserted = mutableListOf<HistoryRecord>()
        val incoming = backup.history + rows.last().copy(title = "duplicate")
        assertEquals(500 to 2, HistoryDb.mergeRecords(ids, incoming) { inserted.add(it) })
        assertEquals(rows.drop(1), inserted)
        assertEquals(0 to 501, HistoryDb.mergeRecords(ids, rows) { error("duplicate insert") })
    }

    @Test fun invalidOrUnknownPreferencesDoNotReplaceLocalValues() {
        val prefs = mutablePreferencesOf(ConfigStore.Keys.maxConcurrent to 3)
        val settings = JSONObject(
            """{"maxConcurrent":42,"themeColors":"bad","storageMode":"custom","customTreeUri":"content://tree",
                "proxyUrl":"alice:secret@localhost:7890","saveHistory":false,"themeSeed":4294967295,
                "retries":1.5,"onboardingCompleted":true,"futureKey":true,"themeMode":"unknown"}"""
        )
        assertEquals(4, BackupManager.applySettings(settings, prefs))
        assertEquals(3, prefs[ConfigStore.Keys.maxConcurrent])
        assertEquals("public", prefs[ConfigStore.Keys.storageMode])
        assertEquals("localhost:7890", prefs[ConfigStore.Keys.proxyUrl])
        assertEquals(false, prefs[ConfigStore.Keys.saveHistory])
        assertEquals(-1, prefs[ConfigStore.Keys.themeSeed])
        assertFalse(prefs.contains(ConfigStore.Keys.customTreeUri))
        assertFalse(prefs.contains(ConfigStore.Keys.onboardingCompleted))
    }

    @Test fun rejectsMalformedUnsupportedAndOversizedFilesBeforeRestore() {
        for (bad in listOf(
            "{", "[]", """{"schemaVersion":1,"history":{}}""",
            """{"schemaVersion":2,"settings":{},"history":[]}""",
            """{"schemaVersion":"1","settings":{},"history":[]}""",
            """{"schemaVersion":1,"settings":{},"history":[]} trailing""",
        )) {
            val failure = assertThrows(IllegalArgumentException::class.java) { BackupManager.parse(bad) }
            assertTrue(failure.message.orEmpty().contains("备份"))
        }
        assertEquals("123", BackupManager.readLimited("123".byteInputStream(), 3))
        assertThrows(IllegalArgumentException::class.java) {
            BackupManager.readLimited("1234".byteInputStream(), 3)
        }
    }
}
