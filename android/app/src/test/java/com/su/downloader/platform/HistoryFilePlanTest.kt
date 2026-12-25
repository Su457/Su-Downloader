package com.su.downloader.platform

import com.su.downloader.data.model.HistoryRecord
import com.su.downloader.data.model.TaskStatus
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryFilePlanTest {
    @get:Rule val temp = TemporaryFolder()

    private fun record(path: File, refs: List<String> = emptyList()) = HistoryRecord(
        id = 1L, taskId = "test", title = "album", url = "https://example.org", savePath = path.absolutePath,
        fileSize = 0L, downloadTime = "", status = TaskStatus.COMPLETED, site = "Douyin", thumbnail = "",
        optionsJson = """{"media_kind":"GALLERY"}""", error = "", outputFiles = refs,
    )

    private fun File.create(name: String) = resolve(name).apply { writeText(name) }

    private fun delete(record: HistoryRecord) {
        historyFilePlan(record).delete { error("Unexpected URI: $it") }
    }

    @Test fun manifestPreservesUnlistedFilesEvenWithGeneratedNames() {
        val dir = temp.newFolder("gallery")
        val owned = listOf(dir.create("01.jpg"), dir.create("video (1).mp4")).map { it.path }
        val personal = listOf(dir.create("notes.txt"), dir.create("personal_photo.jpg"), dir.create("02.jpg"))
        val row = record(dir, owned + owned.first() + dir.resolve("gone.jpg").path)
        assertEquals(owned, row.toUi()["associatedFiles"])
        delete(row)
        assertTrue(dir.isDirectory)
        assertTrue(owned.none { File(it).exists() })
        personal.forEach { assertEquals(it.name, it.readText()) }
        assertEquals(false, row.toUi()["fileExists"])
    }

    @Test fun legacyOnlyDeletesDirectChildrenWithGeneratedNames() {
        val dir = temp.newFolder("legacy")
        val generated = listOf("1.jpg", "02_live.mp4", "3_motion.jpg", "4_MP.jpg",
            "01_image.png", "02_video.1.mp4", "03_gif.gif").map { dir.create(it) }
        val personal = listOf("notes.txt", "personal_photo.jpg", "1_live.extra.jpg", "3_image.jpg",
            "01_image.bak.jpg").map { dir.create(it) }
        val nested = dir.resolve("99.jpg").apply { mkdir() }.create("1.jpg")
        val row = record(dir)
        assertEquals(generated.map { it.path }.toSet(), associatedFiles(row).toSet())
        delete(row)
        assertTrue(dir.isDirectory)
        assertTrue(generated.none { it.exists() })
        (personal + nested).forEach { assertEquals(it.name, it.readText()) }
        assertEquals(false, row.toUi()["fileExists"])
    }

    @Test fun emptyAlbumsAreRemovedWithOrWithoutManifest() {
        for (manifest in listOf(true, false)) {
            val dir = temp.newFolder("gallery-$manifest")
            val file = dir.create("01_image.jpg")
            if (manifest) dir.resolve(".su-downloader").mkdir()
            delete(record(dir, if (manifest) listOf(file.path) else emptyList()))
            assertFalse(file.exists())
            assertFalse(dir.exists())
        }
    }

    @Test fun categoriesAndNonGalleryDirectoriesAreProtected() {
        for (name in listOf("Su Downloader", "抖音", "Twitter", "Douyin")) {
            val dir = temp.newFolder(name)
            val file = dir.create("1.jpg")
            delete(record(dir))
            assertTrue(file.exists())
            delete(record(dir, listOf(file.path)))
            assertFalse(file.exists())
            assertTrue(dir.isDirectory)
        }
        val dir = temp.newFolder("video")
        val file = dir.create("1.jpg")
        delete(record(dir).copy(optionsJson = "{}"))
        assertTrue(file.exists())
    }

    @Test fun optionsManifestNeverFallsBackToScanningTheAlbum() {
        val dir = temp.newFolder("old-manifest")
        val file = dir.create("custom.jpg")
        val other = dir.create("01.jpg")
        val options = JSONObject().put("media_kind", "GALLERY")
            .put("output_files", JSONArray(listOf(file.path))).toString()
        delete(record(dir).copy(optionsJson = options))
        assertFalse(file.exists())
        assertTrue(other.exists())
    }

    @Test fun singleFileIncludesMatchingSidecarsOnly() {
        for (manifest in listOf(true, false)) {
            val dir = temp.newFolder("video-$manifest")
            val movie = dir.create("clip.mp4")
            val subtitle = dir.create("clip.en.srt")
            val other = dir.create("clip.part2.srt")
            val row = record(movie, if (manifest) listOf(movie.path) else emptyList()).copy(optionsJson = "{}")
            assertEquals(listOf(movie.path, subtitle.path), associatedFiles(row))
            delete(row)
            assertFalse(movie.exists())
            assertFalse(subtitle.exists())
            assertTrue(other.exists())
        }
    }

    @Test fun contentManifestDispatchesOnlyListedUrisAndLeavesLocalFolderAlone() {
        val dir = temp.newFolder("uri")
        val uri = "content://media/external/images/media/12"
        val deleted = mutableListOf<String>()
        historyFilePlan(record(dir, listOf(uri, uri))).delete { deleted.add(it) }
        assertEquals(listOf(uri), deleted)
        assertTrue(dir.isDirectory)
    }
}
