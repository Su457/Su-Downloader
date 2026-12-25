package com.su.downloader.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.su.downloader.data.PendingTasks.putItemIndices
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.HistoryRecord
import com.su.downloader.data.model.TaskStatus
import com.su.downloader.data.model.WorkIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class HistoryDb(context: Context) : SQLiteOpenHelper(context, "history.db", null, VERSION) {

    private val revision = MutableStateFlow(0L)
    val revisionFlow = revision

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                task_id TEXT NOT NULL,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                save_path TEXT NOT NULL DEFAULT '',
                file_size INTEGER NOT NULL DEFAULT 0,
                download_time TEXT NOT NULL,
                status TEXT NOT NULL,
                site TEXT NOT NULL DEFAULT 'Other',
                thumbnail TEXT NOT NULL DEFAULT '',
                options_json TEXT NOT NULL DEFAULT '{}',
                error TEXT NOT NULL DEFAULT '',
                media_id TEXT NOT NULL DEFAULT '',
                output_files_json TEXT NOT NULL DEFAULT '[]'
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_downloads_time ON downloads(download_time DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_downloads_title ON downloads(title)")
        createLookupIndexes(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) migrateToV2(db::execSQL)
    }

    private fun bump() {
        revision.value = revision.value + 1
    }

    private fun optionsJson(task: DownloadTask): String {
        val json = JSONObject()
        json.put("download_type", task.downloadType.name)
        json.put("quality", task.quality)
        json.put("best_video_edge", task.bestVideoEdge)
        json.put("douyin_fast_result", task.douyinFastResult)
        json.put("file_format", task.fileFormat)
        json.put("gif_compression_enabled", task.gifCompressionEnabled)
        json.put("gif_target_bytes", task.gifTargetBytes)
        json.put("filename", task.filename)
        json.put("output_dir", task.outputDir)
        json.put("output_files", JSONArray(task.outputFiles))
        json.put("output_folder_uri", task.outputFolderUri)
        json.put("filename_allocated", task.filenameAllocated)
        json.put("subtitle_languages", org.json.JSONArray(task.subtitleLanguages))
        json.put("subtitle_download", task.subtitleDownload)
        json.put("subtitle_embed", task.subtitleEmbed)
        json.put("media_kind", task.mediaKind.name)
        json.put("download_backend", task.downloadBackend.name)
        json.put("gallery_selection", task.gallerySelection.name)
        json.putItemIndices(task)
        json.put("image_count", task.imageCount)
        json.put("video_count", task.videoCount)
        json.put("motion_count", task.motionCount)
        json.put("gif_count", task.gifCount)
        if (task.twitterKeys.isNotEmpty()) json.put("twitter_keys", org.json.JSONArray(task.twitterKeys))
        json.put("result_file_count", task.resultFileCount)
        return json.toString()
    }

    suspend fun addRecord(task: DownloadTask, savePath: String, downloadTime: String) = withContext(Dispatchers.IO) {
        // A retry replaces the previous row atomically.
        val values = ContentValues().apply {
            put("task_id", task.taskId)
            put("media_id", task.mediaId)
            put("output_files_json", JSONArray(task.outputFiles).toString())
            put("title", task.title)
            put("url", task.url)
            put("save_path", savePath)
            put("file_size", task.totalBytes)
            put("download_time", downloadTime)
            put("status", task.status)
            put("site", task.site)
            put("thumbnail", task.thumbnail)
            put("options_json", optionsJson(task))
            put("error", task.error)
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("downloads", "task_id=?", arrayOf(task.taskId))
            db.insertOrThrow("downloads", null, values)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        bump()
    }

    /** Oldest first so that a restore retains the UI's newest-first order. */
    fun allRecords(): List<HistoryRecord> = buildList {
        readableDatabase.query("downloads", null, null, null, null, null, "id ASC").use { cursor ->
            while (cursor.moveToNext()) add(readRecord(cursor))
        }
    }

    fun importRecords(records: List<HistoryRecord>): Pair<Int, Int> {
        if (records.isEmpty()) return 0 to 0
        val db = writableDatabase
        val counts: Pair<Int, Int>
        db.beginTransaction()
        try {
            // task_id is not UNIQUE. Read it once under the same write lock as the inserts.
            val ids = mutableSetOf<String>()
            db.query("downloads", arrayOf("task_id"), null, null, null, null, null).use { cursor ->
                while (cursor.moveToNext()) ids.add(cursor.getString(0))
            }
            counts = mergeRecords(ids, records) { row ->
                db.insertOrThrow("downloads", null, ContentValues().apply {
                    put("task_id", row.taskId)
                    put("title", row.title)
                    put("url", row.url)
                    put("save_path", row.savePath)
                    put("file_size", row.fileSize)
                    put("download_time", row.downloadTime)
                    put("status", row.status)
                    put("site", row.site)
                    put("thumbnail", row.thumbnail)
                    put("options_json", row.optionsJson)
                    put("error", row.error)
                    put("media_id", row.mediaId)
                    put("output_files_json", JSONArray(row.outputFiles).toString())
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (counts.first > 0) bump()
        return counts
    }

    /** No 500-row UI limit here. Called on the export worker. */
    internal fun privateRecords(root: String): List<HistoryRecord> = buildList {
        readableDatabase.query("downloads", null, "save_path LIKE ?", arrayOf("$root/%"),
            null, null, null).use { cursor ->
            while (cursor.moveToNext()) add(readRecord(cursor))
        }
    }

    internal fun relocate(changes: Map<String, Pair<String, List<String>>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((oldPath, output) in changes) {
                db.query("downloads", null, "save_path=?", arrayOf(oldPath), null, null, null).use { cursor ->
                    while (cursor.moveToNext()) {
                        val record = readRecord(cursor)
                        val options = runCatching { JSONObject(record.optionsJson) }.getOrElse { JSONObject() }
                        val refs = JSONArray(output.second)
                        options.put("output_files", refs)
                        options.remove("output_folder_uri")
                        val values = ContentValues().apply {
                            put("save_path", output.first)
                            put("options_json", options.toString())
                            put("output_files_json", refs.toString())
                        }
                        db.update("downloads", values, "id=?", arrayOf(record.id.toString()))
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        bump()
    }

    suspend fun deleteByTaskId(taskId: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("downloads", "task_id=?", arrayOf(taskId))
        bump()
    }

    suspend fun clearFinished() = withContext(Dispatchers.IO) {
        writableDatabase.delete(
            "downloads",
            "status IN (?, ?, ?)",
            arrayOf(TaskStatus.COMPLETED, TaskStatus.FAILED, TaskStatus.CANCELLED),
        )
        bump()
    }

    /** 与桌面版一致的搜索:title/url/save_path LIKE,倒序 500 条 */
    suspend fun query(search: String, filter: String): List<HistoryRecord> = withContext(Dispatchers.IO) {
        val selection = StringBuilder()
        val args = mutableListOf<String>()
        if (search.isNotBlank()) {
            selection.append("(title LIKE ? OR url LIKE ? OR save_path LIKE ?)")
            val like = "%$search%"
            args += like; args += like; args += like
        }
        when (filter) {
            "video" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("(options_json LIKE '%VIDEO%')")
            }
            "audio" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("(options_json LIKE '%AUDIO%' OR options_json LIKE '%MP3%')")
            }
            "completed" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("status='completed'")
            }
            "failed" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("status='failed'")
            }
        }
        val list = mutableListOf<HistoryRecord>()
        readableDatabase.query(
            "downloads", null,
            selection.toString().ifBlank { null },
            args.toTypedArray(),
            null, null, "id DESC", "500",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list += readRecord(cursor)
            }
        }
        list
    }

    fun findCompletedDuplicates(site: String, mediaId: String, webpageUrl: String): List<HistoryRecord> {
        val identity = WorkIdentity(site, mediaId, webpageUrl)
        val sites = identity.siteAliases
        val siteFilter = "site IN (${sites.joinToString { "?" }})"
        val matches = mutableMapOf<Long, HistoryRecord>()
        val db = readableDatabase
        fun lookup(filter: String, args: List<String>, limit: String? = null) {
            db.query("downloads", null, "status=? AND $filter", (listOf(TaskStatus.COMPLETED) + args).toTypedArray(),
                null, null, "id DESC", limit).use { cursor ->
                val siteColumn = cursor.getColumnIndexOrThrow("site")
                val mediaColumn = cursor.getColumnIndexOrThrow("media_id")
                val urlColumn = cursor.getColumnIndexOrThrow("url")
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    if (id !in matches && identity.matches(cursor.getString(siteColumn),
                            cursor.getString(mediaColumn), cursor.getString(urlColumn))) {
                        matches[id] = readRecord(cursor)
                    }
                }
            }
        }
        if (identity.id.isNotEmpty()) lookup("$siteFilter AND media_id=?", sites + identity.id)
        if (webpageUrl.isNotBlank()) lookup("url IN (?, ?)", listOf(webpageUrl, identity.url))
        if (identity.id.isNotEmpty() || identity.url.isNotEmpty()) {
            val legacy = if (identity.id.isNotEmpty()) " AND media_id=''" else ""
            lookup(siteFilter + legacy, sites, "150")
        }
        return matches.values.sortedByDescending { it.id }
    }

    suspend fun recordById(id: Long): HistoryRecord? = withContext(Dispatchers.IO) {
        readableDatabase.query("downloads", null, "id=?", arrayOf(id.toString()),
            null, null, null, "1").use { cursor ->
            if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun readRecord(cursor: android.database.Cursor): HistoryRecord {
        val options = cursor.getString(cursor.getColumnIndexOrThrow("options_json"))
        val manifest = cursor.getString(cursor.getColumnIndexOrThrow("output_files_json"))
        return HistoryRecord(
            id = cursor.getLong(0),
            taskId = cursor.getString(1),
            title = cursor.getString(2),
            url = cursor.getString(3),
            savePath = cursor.getString(4),
            fileSize = cursor.getLong(5),
            downloadTime = cursor.getString(6),
            status = cursor.getString(7),
            site = cursor.getString(8),
            thumbnail = cursor.getString(9),
            optionsJson = options,
            error = cursor.getString(11),
            mediaId = cursor.getString(cursor.getColumnIndexOrThrow("media_id")),
            outputFiles = resolveOutputFiles(manifest, options),
        )
    }

    companion object {
        const val VERSION = 2

        internal fun mergeRecords(
            ids: MutableSet<String>,
            records: List<HistoryRecord>,
            insert: (HistoryRecord) -> Unit,
        ): Pair<Int, Int> {
            var imported = 0
            for (row in records) {
                if (row.taskId.isBlank() || !ids.add(row.taskId)) continue
                insert(row)
                imported++
            }
            return imported to (records.size - imported)
        }

        private fun createLookupIndexes(exec: (String) -> Unit) {
            exec("CREATE INDEX IF NOT EXISTS idx_downloads_site_media_id ON downloads(site, media_id)")
            exec("CREATE INDEX IF NOT EXISTS idx_downloads_url ON downloads(url)")
        }

        internal fun migrateToV2(exec: (String) -> Unit) {
            exec("ALTER TABLE downloads ADD COLUMN media_id TEXT NOT NULL DEFAULT ''")
            exec("ALTER TABLE downloads ADD COLUMN output_files_json TEXT NOT NULL DEFAULT '[]'")
            createLookupIndexes(exec)
        }

        internal fun resolveOutputFiles(manifest: String, optionsJson: String): List<String> {
            val refs = runCatching {
                val array = JSONArray(manifest)
                List(array.length()) { array.getString(it) }
            }.getOrDefault(emptyList())
            return refs.ifEmpty { outputFiles(optionsJson) }
        }

        fun outputFiles(optionsJson: String): List<String> = runCatching {
            val array = JSONObject(optionsJson).optJSONArray("output_files") ?: JSONArray()
            List(array.length()) { array.getString(it) }
        }.getOrDefault(emptyList())

        fun folderUri(optionsJson: String): String = runCatching {
            JSONObject(optionsJson).optString("output_folder_uri")
        }.getOrDefault("")

        /** 从 options_json 还原下载类型(历史页筛选徽标用) */
        fun downloadTypeOf(optionsJson: String): DownloadType {
            return runCatching {
                DownloadType.from(JSONObject(optionsJson).optString("download_type"))
            }.getOrDefault(DownloadType.VIDEO)
        }

        fun mediaKindOf(optionsJson: String): MediaKind = runCatching {
            MediaKind.from(JSONObject(optionsJson).optString("media_kind"))
        }.getOrDefault(MediaKind.VIDEO)

        fun downloadBackendOf(optionsJson: String, site: String): DownloadBackend = runCatching {
            val json = JSONObject(optionsJson)
            val kind = MediaKind.from(json.optString("media_kind"))
            DownloadBackend.from(json.optString("download_backend"), site, kind)
        }.getOrDefault(DownloadBackend.YTDLP)
    }
}
