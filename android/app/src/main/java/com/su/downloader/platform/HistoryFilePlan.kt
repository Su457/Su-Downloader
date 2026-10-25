package com.su.downloader.platform

import java.io.File

private val subtitleLanguage = Regex("[a-zA-Z]{2,3}(?:[-_][a-zA-Z0-9]{2,8})*")
/** Match the exact media name and language suffixes, never another part/chapter. */
internal fun isAssociatedSubtitle(media: File, candidate: File): Boolean {
    val stem = media.nameWithoutExtension
    if (stem.isBlank() || candidate == media || !candidate.isFile) return false
    if (candidate.canonicalFile.parentFile != media.canonicalFile.parentFile) return false
    if (candidate.extension.lowercase() !in setOf("srt", "vtt", "ass")) return false
    val name = candidate.nameWithoutExtension
    return name == stem || (name.startsWith("$stem.") &&
        subtitleLanguage.matches(name.removePrefix("$stem.")))
}
