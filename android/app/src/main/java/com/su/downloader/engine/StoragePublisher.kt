package com.su.downloader.engine

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.SiteDirectories
import com.su.downloader.engine.StoragePolicy.Type
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CancellationException

internal data class PublishedFile(val source: File, val path: String, val ref: String, val folderUri: String = "")

/** Only finalized files enter this boundary. Keep all sources until the entire batch succeeds. */
internal class StoragePublisher(private val context: Context) {
    private val resolver = context.contentResolver
    private data class Target(val file: File, val type: Type, val directory: String) {
        val mime: String get() {
            val ext = file.extension.lowercase()
            val known = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            return when (type) {
                Type.IMAGE -> known?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                Type.VIDEO -> known?.takeIf { it.startsWith("video/") } ?: "video/mp4"
                Type.AUDIO -> known?.takeIf { it.startsWith("audio/") } ?:
                    when (ext) {
                        "webm", "weba" -> "audio/webm"
                        "opus" -> "audio/opus"
                        "wav" -> "audio/wav"
                        "flac" -> "audio/flac"
                        else -> "audio/mp4"
                    }
                Type.OTHER -> known ?: "application/octet-stream"
            }
        }
    }

    private class NameConflict : Exception()
    private data class Reservation(
        val output: PublishedFile,
        val stream: () -> OutputStream,
        val commit: () -> Unit,
        val rollback: () -> Unit,
    )
    /** Move the original aside until the entire task commits. A denied rename leaves it untouched. */
    private class Backup(val restore: () -> Unit, val discard: () -> Unit)

    private interface Destination {
        fun exists(target: Target, name: String): Boolean
        fun backup(target: Target, name: String, temporary: String): Backup?
        fun reserve(target: Target, name: String): Reservation
    }

    fun publish(
        task: DownloadTask, files: List<File>, folder: String = "",
        cancelled: () -> Boolean = { false },
    ): List<PublishedFile> = synchronized(lock) {
        require(files.isNotEmpty() && files.all { it.isFile && it.length() > 0 }) { "未找到完整的下载文件" }
        val site = if (task.autoClassify) SiteDirectories.forSite(task.site) else ""
        val album = if (folder.isBlank()) "" else Formatter.safeFilename(folder)
        val mixed = StoragePolicy.mixed(task.mediaKind, files.map { it.name })
        val custom = task.storageMode == "custom"
        val destination: Destination = when {
            custom -> Tree(Uri.parse(task.customTreeUri))
            Build.VERSION.SDK_INT >= 29 -> Media()
            else -> Legacy()
        }
        val targets = files.map { file ->
            val type = StoragePolicy.type(file.name, if (album.isBlank()) task.downloadType else DownloadType.VIDEO)
            val dir = if (custom) listOf(site, album).filter(String::isNotBlank).joinToString("/")
                else StoragePolicy.relativePath(type, mixed, site, album)
            Target(file, type, dir)
        }
        val groups = targets.groupBy { it.directory to it.file.nameWithoutExtension }
        val written = mutableListOf<Reservation>()
        val backups = mutableListOf<Backup>()
        fun checkCancelled() {
            if (cancelled()) throw CancellationException("已取消发布")
        }
        try {
            for ((key, group) in groups) {
                checkCancelled()
                val extensions = group.map { it.file.extension }
                val collisions = if (task.conflictAction == "rename") emptyList()
                    else group.filter { destination.exists(it, it.file.name) }
                if (collisions.isNotEmpty() && task.conflictAction == "skip") continue
                val originals = mutableListOf<Backup>()
                if (task.conflictAction == "overwrite") {
                    for (target in collisions) {
                        val temporary = "su-backup-${UUID.randomUUID()}.${target.file.extension}"
                        val backup = destination.backup(target, target.file.name, temporary)
                        if (backup == null) {
                            originals.asReversed().forEach { it.restore() }
                            backups.removeAll(originals.toSet())
                            originals.clear()
                            break
                        }
                        originals.add(backup)
                        backups.add(backup)
                    }
                }
                val rejected = mutableSetOf<String>()
                while (true) {
                    checkCancelled()
                    val stem = StoragePolicy.freeStem(key.second, extensions) { name ->
                        val target = group.first { it.file.extension == name.substringAfterLast('.', "") }
                        checkCancelled()
                        name in rejected || destination.exists(target, name)
                    }
                    if (stem != key.second && originals.isNotEmpty()) {
                        originals.asReversed().forEach { it.restore() }
                        backups.removeAll(originals.toSet())
                        originals.clear()
                    }
                    val batch = mutableListOf<Reservation>()
                    try {
                        for (target in group) {
                            val ext = target.file.extension
                            batch += destination.reserve(target, if (ext.isBlank()) stem else "$stem.$ext")
                        }
                        // Both halves are reserved before the first byte is written.
                        for (entry in batch) {
                            val expected = entry.output.source.length()
                            var copied = 0L
                            entry.stream().use { out ->
                                entry.output.source.inputStream().use { input ->
                                    val buffer = ByteArray(256 * 1024)
                                    while (true) {
                                        checkCancelled()
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        out.write(buffer, 0, count)
                                        copied += count
                                    }
                                }
                            }
                            check(copied == expected) { "复制过程中源文件已更改" }
                        }
                        checkCancelled()
                        batch.forEach { it.commit() }
                        written.addAll(batch)
                        break
                    } catch (failure: Exception) {
                        batch.asReversed().forEach { runCatching { it.rollback() } }
                        // Scoped storage can hide another owner's file until insert or finalization.
                        if (failure !is NameConflict || rejected.size >= 64) throw failure
                        rejected.add(if (extensions.first().isEmpty()) stem else "$stem.${extensions.first()}")
                        if (task.conflictAction == "skip") break
                    }
                }
            }
            checkCancelled()
            val outputs = written.map { it.output }
            if (destination is Legacy && outputs.isNotEmpty()) {
                MediaScannerConnection.scanFile(context, outputs.map { it.path }.toTypedArray(), null, null)
            }
            backups.forEach { runCatching { it.discard() } }
            outputs
        } catch (failure: Exception) {
            written.asReversed().forEach { runCatching { it.rollback() } }
            backups.asReversed().forEach { runCatching { it.restore() } }
            throw failure
        }
    }

