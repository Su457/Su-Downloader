package com.su.downloader.engine

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/** One local log line per parse. Never include URLs, work IDs, page text or exception messages. */
internal class DouyinParseTiming(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val foreground: () -> Long = { WebViewWarmUp.foregroundSession },
    private val warmUp: () -> String = { WebViewWarmUp.status },
) {
    private val number = sequence.incrementAndGet()
    private val start = now()
    private val session = foreground()
    private val initialWarmUp = warmUp()
    private var phase = "engineWait"
    private var since = start
    private val durations = StringBuilder()
    private val attempts = mutableListOf<WebAttempt>()

    fun begin(name: String) {
        val time = now()
        durations.append(" ${phase}Ms=${time - since}")
        since = time
        phase = name
    }

    fun startWeb(route: String): WebAttempt {
        begin(route)
        return WebAttempt(route, now, warmUp()).also { attempts.add(it) }
    }

    fun summary(result: String): String {
        val end = now()
        val uninterrupted = session != 0L && session == foreground()
        return buildString {
            append("parse=$number result=$result route=$phase totalMs=${end - start}")
            append(" foregroundOnly=$uninterrupted warmUp=$initialWarmUp")
            append(durations)
            append(" ${phase}Ms=${end - since}")
            for (attempt in attempts) append(" ${attempt.summary()}")
        }
    }

    /** Native offsets start at the attempt. nav* offsets start at the final document's navigation. */
    internal class WebAttempt(
        private val route: String,
        private val now: () -> Long,
        private val warmUp: String,
    ) {
        private val start = now()
        private val offsets = linkedMapOf<String, Long>()
        private var polls = 0
        private var source = "unknown"
        private var reloads = 0
        private var reloadReason: String? = null
        private var earlyFailReason: String? = null
        private var preReloadDiag: String? = null
        private var lastDiag: String? = null
        var outcome = "error"

        // Cancellation can finish off the main thread while the last WebView callback is returning.
        @Synchronized
        fun mark(name: String) {
            offsets.getOrPut(name) { now() - start }
        }

        @Synchronized
        fun poll() {
            if (++polls == 1) mark("firstPoll")
        }

        @Synchronized
        fun markReload(reason: String) {
            reloads++
            reloadReason = when (reason) {
                "noTargetAfterFinish", "noFinish", "pendingAfterFinish", "offTargetPage", "silentVerifyShell" -> reason
                else -> "other"
            }
            mark("reload")
        }

        @Synchronized
        fun markEarlyFail(reason: String) {
            earlyFailReason = when (reason) {
                "offTargetAfterReload", "noTargetAfterReload", "noFinishAfterReload" -> reason
                else -> "other"
            }
            mark("earlyFail")
        }

        // Only fixed whitelists and bounded numbers. Never store URLs, work IDs, or page text.
        @Synchronized
        fun recordDiagnostic(slot: String, stats: JSONObject?) {
            if (stats == null) return
            val page = when (val value = stats.optString("page")) {
                "video_match", "video_other", "note_match", "note_other", "home", "verify", "login", "other" -> value
                else -> "unknown"
            }
            val ready = when (val value = stats.optString("ready")) {
                "loading", "interactive", "complete" -> value
                else -> "unknown"
            }
            val player = when (val value = stats.optString("player")) {
                "none", "match", "other", "no_id" -> value
                else -> "unknown"
            }
            val verify = when (val value = stats.optString("verify")) {
                "none", "iframe", "route", "dom" -> value
                else -> "none"
            }
            val detail = when (val value = stats.optString("detail")) {
                "none", "pending", "done" -> value
                else -> "none"
            }
            fun bounded(key: String, max: Int): Int {
                val raw = stats.optLong(key, -1L)
                return if (raw in 0L..max.toLong()) raw.toInt() else 0
            }
            val router = bounded("router", 2)
            val render = bounded("render", 2)
            val videos = bounded("videos", 9)
            val videoSrc = bounded("videoSrc", 1)
            val detailCount = bounded("detailCount", 9)
            val vw = bounded("vw", 10_000)
            val vh = bounded("vh", 10_000)
            val formatted = "page:$page,ready:$ready,player:$player,router:$router,render:$render," +
                "videos:$videos,videoSrc:$videoSrc,verify:$verify,detail:$detail:$detailCount,vp:${vw}x${vh}"
            if (slot == "preReload") preReloadDiag = formatted else lastDiag = formatted
        }

        // Page-provided values are untrusted. Accept only fixed labels and bounded numbers.
        @Synchronized
        fun pageMetrics(stats: JSONObject?) {
            if (stats == null) return
            source = when (val value = stats.optString("source")) {
                "player", "router", "render" -> value
                else -> "unknown"
            }
            for (key in listOf("response", "dom", "detailStart", "detailEnd", "sample")) {
                val value = stats.optLong(key, -1)
                if (value in 0L..600_000L) offsets["nav" + key.replaceFirstChar { it.uppercase() }] = value
            }
        }

        @Synchronized
        fun summary(): String = buildString {
            append("[$route=$outcome warmUp=$warmUp polls=$polls source=$source")
            for ((key, value) in offsets) append(" ${key}AtMs=$value")
            if (reloads > 0) {
                append(" reloads=$reloads")
                reloadReason?.let { append(" reloadReason=$it") }
            }
            earlyFailReason?.let { append(" earlyFail=$it") }
            preReloadDiag?.let { append(" preReloadDiag=$it") }
            lastDiag?.let { append(" diag=$it") }
            append(']')
        }
    }

    private companion object {
        val sequence = AtomicLong()
    }
}
