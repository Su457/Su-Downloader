package com.su.downloader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressAggregatorTest {

    @Test
    fun `parses selected stream plan without losing unknown slots`() {
        val known = ProgressOutputParser.parsePlan(
            "__SU_DOWNLOAD_PLAN__94371840|10485760|0|137|140|137+140",
        )!!
        assertEquals(listOf(94371840L, 10485760L), known.phaseTotals)
        assertEquals(104857600L, known.totalBytes)
        assertEquals(listOf("137", "140"), known.phaseIds)

        val unknown = ProgressOutputParser.parsePlan(
            "__SU_DOWNLOAD_PLAN__0|0|104857600|137|140|137+140",
        )!!
        assertEquals(listOf(0L, 0L), unknown.phaseTotals)
        assertEquals(104857600L, unknown.totalBytes)
        assertTrue(unknown.hasCompleteTotal)

        val fullyUnknown = ProgressOutputParser.parsePlan(
            "__SU_DOWNLOAD_PLAN__0|0|0|137|140|137+140",
        )!!
        assertFalse(fullyUnknown.hasCompleteTotal)

        val partialOverall = ProgressOutputParser.parsePlan(
            "__SU_DOWNLOAD_PLAN__90|0|90|137|140|137+140",
        )!!
        assertFalse(partialOverall.hasCompleteTotal)

        val single = ProgressOutputParser.parsePlan(
            "__SU_DOWNLOAD_PLAN__0|0|777|-|-|18",
        )!!
        assertEquals(listOf(777L), single.phaseTotals)
        assertEquals(listOf("18"), single.phaseIds)
    }

    @Test
    fun `parses structured and legacy progress variants`() {
        val structured = ProgressOutputParser.parseProgress(
            "__SU_PROGRESS__downloading|524288|1048576|65536|8|137|mp4",
        )!!
        assertEquals(50f, structured.percent, 0.001f)
        assertEquals(524288L, structured.downloadedBytes)
        assertEquals(8, structured.etaSeconds)
        assertEquals("137", structured.phaseId)
        val structuredFinished = ProgressOutputParser.parseProgress(
            "__SU_PROGRESS__finished|1048576|1048576|0|-1|137|mp4",
        )!!
        assertTrue(structuredFinished.finished)
        assertEquals(0L, structuredFinished.speed)
        assertNull(structuredFinished.etaSeconds)

        val completed = ProgressOutputParser.parseProgress(
            "[download] 100% of 159.21MiB in 00:00:07 at 21.41MiB/s",
        )!!
        assertEquals(100f, completed.percent, 0.001f)
        assertTrue(completed.totalBytes > 150L * 1024 * 1024)
        assertTrue(completed.speed > 20L * 1024 * 1024)

        val unknownEta = ProgressOutputParser.parseProgress(
            "[download] 12.5% of 512B at Unknown B/s ETA Unknown",
        )!!
        assertEquals(512L, unknownEta.totalBytes)
        assertEquals(64L, unknownEta.downloadedBytes)
        assertNull(unknownEta.etaSeconds)

        val hourEta = ProgressOutputParser.parseProgress(
            "[download] 1.0% of 1.00GiB at 1.00MiB/s ETA 01:02:03",
        )!!
        assertEquals(3723, hourEta.etaSeconds)

        val decimal = ProgressOutputParser.parseProgress("[download] 50.0% of 1.00KB at 1.00KiB/s ETA 00:01")!!
        assertEquals(1000L, decimal.totalBytes)
        assertEquals(1024L, decimal.speed)
    }

    @Test
    fun `two streams use full denominator before first stream starts`() {
        val aggregator = ProgressAggregator()
        aggregator.applyPlan(DownloadPlan(listOf(90L, 10L), 100L, listOf("137", "140")))
        aggregator.beginDestination("video.f137.mp4", "137")
        val halfVideo = aggregator.update(progress(45L, 90L, "137"))!!
        val videoDone = aggregator.update(progress(90L, 90L, "137"))!!
        aggregator.beginDestination("audio.f140.m4a", "140")
        val audioStarted = aggregator.update(progress(1L, 10L, "140"))!!
        val allDone = aggregator.update(progress(10L, 10L, "140", finished = true))!!

        assertEquals(45f, halfVideo.percent, 0.001f)
        assertEquals(90f, videoDone.percent, 0.001f)
        assertEquals(91f, audioStarted.percent, 0.001f)
        assertEquals(99.5f, allDone.percent, 0.001f)
        assertEquals(100L, allDone.totalBytes)
    }

    @Test
    fun `unknown per-stream sizes and combined format do not double count`() {
        val split = ProgressAggregator()
        split.applyPlan(DownloadPlan(listOf(0L, 0L), 100L, listOf("137", "140")))
        split.beginDestination("video.mp4", "137")
        val first = split.update(progress(90L, 90L, "137"))!!
        split.beginDestination("audio.m4a", "140")
        val second = split.update(progress(10L, 10L, "140"))!!
        assertEquals(90f, first.percent, 0.001f)
        assertEquals(100L, second.totalBytes)

        val combined = ProgressAggregator()
        combined.applyPlan(DownloadPlan(listOf(90L, 10L), 100L, listOf("137", "140")))
        combined.beginDestination("combined.mp4", "137+140")
        val result = combined.update(progress(100L, 100L, "137+140"))!!
        assertEquals(100L, result.totalBytes)
        assertEquals(100L, result.downloadedBytes)
    }

    @Test
    fun `fully unknown split plan uses phase weights instead of finishing after video`() {
        val aggregator = ProgressAggregator()
        aggregator.applyPlan(DownloadPlan(listOf(0L, 0L), 0L, listOf("137", "140"), hasCompleteTotal = false))
        val video = aggregator.update(progress(90L, 90L, "137", finished = true, extension = "mp4"))!!
        val audio = aggregator.update(progress(10L, 10L, "140", finished = true, extension = "m4a"))!!

        assertEquals(50f, video.percent, 0.001f)
        assertEquals(99.5f, audio.percent, 0.001f)
    }

    @Test
    fun `fully unknown restored plan seeds completed phases`() {
        val aggregator = ProgressAggregator(initialPercent = 50f, initialDownloadedBytes = 90L, initialTotalBytes = 90L)
        aggregator.applyPlan(DownloadPlan(listOf(0L, 0L), 0L, listOf("137", "140"), hasCompleteTotal = false))
        val audio = aggregator.update(progress(6L, 10L, "140", extension = "m4a"))!!
        val finished = aggregator.update(progress(10L, 10L, "140", finished = true, extension = "m4a"))!!

        assertEquals(80f, audio.percent, 0.001f)
        assertEquals(99.5f, finished.percent, 0.001f)
        assertTrue(finished.downloadedBytes >= audio.downloadedBytes)
    }

    @Test
    fun `same destination estimate change is not a new phase`() {
        val aggregator = ProgressAggregator()
        aggregator.beginDestination("hls.mp4")
        val before = aggregator.update(progress(5L, 10L, null))!!
        val revised = aggregator.update(progress(6L, 20L, null))!!
        assertEquals(50f, before.percent, 0.001f)
        assertEquals(50f, revised.percent, 0.001f)
        assertEquals(6L, revised.downloadedBytes)
        assertEquals(20L, revised.totalBytes)
    }

    @Test
    fun `phase id switches streams even without destination lines`() {
        val aggregator = ProgressAggregator()
        aggregator.applyPlan(DownloadPlan(listOf(90L, 10L), 100L, listOf("137", "140")))
        val video = aggregator.update(progress(90L, 90L, "137", extension = "mp4"))!!
        val audio = aggregator.update(progress(5L, 10L, "140", extension = "m4a"))!!
        assertEquals(90f, video.percent, 0.001f)
        assertEquals(95f, audio.percent, 0.001f)
        assertEquals(95L, audio.downloadedBytes)
    }

    @Test
    fun `restored snapshot advances when only current phase callbacks return`() {
        val aggregator = ProgressAggregator(initialPercent = 95f, initialDownloadedBytes = 95L, initialTotalBytes = 100L)
        aggregator.applyPlan(DownloadPlan(listOf(90L, 10L), 100L, listOf("137", "140")))
        aggregator.beginDestination("audio.m4a", "140")
        val resumed = aggregator.update(progress(6L, 10L, "140"))!!
        val finished = aggregator.update(progress(10L, 10L, "140", finished = true))!!
        assertEquals(96f, resumed.percent, 0.001f)
        assertEquals(96L, resumed.downloadedBytes)
        assertEquals(99.5f, finished.percent, 0.001f)
        assertEquals(100L, finished.downloadedBytes)
        assertEquals(100L, resumed.totalBytes)
    }

    @Test
    fun `subtitle phase is excluded and pause plan reset keeps partial media`() {
        val aggregator = ProgressAggregator()
        aggregator.applyPlan(DownloadPlan(listOf(90L, 10L), 100L, listOf("137", "140")))
        aggregator.beginDestination("title.zh-Hans.srt")
        assertNull(aggregator.update(progress(1L, 1L, null, extension = "srt")))

        aggregator.beginDestination("video.mp4", "137")
        aggregator.update(progress(90L, 90L, "137"))
        aggregator.beginDestination("audio.m4a", "140")
        val paused = aggregator.update(progress(5L, 10L, "140"))!!
        aggregator.applyPlan(DownloadPlan(listOf(90L, 10L), 100L, listOf("137", "140")))
        aggregator.beginDestination("audio.m4a", "140")
        val resumed = aggregator.update(progress(6L, 10L, "140"))!!

        assertEquals(95f, paused.percent, 0.001f)
        assertEquals(96f, resumed.percent, 0.001f)
        assertTrue(resumed.percent >= paused.percent)
    }

    @Test
    fun `boundary parser distinguishes media and subtitle destinations`() {
        assertEquals("C:/Download/file.mp4", ProgressOutputParser.parseDestination("[download] Destination: C:/Download/file.mp4"))
        assertTrue(ProgressOutputParser.isSubtitleDestination("C:/Download/file.zh-Hans.vtt.part"))
        assertFalse(ProgressOutputParser.isSubtitleDestination("C:/Download/file.mp4.part"))
        assertEquals(
            "C:/Download/file.en.vtt",
            ProgressOutputParser.parseSubtitlePath("[download] C:/Download/file.en.vtt has already been downloaded"),
        )
        assertNotNull(ProgressOutputParser.parsePlan("prefix __SU_DOWNLOAD_PLAN__1|0|1|18|-|18"))
    }

    private fun progress(
        downloaded: Long,
        total: Long,
        phaseId: String?,
        finished: Boolean = false,
        extension: String? = null,
    ) = ParsedProgressLine(
        percent = if (total > 0L) downloaded * 100f / total else 0f,
        downloadedBytes = downloaded,
        totalBytes = total,
        speed = 1L,
        etaSeconds = 1,
        phaseId = phaseId,
        extension = extension,
        finished = finished,
    )
}
