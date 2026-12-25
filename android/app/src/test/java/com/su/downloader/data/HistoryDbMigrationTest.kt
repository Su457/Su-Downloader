package com.su.downloader.data

import java.sql.DriverManager
import org.junit.Assert.*
import org.junit.Test

class HistoryDbMigrationTest {
    @Test fun v1RowsSurviveAndOldOptionsRemainReadable() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { sql ->
                sql.execute("""CREATE TABLE downloads (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, task_id TEXT NOT NULL,
                    title TEXT NOT NULL, url TEXT NOT NULL, save_path TEXT NOT NULL DEFAULT '',
                    file_size INTEGER NOT NULL DEFAULT 0, download_time TEXT NOT NULL,
                    status TEXT NOT NULL, site TEXT NOT NULL DEFAULT 'Other',
                    thumbnail TEXT NOT NULL DEFAULT '', options_json TEXT NOT NULL DEFAULT '{}',
                    error TEXT NOT NULL DEFAULT '')""")
                sql.execute("CREATE INDEX idx_downloads_time ON downloads(download_time DESC)")
                sql.execute("CREATE INDEX idx_downloads_title ON downloads(title)")
                sql.execute("""INSERT INTO downloads VALUES
                    (7,'old','album','https://example.org','/gallery',123,'yesterday','completed',
                     'Douyin','thumb','{"output_files":["/gallery/1.jpg"]}',''),
                    (9,'failed','clip','https://example.org','','0','today','failed','Other','','{}','offline')""")
                fun rows() = sql.executeQuery("SELECT * FROM downloads ORDER BY id").use { cursor ->
                    buildList {
                        while (cursor.next()) add((1..12).map { cursor.getString(it) })
                    }
                }
                val before = rows()
                HistoryDb.migrateToV2 { sql.execute(it) }
                assertEquals(before, rows())
                sql.executeQuery("SELECT * FROM downloads ORDER BY id").use { cursor ->
                    for (expected in listOf(listOf("/gallery/1.jpg"), emptyList())) {
                        assertTrue(cursor.next())
                        assertEquals("", cursor.getString("media_id"))
                        val manifest = cursor.getString("output_files_json")
                        assertEquals("[]", manifest)
                        assertEquals(expected, HistoryDb.resolveOutputFiles(manifest, cursor.getString("options_json")))
                    }
                }
                fun columns(index: String) = sql.executeQuery("PRAGMA index_info($index)").use { cursor ->
                    buildList { while (cursor.next()) add(cursor.getString("name")) }
                }
                assertEquals(listOf("site", "media_id"), columns("idx_downloads_site_media_id"))
                assertEquals(listOf("url"), columns("idx_downloads_url"))
                assertEquals(listOf("download_time"), columns("idx_downloads_time"))
                assertEquals(listOf("title"), columns("idx_downloads_title"))
            }
        }
    }

    @Test fun dedicatedManifestTakesPrecedenceOverOptions() {
        val uri = "content://media/external/video/media/42"
        assertEquals(listOf(uri), HistoryDb.resolveOutputFiles(
            """["$uri"]""", """{"output_files":["/old.mp4"]}""",
        ))
    }
}
