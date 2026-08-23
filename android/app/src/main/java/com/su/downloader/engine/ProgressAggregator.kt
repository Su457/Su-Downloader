package com.su.downloader.engine

import kotlin.math.max

/** yt-dlp 在真正下载前输出的所选媒体流大小。 */
data class DownloadPlan(
    val phaseTotals: List<Long>,
    val totalBytes: Long,
    val phaseIds: List<String> = emptyList(),
    val hasCompleteTotal: Boolean = true,
)

/** 从一条 yt-dlp [download] 输出中解析出的稳定字段。 */
data class ParsedProgressLine(
    val percent: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speed: Long,
    val etaSeconds: Int?,
    val phaseId: String? = null,
    val destination: String? = null,
    val extension: String? = null,
    val finished: Boolean = false,
)

data class AggregatedProgress(
    val percent: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speed: Long,
    val etaSeconds: Int,
)

/**
 * yt-dlp 文本输出解析器。
 *
 * youtubedl-android 自带的回调正则只覆盖少量进度格式，所以进度、速度和 ETA
 * 必须从同一条原始输出中解析，避免 100%/ETA Unknown/小时级 ETA 时沿用旧值。
 */
object ProgressOutputParser {
    private const val PLAN_PREFIX = "__SU_DOWNLOAD_PLAN__"
    private const val PROGRESS_PREFIX = "__SU_PROGRESS__"

    /**
     * requested_formats 是 yt-dlp 已选中的视频/音频流；单文件格式则回退 filesize。
     * before_dl 在下载开始前只输出一次，因此第一条媒体流开始时分母已经完整。
     */
    const val PLAN_TEMPLATE =
        "before_dl:${PLAN_PREFIX}%(requested_formats.0.filesize,requested_formats.0.filesize_approx|0)d|" +
            "%(requested_formats.1.filesize,requested_formats.1.filesize_approx|0)d|" +
            "%(filesize,filesize_approx|0)d|%(requested_formats.0.format_id|-)s|" +
            "%(requested_formats.1.format_id|-)s|%(format_id|-)s"

    const val PROGRESS_TEMPLATE =
        "download:${PROGRESS_PREFIX}%(progress.status|-)s|%(progress.downloaded_bytes|0)d|" +
            "%(progress.total_bytes,progress.total_bytes_estimate|0)d|%(progress.speed|0)d|" +
            "%(progress.eta|-1)d|%(info.format_id|-)s|%(info.ext|-)s"

