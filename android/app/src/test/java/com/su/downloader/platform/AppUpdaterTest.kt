package com.su.downloader.platform

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.su.downloader.data.ConfigStore
import org.junit.Assert.*
import org.junit.Test

class AppUpdaterTest {
    private val hash = "abcdef12".repeat(8)
    private val other = "0".repeat(64)
    private val repo = "https://github.com/Su457/Su-Downloader"
    private val apk = """{"name":"app.apk","browser_download_url":"$repo/releases/download/v2/app.apk"}"""

    @Test fun semverOrdersNumericComponentsAndPrereleases() {
        val versions = listOf(
            "1.7.9", "v1.8.0-beta.2", "1.8.0-beta.10", "1.8.0-rc.1", "V1.8.0",
            "1.8.1", "1.9.0", "1.9.9", "1.10.0", "2.0.0",
        )
        for ((a, b) in versions.zipWithNext()) {
            assertTrue(compareAppVersions(a, b) < 0)
            assertTrue(compareAppVersions(b, a) > 0)
        }
        assertEquals(0, compareAppVersions("v1.6.3", "1.6.3+12"))
    }

    @Test fun channelAndVersionSelectHighestEligibleRelease() {
        val releases = """[
            {"tag_name":"3.0.0","draft":true,"assets":[$apk]},
            {"tag_name":"1.8.0-beta.1","prerelease":true,"assets":[$apk]},
            {"tag_name":"nightly","assets":[$apk]},
            {"tag_name":"v1.7.0","assets":[$apk]},
            {"tag_name":"1.6.0","assets":[$apk]}
        ]"""
        val stable = requireNotNull(selectAppRelease(releases, "1.7.0", "stable"))
        assertEquals("1.7.0", stable.version)
        assertFalse(stable.hasUpdate)
        assertFalse(requireNotNull(selectAppRelease(releases, "2.0.0", "stable")).hasUpdate)
        val beta = requireNotNull(selectAppRelease(releases, "1.7.0", "prerelease"))
        assertEquals("1.8.0-beta.1", beta.version)
        assertTrue(beta.hasUpdate)
        assertNull(selectAppRelease("""[{"tag_name":"2.0.0","prerelease":true,"assets":[$apk]}]""", "1.0.0", "stable"))
    }

    @Test fun prefersDeviceAbiAndAssetDigestOverReleaseText() {
        val releases = """[{"tag_name":"2.0.0","body":"SHA-256: $other","assets":[
            {"name":"app-x86_64.apk","browser_download_url":"$repo/x86.apk"},
            {"name":"app-universal.apk","browser_download_url":"$repo/all.apk"},
            {"name":"app-arm64-v8a.APK","size":123,"digest":"sha256:$hash",
             "browser_download_url":"https://release-assets.githubusercontent.com/arm.apk"}
        ]}]"""
        val selected = requireNotNull(selectAppRelease(releases, "1.6.3", "stable"))
        assertEquals("app-arm64-v8a.APK", selected.assetName)
        assertEquals(123L, selected.assetSize)
        assertEquals(hash, selected.expectedSha256)
        assertEquals("app-universal.apk", selectAppRelease(releases, "1.6.3", "stable", "armeabi-v7a")?.assetName)
    }

    @Test fun readsFilenameAndLabelledChecksumsOrCompanion() {
        fun parse(body: String) = requireNotNull(selectAppRelease(
            """[{"tag_name":"2.0.0","body":"$body","assets":[$apk,
                {"name":"checksums.txt","browser_download_url":"$repo/checksums.txt"}
            ]}]""", "1.0.0", "stable",
        ))
        assertEquals(hash, parse("""$other  other-app.apk\n$hash  *app.apk""").expectedSha256)
        assertEquals(hash, parse("app.apk: $hash").expectedSha256)
        assertEquals(hash, parse("SHA-256： $hash").expectedSha256)
        assertNull(parse("$other  other-app.apk").expectedSha256)
        assertEquals("$repo/checksums.txt", parse("").checksumUrl)
        assertEquals(hash, checksumFor(hash, "app.apk", allowBare = true))
        assertNull(checksumFor("$hash  other.apk", "app.apk", allowBare = true))
    }

    @Test fun recognizesStandardSha256SumsManifests() {
        val apkName = "SuDownloader-v2.0.0.apk"
        for (manifest in listOf("SHA256SUMS.txt", "SHA256SUMS")) {
            val manifestUrl = "$repo/releases/download/v2.0.0/$manifest"
            val releases = """[{"tag_name":"2.0.0","body":"","assets":[
                {"name":"$apkName","browser_download_url":"$repo/releases/download/v2.0.0/$apkName"},
                {"name":"$manifest","browser_download_url":"$manifestUrl"}
            ]}]"""
            val selected = requireNotNull(selectAppRelease(releases, "1.6.3", "stable"))
            assertNull(selected.expectedSha256)
            assertEquals(manifestUrl, selected.checksumUrl)
            assertEquals(hash, checksumFor("$hash  $apkName\n", apkName, allowBare = true))
        }
    }

    @Test fun rejectsUntrustedAssetsAndProjectLookalikes() {
        for (url in listOf("http://github.com", "https://github.com.evil.test", "https://github.com@evil.test")) {
            val releases = """[{"tag_name":"2.0.0","assets":[${apk.replace(repo, url)}]}]"""
            assertNull(selectAppRelease(releases, "1.0.0", "stable"))
        }
        assertTrue(isProjectUrl("$repo/issues"))
        assertFalse(isProjectUrl("$repo-other"))
        assertFalse(isProjectUrl("$repo/../other"))
        assertFalse(isProjectUrl("$repo/%2e%2e/other"))
    }

    @Test fun requiresExactPackageAndCurrentSignerSet() {
        fun verify(name: String?, vararg certs: String) =
            verifyApkIdentity(name, certs.toSet(), "com.su.downloader.preview", setOf(hash))
        val name = "com.su.downloader.preview"
        assertNull(verify(name, hash))
        assertNotNull(verify(null, hash))
        assertNotNull(verify(" ", hash))
        assertNotNull(verify(name))
        assertNotNull(verify("com.su.downloader.debug", hash))
        assertNotNull(verify(name, other))
        assertNotNull(verify(name, hash, other))
    }

    @Test fun verifiesPublishedDigestCaseInsensitively() {
        assertTrue(verifySha256(hash, hash.uppercase()))
        assertTrue(verifySha256(hash, null))
        assertFalse(verifySha256(other, hash))
        assertFalse(verifySha256(hash, ""))
    }

    @Test fun updateChannelIsValidatedBeforeSaving() {
        val prefs = mutablePreferencesOf()
        updateSetting("updateChannel", "prerelease")(prefs)
        assertEquals("prerelease", prefs[ConfigStore.Keys.updateChannel])
        assertThrows(IllegalArgumentException::class.java) { updateSetting("updateChannel", "nightly")(prefs) }
        assertEquals("prerelease", prefs[ConfigStore.Keys.updateChannel])
    }
}
