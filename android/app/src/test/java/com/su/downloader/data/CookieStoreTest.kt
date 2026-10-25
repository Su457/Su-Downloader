package com.su.downloader.data

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CookieStoreTest {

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