    private val percentRegex = Regex("""\[download]\s+(\d+(?:\.\d+)?)%""")
    private val totalRegex = Regex("""\bof\s+~?\s*([\d.]+)\s*([KMGTPE]?i?B)\b""", RegexOption.IGNORE_CASE)
    private val speedRegex = Regex("""\bat\s+~?\s*([\d.]+)\s*([KMGTPE]?i?B)/s\b""", RegexOption.IGNORE_CASE)
    private val etaRegex = Regex("""\bETA\s+((?:\d+:){1,2}\d+|Unknown)\b""", RegexOption.IGNORE_CASE)
    private val destinationRegex = Regex("""\[download]\s+Destination:\s*(.+)$""")
    private val writingSubtitleRegex = Regex("""Writing video subtitles to:\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val alreadyDownloadedRegex = Regex(
        """^\[download]\s+(.+?)\s+has already been downloaded(?:\s|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val subtitleExtensions = setOf("srt", "vtt", "ass", "ssa", "lrc", "ttml", "srv1", "srv2", "srv3", "json3")

    fun parsePlan(line: String): DownloadPlan? {
        val start = line.indexOf(PLAN_PREFIX)
        if (start < 0) return null
        val values = line.substring(start + PLAN_PREFIX.length)
            .trim()
            .split('|')
            .map { it.trim() }
        if (values.size < 6) return null
        val sizes = values.take(3).map(::positiveLong)
        val requestedIds = values.subList(3, 5).map(::availableText)
        val selected = requestedIds.mapIndexedNotNull { index, id -> id?.let { index to it } }
        if (selected.isEmpty()) {
            val total = sizes[2]
            if (total <= 0L) return null
            return DownloadPlan(listOf(total), total, listOfNotNull(availableText(values[5])), true)
        }

        val rawTotals = selected.map { (index, _) -> sizes[index] }
        val overall = sizes[2]
        val total = max(overall, rawTotals.sum())
        return DownloadPlan(
            phaseTotals = rawTotals,
            totalBytes = total,
            phaseIds = selected.map { it.second },
            // yt-dlp 顶层 approx 可能只是“已知流之和”；等于 knownSum 时不能假定未知流为0。
            hasCompleteTotal = rawTotals.all { it > 0L } || overall > rawTotals.sum(),
        )
    }

    fun parseProgress(line: String): ParsedProgressLine? {
        parseTemplateProgress(line)?.let { return it }
        val percentMatch = percentRegex.find(line) ?: return null
        val percent = percentMatch.groupValues[1].toFloatOrNull()?.coerceIn(0f, 100f) ?: return null
        val totalMatch = totalRegex.find(line)
        val total = totalMatch?.let {
            bytes(it.groupValues[1], it.groupValues[2])
        } ?: 0L
        val speedMatch = speedRegex.find(line)
        val speed = speedMatch?.let {
            bytes(it.groupValues[1], it.groupValues[2])
        } ?: 0L
        val eta = etaRegex.find(line)?.groupValues?.get(1)?.let(::durationSeconds)
        return ParsedProgressLine(
            percent = percent,
            downloadedBytes = if (total > 0L) (total * (percent / 100.0)).toLong() else 0L,
            totalBytes = total,
            speed = speed,
            etaSeconds = eta,
        )
    }

    private fun parseTemplateProgress(line: String): ParsedProgressLine? {
        val start = line.indexOf(PROGRESS_PREFIX)
        if (start < 0) return null
        val fields = line.substring(start + PROGRESS_PREFIX.length).split('|', limit = 7)
        if (fields.size < 7) return null
        val downloaded = positiveLong(fields[1])
        val total = positiveLong(fields[2])
        val percent = if (total > 0L) (downloaded * 100.0 / total).toFloat() else 0f
        return ParsedProgressLine(
            percent = percent.coerceIn(0f, 100f),
            downloadedBytes = downloaded,
            totalBytes = total,
            speed = positiveLong(fields[3]),
            etaSeconds = positiveLong(fields[4]).takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
            phaseId = availableText(fields[5]),
            extension = availableText(fields[6]),
            finished = fields[0].trim().equals("finished", ignoreCase = true),
        )
    }

    fun parseDestination(line: String): String? =
        destinationRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }

    /** 字幕可能直接命中断点文件而没有 Destination 行，仍需记录实际 sidecar 路径。 */
    fun parseSubtitlePath(line: String): String? {
        val candidate = writingSubtitleRegex.find(line)?.groupValues?.get(1)
            ?: alreadyDownloadedRegex.find(line)?.groupValues?.get(1)
            ?: return null
        return candidate.trim().trim('"').takeIf(::isSubtitleDestination)
    }

    fun isSubtitleDestination(path: String): Boolean =
        path.substringBefore('?').removeSuffix(".part").substringAfterLast('.', "").lowercase() in subtitleExtensions

    fun isBoundaryLine(line: String): Boolean =
        line.contains(PLAN_PREFIX) ||
            destinationRegex.containsMatchIn(line) ||
            parseSubtitlePath(line) != null ||
            line.contains("Writing video subtitles to:", ignoreCase = true) ||
            line.contains("There are no subtitles", ignoreCase = true) ||
            line.contains("doesn't have subtitles", ignoreCase = true) ||
            line.contains("aren't any subtitles", ignoreCase = true) ||
            line.startsWith("[Merger]") || line.startsWith("[ExtractAudio]") ||
            line.startsWith("[EmbedSubtitle]") || line.startsWith("[Metadata]") ||
            line.startsWith("[VideoRemuxer]") || line.startsWith("[VideoConvertor]") ||
            line.startsWith("[Fixup") || line.startsWith("[SubtitleConvertor]") ||
            line.startsWith("[ThumbnailsConvertor]") || line.startsWith("[ModifyChapters]") ||
            line.startsWith("[SplitChapters]") || line.startsWith("[MoveFiles]")

    private fun bytes(number: String, unit: String): Long {
        val value = number.toDoubleOrNull() ?: return 0L
        val normalized = unit.uppercase()
        val binary = normalized.contains('I')
        val base = if (binary) 1024.0 else 1000.0
        val power = when (normalized.firstOrNull()) {
            'K' -> 1
            'M' -> 2
            'G' -> 3
            'T' -> 4
            'P' -> 5
            'E' -> 6
            else -> 0
        }
        var multiplier = 1.0
        repeat(power) { multiplier *= base }
        return (value * multiplier).toLong().coerceAtLeast(0L)
    }

    private fun positiveLong(value: String): Long =
        value.trim().toDoubleOrNull()?.takeIf { it > 0.0 }?.toLong() ?: 0L

    private fun availableText(value: String): String? =
        value.trim().takeUnless {
            it.isBlank() || it == "-" || it.equals("NA", true) ||
                it.equals("None", true) || it.equals("null", true)
        }

    private fun durationSeconds(value: String): Int? {
        if (value.equals("Unknown", ignoreCase = true)) return null
        val parts = value.split(':').mapNotNull { it.toIntOrNull() }
        if (parts.size !in 2..3) return null
        return if (parts.size == 3) parts[0] * 3600 + parts[1] * 60 + parts[2]
        else parts[0] * 60 + parts[1]
    }
}

/**
 * 按实际 Destination 聚合多个媒体流。计划总量在第一流开始前就作为固定分母，
 * 同一 HLS/断点续传文件的总量修正只更新当前流，不会被误判成新阶段。
 */
class ProgressAggregator(
    initialPercent: Float = 0f,
    private val initialDownloadedBytes: Long = 0L,
    private val initialTotalBytes: Long = 0L,
) {
    private val initialPercentSnapshot = initialPercent.coerceIn(0f, 99.5f)
    private data class Phase(
        val planIndex: Int?,
        var totalBytes: Long,
        var downloadedBytes: Long = 0L,
        var percent: Float = 0f,
    )

    private val phases = linkedMapOf<String, Phase>()
    private var plan: DownloadPlan? = null
    private var currentKey: String? = null
    private var currentPhaseId: String? = null
    private var currentIsSubtitle = false
    private var anonymousIndex = 0
    private var lastPercent = initialPercent.coerceIn(0f, 99.5f)
    private var resumeOffset: Long? = if (initialDownloadedBytes > 0L) null else 0L

    fun applyPlan(value: DownloadPlan) {
        if (plan == null || value.totalBytes > (plan?.totalBytes ?: 0L)) plan = value
        // 每次 execute（含暂停后继续）都会先输出 plan；清掉当前指针但保留已观察 phase。
        currentKey = null
        currentPhaseId = null
        currentIsSubtitle = false
    }

    fun beginDestination(path: String, phaseId: String? = null) {
        currentIsSubtitle = ProgressOutputParser.isSubtitleDestination(path)
        if (currentIsSubtitle) {
            completeCurrentPhase()
            currentKey = null
            currentPhaseId = null
            return
        }
        if (currentKey != null && currentKey != path) completeCurrentPhase()
        currentKey = path
        currentPhaseId = phaseId
        if (!phases.containsKey(path)) {
            val matchedIndex = phaseId?.let { id -> plan?.phaseIds?.indexOf(id) } ?: -1
            val planIndex = if (phaseId != null) matchedIndex.takeIf { it >= 0 }
            else phases.size.takeIf { it < (plan?.phaseTotals?.size ?: 0) }
            val planned = planIndex?.let { plan?.phaseTotals?.getOrNull(it) } ?: 0L
            phases[path] = Phase(planIndex = planIndex, totalBytes = planned)
        }
    }

    fun completeCurrentPhase() {
        currentKey?.let { key ->
            phases[key]?.let { phase ->
                if (phase.totalBytes > 0L) phase.downloadedBytes = phase.totalBytes
                phase.percent = 100f
            }
        }
    }

    fun update(parsed: ParsedProgressLine, fallbackSpeed: Long = 0L, fallbackEta: Int = -1): AggregatedProgress? {
        parsed.destination?.let { beginDestination(it, parsed.phaseId) }
        if (parsed.extension?.let { ProgressOutputParser.isSubtitleDestination("subtitle.$it") } == true) {
            completeCurrentPhase()
            currentKey = null
            currentPhaseId = null
            currentIsSubtitle = true
            return null
        }
        if (parsed.phaseId != null && currentPhaseId != null && parsed.phaseId != currentPhaseId) {
            beginDestination("__format_${parsed.phaseId}.${parsed.extension ?: "media"}", parsed.phaseId)
        } else if (parsed.phaseId != null && currentPhaseId == null && currentKey != null) {
            currentPhaseId = parsed.phaseId
        }
        if (currentKey == null && parsed.phaseId != null) {
            beginDestination("__format_${parsed.phaseId}.${parsed.extension ?: "media"}", parsed.phaseId)
        }
        if (currentIsSubtitle) return null
        val key = currentKey ?: "__anonymous_${anonymousIndex++}".also { currentKey = it }
        val phase = phases.getOrPut(key) {
            val matchedIndex = parsed.phaseId?.let { id -> plan?.phaseIds?.indexOf(id) } ?: -1
            val planIndex = matchedIndex.takeIf { it >= 0 }
                ?: phases.size.takeIf { it < (plan?.phaseTotals?.size ?: 0) }
            val planned = planIndex?.let { plan?.phaseTotals?.getOrNull(it) } ?: 0L
            Phase(planIndex = planIndex, totalBytes = planned)
        }
        if (parsed.totalBytes > 0L) phase.totalBytes = max(phase.totalBytes, parsed.totalBytes)
        val parsedBytes = when {
            parsed.downloadedBytes > 0L -> parsed.downloadedBytes
            phase.totalBytes > 0L -> (phase.totalBytes * (parsed.percent / 100.0)).toLong()
            else -> 0L
        }
        phase.downloadedBytes = max(phase.downloadedBytes, parsedBytes.coerceAtMost(phase.totalBytes.takeIf { it > 0L } ?: Long.MAX_VALUE))
        phase.percent = max(
            phase.percent,
            if (phase.totalBytes > 0L) (phase.downloadedBytes * 100.0 / phase.totalBytes).toFloat()
            else parsed.percent,
        ).coerceIn(0f, 100f)

        val plannedTotal = plan?.totalBytes ?: 0L
        val discoveredTotal = phases.values.sumOf { it.totalBytes }
        val total = max(initialTotalBytes, max(plannedTotal, discoveredTotal))
        val observedDownloaded = phases.values.sumOf { it.downloadedBytes }
        if (resumeOffset == null) {
            val phaseIndex = phase.planIndex
            var expectedBefore = if (phaseIndex != null) plan?.phaseTotals?.take(phaseIndex)?.sum() ?: 0L else 0L
            val activePlan = plan
            if (activePlan != null && !activePlan.hasCompleteTotal && phaseIndex != null) {
                // 等权未知阶段：从已持久化总百分比反推当前流在快照时已完成的字节。
                val count = activePlan.phaseTotals.size.coerceAtLeast(1)
                val phasePercentAtSnapshot =
                    (initialPercentSnapshot * count - phaseIndex * 100f).coerceIn(0f, 100f)
                val currentBytesAtSnapshot =
                    if (phase.totalBytes > 0L) (phase.totalBytes * phasePercentAtSnapshot / 100f).toLong() else 0L
                expectedBefore = (initialDownloadedBytes - currentBytesAtSnapshot).coerceAtLeast(0L)
            } else if (phaseIndex != null && phaseIndex > 0 && expectedBefore == 0L && phase.totalBytes > 0L) {
                // 分流总量已知但各流计划大小未知时，可由完整分母减去当前流推回恢复基线。
                val completeTotal = max(plan?.totalBytes ?: 0L, initialTotalBytes)
                expectedBefore = (completeTotal - phase.totalBytes).coerceAtLeast(0L)
            }
            val trackedBefore = if (phaseIndex != null) {
                phases.values.filter { it !== phase && (it.planIndex ?: Int.MAX_VALUE) < phaseIndex }
                    .sumOf { it.downloadedBytes }
            } else 0L
            resumeOffset = if (phaseIndex == 0 || expectedBefore > 0L) {
                (expectedBefore - trackedBefore).coerceAtLeast(0L).coerceAtMost(initialDownloadedBytes)
            } else {
                (initialDownloadedBytes - observedDownloaded).coerceAtLeast(0L)
            }
        }
        val downloaded = max(initialDownloadedBytes, observedDownloaded + (resumeOffset ?: 0L))
            .let { if (total > 0L) it.coerceAtMost(total) else it }
        val activePlan = plan
        val rawPercent = when {
            activePlan != null && !activePlan.hasCompleteTotal && activePlan.phaseTotals.size > 1 -> {
                val weights = FloatArray(activePlan.phaseTotals.size)
                phases.values.forEach { value ->
                    value.planIndex?.takeIf { it in weights.indices }?.let { index ->
                        weights[index] = max(weights[index], value.percent)
                    }
                }
                phase.planIndex?.let { currentIndex ->
                    if (initialDownloadedBytes > 0L) {
                        for (index in 0 until currentIndex) weights[index] = 100f
                    }
                }
                if (phases.size == 1 && phases.values.first().planIndex == null) {
                    phases.values.first().percent
                } else weights.sum() / weights.size
            }
            total > 0L -> (downloaded * 100.0 / total).toFloat()
            else -> parsed.percent
        }.coerceIn(0f, 99.5f)
        val percent = max(lastPercent, rawPercent)
        lastPercent = percent

        val speed = parsed.speed.takeIf { it > 0L } ?: fallbackSpeed.coerceAtLeast(0L)
        val eta = when {
            total > downloaded && speed > 0L -> ((total - downloaded) / speed).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            parsed.etaSeconds != null -> parsed.etaSeconds
            fallbackEta >= 0 -> fallbackEta
            else -> -1
        }
        return AggregatedProgress(percent, downloaded, total, speed, eta)
    }
}
