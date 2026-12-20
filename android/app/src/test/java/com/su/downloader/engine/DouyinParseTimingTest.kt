package com.su.downloader.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DouyinParseTimingTest {
    private var clock = 1000L
    private var session = 1L
    private var warmUp = "running"

    private fun trace() = DouyinParseTiming({ clock }, { session }, { warmUp })

    @Test
    fun `stage durations and relative web milestones use separate clocks`() {
        val trace = trace()
        clock += 4
        trace.begin("prepare")
        clock += 1
        trace.begin("preflight")
        clock += 120
        trace.begin("gallery")
        clock += 45
        warmUp = "ready"
        val desktop = trace.startWeb("desktop")
        clock += 7
        desktop.mark("load")
        clock += 2
        desktop.poll()
        desktop.mark("pageStart")
        clock += 450
        desktop.poll()
        desktop.mark("pageStart")
        desktop.mark("payload")
        desktop.outcome = "ok"
        val line = trace.summary("ok")
        assertTrue(line.contains("result=ok route=desktop totalMs=629 foregroundOnly=true warmUp=running"))
        assertTrue(line.contains("engineWaitMs=4 prepareMs=1 preflightMs=120 galleryMs=45 desktopMs=459"))
        assertTrue(line.contains("desktop=ok warmUp=ready polls=2"))
        assertTrue(line.contains("loadAtMs=7 firstPollAtMs=9 pageStartAtMs=9 payloadAtMs=459"))
    }

    @Test
    fun `timeouts retries and cancellation retain independent stages`() {
        val trace = trace()
        val desktop = trace.startWeb("desktop")
        desktop.poll()
        clock += 45000
        desktop.outcome = "timeout"
        val mobile = trace.startWeb("mobile")
        clock += 123
        mobile.mark("loadError")
        trace.begin("ytdlp")
        clock += 1200
        trace.begin("ytdlpAnonymous")
        clock += 33
        val line = trace.summary("cancelled")
        assertTrue(line.contains("result=cancelled route=ytdlpAnonymous totalMs=46356"))
        assertTrue(line.contains("desktopMs=45000 mobileMs=123 ytdlpMs=1200 ytdlpAnonymousMs=33"))
        assertTrue(line.contains("[desktop=timeout warmUp=running polls=1"))
        assertTrue(line.contains("[mobile=error warmUp=running polls=0 source=unknown loadErrorAtMs=123]"))
    }

    @Test
    fun `background and interrupted sessions are excluded even when the app is foreground again`() {
        val first = trace()
        session = 0
        val background = trace()
        assertTrue(first.summary("error").contains("foregroundOnly=false"))
        session = 2
        assertTrue(first.summary("ok").contains("foregroundOnly=false"))
        assertTrue(background.summary("ok").contains("foregroundOnly=false"))
        val cached = trace()
        cached.begin("parseCache")
        assertTrue(cached.summary("ok").contains("route=parseCache totalMs=0 foregroundOnly=true"))
        assertFalse(cached.summary("ok").contains("polls="))
    }

    @Test
    fun `page data cannot inject log text or expose a link`() {
        val trace = trace()
        val attempt = trace.startWeb("desktop")
        attempt.pageMetrics(JSONObject("""{"source":"https://private.example","url":"secret","dom":-1,"detailStart":1000000,"response":54}"""))
        val line = trace.summary("error")
        assertTrue(line.contains("source=unknown navResponseAtMs=54"))
        assertFalse(line.contains("private") || line.contains("secret") || line.contains("navDom") || line.contains("navDetail"))
    }

    @Test
    fun `timings are not included in download metadata`() {
        val trace = trace()
        val url = "https://www.douyin.com/video/7123456789012345678"
        val video = """{"id":"7123456789012345678","videos":[{"urls":["https://example.com/video.mp4"],"width":1080,"height":1920}]}"""
        val raw = JSONObject(video).put("timing", JSONObject("""{"source":"router","detailStart":100,"detailEnd":134}"""))
        val media = DouyinWebResolver.parsePayload(raw.toString(), url, url, timing = trace.startWeb("desktop"))
        assertEquals(DouyinWebResolver.parsePayload(video, url, url), media)
        assertTrue(trace.summary("ok").contains("source=router navDetailStartAtMs=100 navDetailEndAtMs=134"))
    }
}