    private fun verifyName(uri: Uri, expected: String) {
        val name = resolver.query(uri, arrayOf(MediaColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (name != expected) throw NameConflict()
    }

    @RequiresApi(29)
    private inner class Media : Destination {
        private fun collection(type: Type) = when (type) {
            Type.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Type.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Type.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Type.OTHER -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }

        private fun find(target: Target, name: String): Uri? {
            val base = collection(target.type)
            return resolver.query(base, arrayOf(android.provider.BaseColumns._ID),
                "${MediaColumns.RELATIVE_PATH}=? AND ${MediaColumns.DISPLAY_NAME}=? COLLATE NOCASE",
                arrayOf(target.directory + "/", name), null)?.use {
                if (it.moveToFirst()) ContentUris.withAppendedId(base, it.getLong(0)) else null
            }
        }

        override fun exists(target: Target, name: String) = find(target, name) != null

        override fun backup(target: Target, name: String, temporary: String): Backup? {
            val uri = find(target, name) ?: return null
            fun rename(value: String) = resolver.update(uri, ContentValues().apply {
                put(MediaColumns.DISPLAY_NAME, value)
            }, null, null) == 1
            return try {
                val owned = resolver.query(uri, arrayOf(MediaColumns.OWNER_PACKAGE_NAME), null, null, null)
                    ?.use { it.moveToFirst() && it.getString(0) == context.packageName }
                if (owned != true || !rename(temporary)) null
                else Backup({ check(rename(name)) }, { resolver.delete(uri, null, null) })
            } catch (_: SecurityException) {
                // Includes RecoverableSecurityException. Fall back to a fresh shared stem.
                null
            }
        }

        override fun reserve(target: Target, name: String): Reservation {
            val uri = resolver.insert(collection(target.type), ContentValues().apply {
                put(MediaColumns.DISPLAY_NAME, name)
                put(MediaColumns.MIME_TYPE, target.mime)
                put(MediaColumns.RELATIVE_PATH, target.directory + "/")
                put(MediaColumns.IS_PENDING, 1)
            }) ?: error("无法在公共媒体目录创建文件")
            try {
                verifyName(uri, name)
                val path = File(Environment.getExternalStorageDirectory(), "${target.directory}/$name")
                return Reservation(PublishedFile(target.file, path.absolutePath, uri.toString()),
                    { checkNotNull(resolver.openOutputStream(uri)) { "无法写入公共媒体目录" } },
                    {
                        check(resolver.update(uri, ContentValues().apply {
                            put(MediaColumns.IS_PENDING, 0)
                        }, null, null) == 1) { "媒体发布失败" }
                        verifyName(uri, name)
                    },
                    { resolver.delete(uri, null, null) })
            } catch (failure: Exception) {
                resolver.delete(uri, null, null)
                throw failure
            }
        }
    }

    private inner class Tree(private val tree: Uri) : Destination {
        private val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        private val directories = mutableMapOf("" to root)
        private fun child(parent: Uri, name: String): Uri? {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, MediaColumns.DISPLAY_NAME)
            checkNotNull(resolver.query(children, columns, null, null, null)) { "请重新选择自定义目录" }.use {
                while (it.moveToNext()) {
                    if (name.equals(it.getString(1), true)) return DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0))
                }
            }
            return null
        }
        private fun directory(path: String): Uri = directories.getOrPut(path) {
            path.split('/').fold(root) { parent, name ->
                child(parent, name) ?: checkNotNull(DocumentsContract.createDocument(
                    resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name))
            }
        }
        override fun exists(target: Target, name: String) = child(directory(target.directory), name) != null
        override fun backup(target: Target, name: String, temporary: String): Backup? {
            val uri = child(directory(target.directory), name) ?: return null
            val mime = resolver.getType(uri)
            if (mime == null || mime == DocumentsContract.Document.MIME_TYPE_DIR) return null
            val saved = runCatching { DocumentsContract.renameDocument(resolver, uri, temporary) }.getOrNull()
                ?: return null
            return Backup({ checkNotNull(DocumentsContract.renameDocument(resolver, saved, name)) },
                { DocumentsContract.deleteDocument(resolver, saved) })
        }
        override fun reserve(target: Target, name: String): Reservation {
            val parent = directory(target.directory)
            val uri = checkNotNull(DocumentsContract.createDocument(resolver, parent, target.mime, name)) { "无法创建文件" }
            try {
                verifyName(uri, name)
                val path = listOf("自定义目录", target.directory, name).filter(String::isNotBlank).joinToString("/")
                return Reservation(PublishedFile(target.file, path, uri.toString(), parent.toString()),
                    { checkNotNull(resolver.openOutputStream(uri)) }, { verifyName(uri, name) },
                    { DocumentsContract.deleteDocument(resolver, uri) })
            } catch (failure: Exception) {
                DocumentsContract.deleteDocument(resolver, uri)
                throw failure
            }
        }
    }

    @Suppress("DEPRECATION")
    private class Legacy : Destination {
        private fun file(target: Target, name: String): File {
            val root = Environment.getExternalStoragePublicDirectory(target.directory.substringBefore('/'))
            return File(File(root, target.directory.substringAfter('/')), name)
        }
        override fun exists(target: Target, name: String) = file(target, name).exists()
        override fun backup(target: Target, name: String, temporary: String): Backup? {
            val original = file(target, name)
            val saved = file(target, temporary)
            if (!original.isFile || !original.renameTo(saved)) return null
            return Backup({ check(saved.renameTo(original)) }, { saved.delete() })
        }
        override fun reserve(target: Target, name: String): Reservation {
            val file = file(target, name)
            file.parentFile?.mkdirs()
            if (!file.createNewFile()) throw NameConflict()
            return Reservation(PublishedFile(target.file, file.absolutePath, file.absolutePath),
                { file.outputStream() }, {}, { file.delete() })
        }
    }

    private companion object { val lock = Any() }
}
