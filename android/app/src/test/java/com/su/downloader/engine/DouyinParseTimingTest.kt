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

    @Test
    fun `reload, early fail, and diagnostic fields are sanitized and omitted when unused`() {
        val clean = trace()
        val okAttempt = clean.startWeb("desktop")
        okAttempt.outcome = "ok"
        val cleanSummary = clean.summary("ok")
        assertFalse(cleanSummary.contains("reloads="))
        assertFalse(cleanSummary.contains("earlyFail="))
        assertFalse(cleanSummary.contains("preReloadDiag="))
        assertFalse(cleanSummary.contains("diag="))

        val trace = trace()
        val attempt = trace.startWeb("desktop")
        clock += 8000
        attempt.markReload("noTargetAfterFinish")
        attempt.recordDiagnostic(
            "preReload",
            JSONObject(
                """{
                    "page":"home",
                    "ready":"complete",
                    "player":"other",
                    "router":1,
                    "render":2,
                    "videos":2,
                    "videoSrc":1,
                    "verify":"dom",
                    "detail":"done",
                    "detailCount":3,
                    "vw":1280,
                    "vh":720,
                    "url":"https://secret.example/7123456789"
                }""",
            ),
        )
        clock += 10000
        attempt.markEarlyFail("noTargetAfterReload")
        attempt.recordDiagnostic(
            "last",
            JSONObject(
                """{
                    "page":"https://private.example",
                    "ready":"weird",
                    "player":"7123456789",
                    "router":99,
                    "render":-1,
                    "videos":12,
                    "videoSrc":5,
                    "verify":"bad",
                    "detail":"inject",
                    "detailCount":50,
                    "vw":20000,
                    "vh":-5
                }""",
            ),
        )
        val summary = trace.summary("error")
        assertTrue(summary.contains("reloadAtMs=8000"))
        assertTrue(summary.contains("earlyFailAtMs=18000"))
        assertTrue(summary.contains("reloads=1 reloadReason=noTargetAfterFinish"))
        assertTrue(summary.contains("earlyFail=noTargetAfterReload"))
        assertTrue(
            summary.contains(
                "preReloadDiag=page:home,ready:complete,player:other,router:1,render:2," +
                    "videos:2,videoSrc:1,verify:dom,detail:done:3,vp:1280x720",
            ),
        )
        assertTrue(
            summary.contains(
                "diag=page:unknown,ready:unknown,player:unknown,router:0,render:0," +
                    "videos:0,videoSrc:0,verify:none,detail:none:0,vp:0x0",
            ),
        )
        assertFalse(summary.contains("secret") || summary.contains("private") || summary.contains("7123456789"))

        val shellTrace = trace()
        val shellAttempt = shellTrace.startWeb("desktop")
        shellAttempt.markReload("silentVerifyShell")
        assertTrue(shellTrace.summary("ok").contains("reloads=1 reloadReason=silentVerifyShell"))
    }
}
