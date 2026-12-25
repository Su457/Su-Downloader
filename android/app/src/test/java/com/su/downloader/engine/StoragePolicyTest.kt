package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.TaskStatus
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class StoragePolicyTest {
    private fun path(name: String, kind: MediaKind = MediaKind.VIDEO, files: List<String> = listOf(name),
                     site: String = "", folder: String = "", download: DownloadType = DownloadType.VIDEO) =
        StoragePolicy.relativePath(StoragePolicy.type(name, download), StoragePolicy.mixed(kind, files), site, folder)

    @Test fun explicitModeTakesPrecedenceAndOnlyExplicitLegacyOptOutStaysPrivate() {
        assertEquals("public", AppConfig().storageMode)
        assertEquals("public", AppConfig.resolveStorageMode(null, null))
        assertEquals("public", AppConfig.resolveStorageMode(null, true))
        assertEquals("private", AppConfig.resolveStorageMode(null, false))
        assertEquals("private", AppConfig.resolveStorageMode("private", true))
        assertEquals("custom", AppConfig.resolveStorageMode("custom", false))
        assertEquals("public", AppConfig.resolveStorageMode("public", false))
    }

    @Test fun mixedCollectionsUseOneDcimDirectoryEvenForPartialResults() {
        for (kind in listOf(MediaKind.LIVE_PHOTO, MediaKind.MIXED_GALLERY, MediaKind.MIXED_MEDIA)) {
            for (name in listOf("01.jpg", "01.mp4", "02.gif")) {
                assertEquals("DCIM/Su Downloader", path(name, kind))
            }
        }
        for (files in listOf(listOf("01.jpg", "01.mp4"), listOf("01.webp", "02.mov"), listOf("01_MP.jpg"))) {
            for (name in files) {
                assertEquals("DCIM/Su Downloader/抖音/旅行", path(name, MediaKind.GALLERY, files, "抖音", "旅行"))
            }
        }
    }

    @Test fun pureCollectionsAndSinglesUseTypedRoots() {
        for (name in listOf("x.mp4", "x.mkv", "x.webm", "x.MOV")) {
            assertEquals("Movies/Su Downloader", path(name))
            assertEquals("Movies/Su Downloader/Twitter/set", path(name, MediaKind.MULTI_VIDEO,
                listOf("1.mp4", "2.mp4"), "Twitter", "set"))
        }
        for (name in listOf("x.jpg", "x.jpeg", "x.PNG", "x.webp", "x.heic", "x.gif")) {
            assertEquals("Pictures/Su Downloader", path(name, MediaKind.GALLERY))
        }
        assertEquals("Pictures/Su Downloader", path("a.gif", MediaKind.ANIMATED_GIF))
        for (ext in listOf("mp3", "flac", "m4a", "opus", "wav", "ogg", "aac")) {
            assertEquals("Music/Su Downloader/YouTube", path("track.$ext", site = "YouTube", folder = "ignored"))
        }
        for (type in listOf(DownloadType.AUDIO, DownloadType.MP3)) {
            assertEquals("Music/Su Downloader", path("track.webm", download = type))
        }
        for (ext in listOf("srt", "VTT", "ass", "lrc", "xyz")) {
            assertEquals("Download/Su Downloader/Bilibili",
                path("track.zh.$ext", MediaKind.MIXED_MEDIA, site = "Bilibili", folder = "ignored"))
        }
    }

    @Test fun pairSharesFirstAvailableStemAcrossBothCollections() {
        val exts = listOf("jpg", "mp4")
        fun allocate(vararg occupied: String) = StoragePolicy.freeStem("01", exts) { it in occupied }
        assertEquals("01", allocate())
        assertEquals("01(1)", allocate("01.mp4"))
        assertEquals("01(1)", allocate("01.jpg"))
        assertEquals("01(3)", allocate("01.jpg", "01.mp4", "01(1).mp4", "01(2).jpg"))
        val used = mutableSetOf("01.mp4")
        repeat(10) { i ->
            val stem = StoragePolicy.freeStem("01", exts, taken = used::contains)
            assertEquals("01(${i + 1})", stem)
            for (extension in exts) assertTrue(used.add("$stem.$extension"))
        }
        assertEquals("01(1)_MP", StoragePolicy.freeStem("01_MP", listOf("jpg")) { it == "01_MP.jpg" })
    }

    @Test fun cleanupPreservesAllQueueIdsAndNeverCountsStagedFilesAsDownloads() {
        val root = Files.createTempDirectory("su-storage-test").toFile()
        try {
            val queue = listOf(TaskStatus.DOWNLOADING, TaskStatus.PAUSED, TaskStatus.QUEUED, TaskStatus.FAILED)
                .map { DownloadTask(taskId = it, url = "u", title = "t", filename = "f", outputDir = "d", status = it) }
            val protected = queue.mapTo(hashSetOf()) { it.taskId }
            val temps = listOf(".staging", ".su-downloader", "Download/Su Downloader/抖音/.su-downloader")
            for (dir in temps) {
                for (id in protected + "gone") {
                    val folder = root.resolve("$dir/$id").apply { mkdirs() }
                    folder.resolve("movie.mp4.part").writeBytes(ByteArray(11))
                    folder.resolve("01.jpg").writeBytes(ByteArray(17))
                }
            }
            val thumb = root.resolve("cache/flutter-thumbnails").apply { mkdirs() }
            thumb.resolve("cover.tmp").writeBytes(ByteArray(5))
            val saved = root.resolve("movie.mp4").apply { writeText("saved") }
            val partial = root.resolve("movie.mp4.part").apply { writeText("partial") }
            assertEquals(listOf(saved), PrivateFiles.media(root).toList())
            assertEquals(89L, PrivateFiles.clean(root, thumb, protected))
            assertFalse(thumb.exists())
            for (dir in temps) {
                assertFalse(root.resolve("$dir/gone").exists())
                for (id in protected) assertEquals(28L, PrivateFiles.size(root.resolve("$dir/$id")))
            }
            assertEquals("saved", saved.readText())
            assertEquals("partial", partial.readText())
            assertEquals(0L, PrivateFiles.clean(root, thumb, protected))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun safeFilenameBoundsMultibyteUtf8WithoutSplittingEmoji() {
        val longChinese = "数字资产长期版测试标题".repeat(25)
        val safeCn = com.su.downloader.data.model.Formatter.safeFilename(longChinese)
        assertTrue(safeCn.toByteArray(Charsets.UTF_8).size <= 180)
        assertTrue(safeCn.isNotBlank())

        val emojiTitle = "😀".repeat(60)
        val safeEmoji = com.su.downloader.data.model.Formatter.safeFilename(emojiTitle)
        assertTrue(safeEmoji.toByteArray(Charsets.UTF_8).size <= 180)
        assertEquals(0, safeEmoji.length % 2)
        assertFalse(safeEmoji.any { Character.isHighSurrogate(it) && safeEmoji.indexOf(it) == safeEmoji.lastIndex })
    }
}
