package com.su.downloader.platform

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchParseCoordinatorTest {
    @Test fun stopCancelsOnlyTheCurrentProcessAndLeavesAcceptedTasksAlone() = runBlocking {
        val queued = mutableListOf<String>()
        val processes = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        val finished = CompletableDeferred<String>()
        val gate = CompletableDeferred<Unit>()
        val runner = BatchParseCoordinator(
            this, {}, { finished.complete(it) }, { error("unexpected result") },
            cancelProcess = { stopped.add(it) },
        ) { url, _ ->
            processes.add(processId)
            if (url == "second") gate.await()
            queued.add(url)
            title = "Title $url"
        }
        runner.enqueueAll(listOf("first", "second", "third"))
        runner.clear()
        val active = runner.state.value
        assertTrue(active.active)
        assertEquals(3, active.total)
        assertEquals(1, active.completed)
        assertEquals("second", active.currentUrl)
        runner.cancel()
        runner.cancel()
        assertEquals(active.token, finished.await())
        assertEquals(2, processes.distinct().size)
        assertEquals(listOf(processes.last()), stopped)
        assertEquals(listOf("first"), queued)
        val result = runner.state.value
        assertFalse(result.active)
        assertEquals("", result.currentUrl)
        assertEquals(1, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals("Title first", result.items.first().title)
        val rows = result.toUi()["items"] as List<*>
        assertEquals(listOf("enqueued", "cancelled", "cancelled"), rows.map { (it as Map<*, *>)["status"] })
        runner.clear()
        assertEquals(BatchParseState(), runner.state.value)
        assertEquals(listOf("first"), queued)
    }

    @Test fun everyLinkReceivesTheSubmittedOptionsEvenIfTheDraftChanges() = runBlocking {
        val draft = mutableMapOf<String, Any?>(
            "contentType" to "VIDEO_SUBS", "format" to "mkv", "quality" to "720", "directory" to "Download/Test",
        )
        val expected = draft.toMap()
        val seen = mutableListOf<Map<String, Any?>>()
        val runner = BatchParseCoordinator(this, {}, {}, {}) { _, options ->
            draft.clear()
            seen.add(options)
        }
        runner.enqueueAll(listOf("one", "two"), options = draft)
        assertEquals(listOf(expected, expected), seen)
        assertEquals(expected, batchOptions(expected))
        assertEquals(2, runner.state.value.completed)
        runner.clear()
        assertEquals(0, runner.state.value.total)
    }

    @Test fun manualLinksAndOptionsRequireValidCompleteValues() {
        val urls = listOf("https://b23.tv/A", "https://example.com/v?sig=a+b%3D")
        assertEquals(urls, extractManualLinks("作品 ${urls.first()}\n${urls.last()}，${urls.first()}"))
        assertEquals(listOf("https://example.com/foo"), extractManualLinks("example.com/foo"))
        for (raw in listOf("https://localhost/a", "file:///a", "see https://example.com", "https://127.0.0.1")) {
            assertEquals(null, publicHttpUrl(raw))
        }
        for (invalid in listOf(mapOf("format" to "exe"), mapOf("quality" to 720),
            mapOf("filename" to "same"), mapOf("directory" to "../other"))) {
            assertThrows(IllegalArgumentException::class.java) { batchOptions(invalid) }
        }
    }

    @Test fun overlappingSubmissionsRunInOrderWithOneServiceTokenPerBatch() = runBlocking {
        val started = mutableListOf<String>()
        val finished = mutableListOf<String>()
        val reports = mutableListOf<BatchParseState>()
        val order = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        coroutineScope {
            val runner = BatchParseCoordinator(
                this, { started.add(it) }, { finished.add(it) }, { reports.add(it) },
            ) { url, _ ->
                active++
                peak = maxOf(peak, active)
                order.add(url)
                gate.await()
                yield()
                active--
            }
            assertEquals(2, runner.enqueueAll(listOf("a", "b")))
            assertEquals(2, runner.enqueueAll(listOf("c", "d")))
            assertEquals(2, started.distinct().size)
            assertTrue(finished.isEmpty())
            assertEquals(listOf("a"), order)
            assertEquals(BatchLinkStatus.PARSING, runner.state.value.links["a"])
            assertEquals(BatchLinkStatus.PENDING, runner.state.value.links["b"])
            gate.complete(Unit)
        }
        assertEquals(1, peak)
        assertEquals(listOf("a", "b", "c", "d"), order)
        assertEquals(started, finished)
        assertEquals(started, reports.map { it.token })
        assertEquals(listOf(2, 2), reports.map { it.succeeded })
    }

    @Test fun brokenLinkDoesNotAbortLaterLinksOrDuplicateTheSummary() = runBlocking {
        val reports = mutableListOf<BatchParseState>()
        val seen = mutableListOf<String>()
        val runner = BatchParseCoordinator(this, {}, {}, { reports.add(it) }) { url, options ->
            assertEquals("720", options["quality"])
            seen.add(url)
            if (url == "bad") error("unavailable")
        }
        val count = runner.enqueueAll(listOf("one", "bad", "one", "two"), mapOf("quality" to "720"))
        assertEquals(3, count)
        assertEquals(listOf("one", "bad", "two"), seen)
        val result = reports.single()
        assertEquals(result, runner.state.value)
        assertEquals(2, result.succeeded)
        assertEquals(1, result.failed)
        assertEquals("unavailable", result.items[1].error)
        assertEquals(BatchLinkStatus.FAILED, result.links["bad"])
        assertEquals(BatchLinkStatus.ENQUEUED, result.links["two"])
        assertEquals("2 条已加入队列，1 条失败", result.summary)
    }

    @Test fun takesFirstTwentyDistinctLinks() = runBlocking {
        val seen = mutableListOf<String>()
        val runner = BatchParseCoordinator(this, {}, {}, {}) { url, _ -> seen.add(url) }
        val urls = (1..25).map { "https://b23.tv/$it" }
        assertEquals(20, runner.enqueueAll(urls.take(5) + urls))
        assertEquals(urls.take(20), seen)
        assertEquals("20 条已加入队列", runner.state.value.summary)
    }

    @Test fun cancellingActiveAndWaitingBatchesReleasesBothTokens() = runBlocking {
        val parent = Job()
        val started = mutableSetOf<String>()
        val finished = mutableSetOf<String>()
        val gate = CompletableDeferred<Unit>()
        val runner = BatchParseCoordinator(
            CoroutineScope(coroutineContext + parent),
            { started.add(it) }, { finished.add(it) }, { throw AssertionError("cancelled batch reported") },
        ) { _, _ -> gate.await() }
        runner.enqueueAll(listOf("a"))
        runner.enqueueAll(listOf("b"))
        parent.cancelAndJoin()
        assertEquals(2, started.size)
        assertEquals(started, finished)
    }
}
