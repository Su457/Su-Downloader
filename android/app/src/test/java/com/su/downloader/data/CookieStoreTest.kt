package com.su.downloader.data

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieStoreTest {
    private fun row(domain: String, name: String, expiry: String, value: String = "sample") =
        "$domain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value"

    @Test
    fun `site check counts only necessary groups and uses the longest lived alternative`() {
        val rows = listOf(
            row(".youtube.com", "LOGIN_INFO", "900000"),
            row(".youtube.com", "SAPISID", "998"),
            row("#HttpOnly_.youtube.com", "__Secure-3PAPISID", "1200"),
            row(".youtube.com", "unrelated", "1001"),
            row(".bilibili.com", "SESSDATA", "605800"),
            row(".x.com", "auth_token", "0"),
            row(".www.x.com", "ct0", "3000"),
            row(".douyin.com", "tracking", "0"),
            row(".example.net", "session", "999"),
        )
        val sites = CookieStore.inspectSites(rows, 1000).associateBy { it.name }
        assertEquals(6, sites.size)
        assertEquals("expiring", sites.getValue("YouTube").status)
        assertEquals(1200L, sites.getValue("YouTube").expiresAt)
        assertEquals("expiring", sites.getValue("Bilibili").status)
        assertEquals("incomplete", sites.getValue("X").status)
        assertEquals("incomplete", sites.getValue("抖音").status)
        assertEquals("missing", sites.getValue("小红书").status)
        assertEquals("expired", sites.getValue("example.net").status)
        assertFalse(sites.getValue("example.net").saved)
    }

    @Test
    fun `login polling requires site-specific nonempty session cookies`() {
        assertFalse(CookieStore.matchesLoginCookies("抖音", "ttwid=example; msToken=example; sessionid= "))
        assertTrue(CookieStore.matchesLoginCookies("抖音", "ttwid=example; sessionid=sample"))
        assertTrue(CookieStore.matchesLoginCookies("抖音", "sessionid_ss=sample"))
        assertFalse(CookieStore.matchesLoginCookies("小红书", "a1=example; webId=sample; web_session="))
        assertTrue(CookieStore.matchesLoginCookies("小红书", "web_session=sample"))
        assertFalse(CookieStore.matchesLoginCookies("example.net", "web_session=sample"))
        assertFalse(CookieStore.matchesLoginCookies("X", "auth_token=sample"))
        assertTrue(CookieStore.matchesLoginCookies("X", "auth_token=sample; ct0=sample"))
        assertFalse(CookieStore.matchesLoginCookies("YouTube", "SAPISID=sample"))
        assertTrue(CookieStore.matchesLoginCookies("YouTube", "__Secure-3PAPISID=sample; LOGIN_INFO=sample"))
        assertTrue(CookieStore.matchesLoginCookies("Bilibili", "SESSDATA=sample"))
    }

    @Test
    fun `douyin and xhs use session expiry and reject unrelated cookies before replacing a file`() {
        val rows = listOf(
            row(".douyin.com", "sessionid", "999"),
            row("#HttpOnly_.douyin.com", "sessionid_ss", "900000"),
            row(".douyin.com", "ttwid", "1100"),
            row("www.xiaohongshu.com", "web_session", "1300"),
            row(".xiaohongshu.com", "a1", "0"),
            row(".example.net", "tracking", "0"),
        )
        val sites = CookieStore.inspectSites(rows, 1000).associateBy { it.name }
        assertEquals("valid", sites.getValue("抖音").status)
        assertEquals(900000L, sites.getValue("抖音").expiresAt)
        assertEquals("expiring", sites.getValue("小红书").status)
        assertEquals(1300L, sites.getValue("小红书").expiresAt)
        assertEquals("unverified", sites.getValue("example.net").status)
        for ((site, domain, key) in listOf(
            Triple("抖音", "douyin.com", "sessionid"),
            Triple("小红书", "xiaohongshu.com", "web_session"),
        )) {
            assertFalse(CookieStore.canSaveSite(site, listOf(row(domain, "tracking", "0"))))
            assertFalse(CookieStore.canSaveSite(site, listOf(row(domain, key, "1"))))
            assertFalse(CookieStore.canSaveSite(site, listOf(row(domain, key, "0", ""))))
            assertFalse(CookieStore.canSaveSite(site, listOf(row("other.$domain", key, "0"))))
            assertTrue(CookieStore.canSaveSite(site, listOf(row("www.$domain", key, "0"))))
        }
    }

    @Test
    fun `session expiry is unknown while invalid and expired credentials are distinct`() {
        fun check(expiry: String, value: String = "sample") = CookieStore.inspectSites(
            listOf(row(".bilibili.com", "SESSDATA", expiry, value)), 1000,
        ).first { it.name == "Bilibili" }
        for (expiry in listOf("", "0")) {
            assertEquals("valid", check(expiry).status)
            assertEquals(null, check(expiry).expiresAt)
        }
        assertEquals("valid", check("605801").status)
        assertEquals("expired", check("1000").status)
        assertEquals("incomplete", check("invalid").status)
        assertEquals("incomplete", check("2000", "").status)
    }

    @Test
    fun `single site clearing groups X aliases without touching siblings or similar names`() {
        val x = listOf(row("#HttpOnly_.X.com", "auth_token", "0"), row("api.twitter.com", "ct0", "1"))
        val kept = listOf("# Netscape HTTP Cookie File", row("notx.com", "a", "0"),
            row("x.com.example.net", "b", "0"), row("a.example.net", "c", "0"),
            row("example.net", "d", "0"), row("www.youtube.com", "e", "0"))
        assertEquals(x to kept, CookieStore.partitionSite(x + kept, "X"))
        assertEquals(kept - kept[3], CookieStore.partitionSite(kept, "a.example.net").second)
        assertEquals(kept - kept[4], CookieStore.partitionSite(kept, "example.net").second)
        for (invalid in listOf("", "com", "unknown.local", "https://x.com")) {
            assertThrows(IllegalArgumentException::class.java) { CookieStore.partitionSite(x + kept, invalid) }
        }
    }

    @Test
    fun `expired and damaged cookies stay out of parser snapshots`() {
        val root = Files.createTempDirectory("su-cookie-filter").toFile()
        try {
            val source = root.resolve("cookies.txt")
            source.writeText(row(".x.com", "old", "1") + "\n" + row(".x.com", "broken", "bad") + "\n")
            assertEquals(null, CookieStore.createYtdlpSnapshot(source, root, "parse"))
            source.appendText(row(".bilibili.com", "SESSDATA", "0"))
            val snapshot = CookieStore.createYtdlpSnapshot(source, root, "parse")!!
            assertTrue(snapshot.readText().contains("SESSDATA"))
            assertFalse(snapshot.readText().contains("x.com"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `set cookie export preserves browser attributes`() {
        val line = CookieStore.parseSetCookieForExport(
            "ttwid=value; Domain=.douyin.com; Path=/; Max-Age=3600; Secure; HttpOnly",
            "www.douyin.com",
            nowSeconds = 1_000L,
        )
        assertEquals("#HttpOnly_.douyin.com\tTRUE\t/\tTRUE\t4600\tttwid\tvalue", line)
    }

    @Test
    fun `host only session cookie remains host only and unexpired`() {
        val line = CookieStore.parseSetCookieForExport(
            "sessionid=value; Path=/account",
            "www.douyin.com",
            nowSeconds = 1_000L,
        )
        assertEquals("www.douyin.com\tFALSE\t/account\tFALSE\t0\tsessionid\tvalue", line)
    }

    @Test
    fun `x auth cookie must domain-match api host`() {
        assertFalse(CookieStore.domainMatchesHost(".www.x.com", "api.x.com"))
        assertTrue(CookieStore.domainMatchesHost(".x.com", "api.x.com"))
        assertTrue(CookieStore.domainMatchesHost(".twitter.com", "api.twitter.com"))
    }

    @Test
    fun `legacy app x cookie is normalized to root domain`() {
        val source = ".www.x.com\tTRUE\t/\tTRUE\t9999999999\tauth_token\tsecret"
        val normalized = CookieStore.normalizedLegacyLine(source)
        assertTrue(normalized.startsWith(".x.com\tTRUE"))

        val httpOnly = "#HttpOnly_.www.x.com\tTRUE\t/\tTRUE\t9999999999\tauth_token\tsecret"
        assertTrue(CookieStore.normalizedLegacyLine(httpOnly).startsWith("#HttpOnly_.x.com\tTRUE"))
    }

    @Test
    fun `usable auth check rejects wrong domain and expired cookie`() {
        val file = Files.createTempFile("su-cookie-test", ".txt").toFile()
        try {
            file.writeText("# Netscape HTTP Cookie File\n.www.x.com\tTRUE\t/\tTRUE\t9999999999\tauth_token\tsecret\n")
            assertFalse(CookieStore.hasUsableCookie(file, "api.x.com", "auth_token"))

            file.writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\t1\tauth_token\tsecret\n")
            assertFalse(CookieStore.hasUsableCookie(file, "api.x.com", "auth_token"))

            file.writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\t9999999999\tauth_token\tsecret\n")
            assertTrue(CookieStore.hasUsableCookie(file, "api.x.com", "auth_token"))

            file.writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\t9999999999\tauth_token\t\n")
            assertFalse(CookieStore.hasUsableCookie(file, "api.x.com", "auth_token"))

            file.writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\tbroken\tauth_token\tsecret\n")
            assertFalse(CookieStore.hasUsableCookie(file, "api.x.com", "auth_token"))

            file.writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\t\tauth_token\tsecret\n")
            assertTrue(CookieStore.hasUsableCookie(file, "api.x.com", "auth_token"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `youtube accepts secure papisid alternative but still requires login info`() {
        val file = Files.createTempFile("su-youtube-cookie", ".txt").toFile()
        try {
            file.writeText(
                "# Netscape HTTP Cookie File\n" +
                    ".youtube.com\tTRUE\t/\tTRUE\t9999999999\tLOGIN_INFO\tlogin\n" +
                    ".youtube.com\tTRUE\t/\tTRUE\t9999999999\t__Secure-3PAPISID\tsecure-sid\n",
            )
            assertTrue(CookieStore.hasUsableYouTubeAuth(file))

            file.writeText(
                "# Netscape HTTP Cookie File\n" +
                    ".youtube.com\tTRUE\t/\tTRUE\t9999999999\tSAPISID\tsid-only\n",
            )
            assertFalse(CookieStore.hasUsableYouTubeAuth(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `yt dlp receives a private cookie snapshot`() {
        val root = Files.createTempDirectory("su-cookie-snapshot").toFile()
        val source = root.resolve("cookies.txt")
        try {
            source.writeText("# Netscape HTTP Cookie File\n.x.com\tTRUE\t/\tTRUE\t0\tauth_token\tsecret\n")
            val snapshot = CookieStore.createYtdlpSnapshot(source, root.resolve("work"), "test")!!
            assertNotEquals(source.absolutePath, snapshot.absolutePath)
            snapshot.writeText("changed by yt-dlp")
            assertTrue(source.readText().contains("auth_token\tsecret"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `invalid saved cookie file is reported instead of silently parsing anonymously`() {
        val root = Files.createTempDirectory("su-invalid-cookie").toFile()
        val source = root.resolve("cookies.txt")
        try {
            source.writeText("# Netscape HTTP Cookie File\n")
            assertThrows(IllegalStateException::class.java) {
                CookieStore.createYtdlpSnapshot(source, root.resolve("work"), "test")
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
