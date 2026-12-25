package com.su.downloader.data

import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EncryptedCookieStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = CookieCipher { key }
    private val x = ".x.com\tTRUE\t/\tTRUE\t0\tauth_token\tfixture-secret"
    private val bili = "#HttpOnly_.bilibili.com\tTRUE\t/\tTRUE\t0\tSESSDATA\tfixture-bili"

    @Test
    fun authenticatedRoundTripUsesFreshIvAndRejectsTampering() {
        val plain = x.toByteArray()
        val first = cipher.encrypt(plain)
        val second = cipher.encrypt(plain)
        assertTrue(CookieCipher.hasHeader(first))
        assertEquals(5 + 12 + plain.size + 16, first.size)
        assertFalse(first.contentEquals(second))
        assertArrayEquals(plain, cipher.decrypt(first))
        first[first.lastIndex] = (first.last().toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { cipher.decrypt(first) }
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt(plain) }
    }

    @Test
    fun migrationMergesBothDirectoriesAndClearingRespectsScope() {
        val old = temp.newFolder("files", "cookies")
        val dir = temp.newFolder("no_backup", "cookies")
        val target = dir.resolve("cookies.enc")
        val snapshots = temp.root.resolve("cache/yt-cookie-snapshots")
        val expired = ".example.org\tTRUE\t/\tTRUE\t1\tstale\told"
        old.resolve("cookies.txt").writeText("# Netscape HTTP Cookie File\n$x\n")
        old.resolve("bili.cookies.txt").writeText(bili)
        dir.resolve("custom.cookies.txt").writeText(expired)
        val backup = old.resolve("saved.cookies.txt.bak")
        val restored = ".example.net\tTRUE\t/\tTRUE\t0\tsession\tfixture-net"
        backup.writeText(restored)

        CookieStore.migrateLegacy(target, old, cipher)
        assertTrue(old.listFiles()!!.isEmpty())
        assertEquals(listOf(target), dir.listFiles()!!.toList())
        val encrypted = target.readBytes()
        assertTrue(CookieCipher.hasHeader(encrypted))
        assertFalse(encrypted.toString(Charsets.UTF_8).contains("fixture"))
        assertEquals(setOf(x, bili, expired, restored), CookieStore.readLinesOrThrow(target, cipher).drop(1).toSet())
        CookieStore.migrateLegacy(target, old, cipher)
        assertArrayEquals(encrypted, target.readBytes())

        val snapshot = CookieStore.createYtdlpSnapshot(target, snapshots, "parse", cipher)!!
        assertEquals(snapshots, snapshot.parentFile)
        assertEquals(setOf(x, bili, restored), snapshot.readLines().drop(1).toSet())
        snapshot.writeText("parser update")
        assertArrayEquals(encrypted, target.readBytes())

        val removed = CookieStore.clearFiles(target, old, snapshots, "X", cipher)
        assertEquals(listOf(WebCookieKey("x.com", "/", "auth_token")), removed)
        assertEquals(setOf(bili, expired, restored), CookieStore.readLinesOrThrow(target, cipher).drop(1).toSet())
        old.resolve("cookies.txt").writeText(x)
        old.resolve("cookies.txt.bak").writeText(x)
        dir.resolve("cookies.enc.new").writeText("interrupted")
        CookieStore.clearFiles(target, old, snapshots, null, CookieCipher { error("key unavailable") })
        assertTrue(old.listFiles()!!.isEmpty())
        assertTrue(dir.listFiles()!!.isEmpty())
        assertFalse(snapshots.exists())
    }

    @Test
    fun failedEncryptionPreservesLegacyAndDamagedCiphertextNeverFallsBackToText() {
        val old = temp.newFolder("old")
        val target = temp.newFolder("private").resolve("cookies.enc")
        val source = old.resolve("cookies.txt")
        source.writeText(x)
        assertThrows(IllegalStateException::class.java) {
            CookieStore.migrateLegacy(target, old, CookieCipher { error("unavailable") })
        }
        assertEquals(x, source.readText())
        assertFalse(target.exists())
        target.writeText(bili)
        assertThrows(IllegalArgumentException::class.java) { CookieStore.migrateLegacy(target, old, cipher) }
        assertEquals(x, source.readText())
        assertEquals(bili, target.readText())
    }
}
