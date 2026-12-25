package com.su.downloader.engine

import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.MediaKind
import java.io.File

internal object StoragePolicy {
    enum class Type { IMAGE, VIDEO, AUDIO, OTHER }

    val subtitles = setOf("srt", "vtt", "ass", "ssa", "lrc", "ttml", "srv1", "srv2", "srv3", "json3")
    private val mixedKinds = setOf(MediaKind.LIVE_PHOTO, MediaKind.MIXED_GALLERY, MediaKind.MIXED_MEDIA)

    fun type(name: String, download: DownloadType = DownloadType.VIDEO): Type {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif" -> Type.IMAGE
            "mp3", "m4a", "flac", "opus", "wav", "ogg", "oga", "aac", "weba" -> Type.AUDIO
            "mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts", "m2ts", "3gp" ->
                if (download == DownloadType.AUDIO || download == DownloadType.MP3) Type.AUDIO else Type.VIDEO
            else -> Type.OTHER
        }
    }

    fun mixed(kind: MediaKind, names: List<String>): Boolean =
        kind in mixedKinds || names.any { it.endsWith("_MP.jpg", true) } ||
            (names.any { type(it) == Type.IMAGE } && names.any { type(it) == Type.VIDEO })

    fun relativePath(type: Type, mixed: Boolean, site: String = "", folder: String = ""): String {
        val root = when (type) {
            Type.AUDIO -> "Music"
            Type.OTHER -> "Download"
            Type.IMAGE -> if (mixed) "DCIM" else "Pictures"
            Type.VIDEO -> if (mixed) "DCIM" else "Movies"
        }
        return listOf(root, "Su Downloader", site,
            if (type == Type.IMAGE || type == Type.VIDEO) folder else "")
            .filter(String::isNotBlank).joinToString("/")
    }

    /** Reserve one suffix for the whole group, even when only its second member collides. */
    fun freeStem(base: String, extensions: List<String>, taken: (String) -> Boolean): String {
        var index = 0
        while (true) {
            val stem = if (index == 0) base else if (base.endsWith("_MP", true))
                "${base.dropLast(3)}($index)_MP" else "$base($index)"
            if (extensions.none { taken(if (it.isEmpty()) stem else "$stem.$it") }) return stem
            index++
        }
    }
}

internal object PrivateFiles {
    private val tempNames = setOf(".staging", ".su-downloader")
    fun media(root: File) = root.walkTopDown().onEnter { it.name !in tempNames }
        .filter { it.isFile && !it.name.startsWith(".") && !it.name.contains(".part.") &&
            (StoragePolicy.type(it.name) != StoragePolicy.Type.OTHER ||
                it.extension.lowercase() in StoragePolicy.subtitles) }

    fun tempRoots(root: File) = root.walkTopDown().onEnter { it.name !in tempNames }
        .filter { it.isDirectory }.flatMap { dir -> tempNames.asSequence().map { File(dir, it) } }
        .filter { it.isDirectory }

    fun size(dir: File) = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clean(root: File, thumbnails: File, protectedIds: Set<String>): Long {
        var freed = 0L
        fun remove(dir: File) {
            dir.walkBottomUp().forEach {
                val bytes = if (it.isFile) it.length() else 0L
                if (it.delete()) freed += bytes
            }
        }
        tempRoots(root).toList().forEach { temp ->
            temp.listFiles()?.filter { it.isDirectory && it.name !in protectedIds }?.forEach(::remove)
        }
        remove(thumbnails)
        return freed
    }
}
