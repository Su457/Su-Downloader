package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewProxyPolicyTest {
    private val proxyConfig = AppConfig(
        proxyEnabled = true,
        proxyType = "socks5",
        proxyUrl = "127.0.0.1:2080",
    )

    private class FakeBackend(
        var supported: Boolean = true,
        var setGate: CompletableDeferred<Unit>? = null,
        var clearGate: CompletableDeferred<Unit>? = null,
        val setEntered: CompletableDeferred<Unit> = CompletableDeferred(),
        val clearEntered: CompletableDeferred<Unit> = CompletableDeferred(),
    ) : WebViewProxyPolicy.ProxyBackend {
        val supportChecks = AtomicInteger(0)
        val setCalls = CopyOnWriteArrayList<WebViewProxyPolicy.ProxySpec>()
        val clearCalls = AtomicInteger(0)

        override fun isSupported(): Boolean {
            supportChecks.incrementAndGet()
            return supported
        }

        override suspend fun setProxyOverride(spec: WebViewProxyPolicy.ProxySpec) {
            setCalls += spec
            setEntered.complete(Unit)
            setGate?.await()
        }

        override suspend fun clearProxyOverride() {
            clearCalls.incrementAndGet()
            clearEntered.complete(Unit)
            clearGate?.await()
        }
    }

    private suspend fun waitUntil(timeoutMs: Long = 2_000L, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(10)
        }
    }

    @After
    fun tearDown() {
        WebViewProxyPolicy.resetForTest()
    }

    @Test
    fun `startup config change and direct check never touch WebView backend`() = runBlocking {
        val backend = FakeBackend()
        WebViewProxyPolicy.setBackendForTest(backend)

        WebViewProxyPolicy.onConfigChanged(proxyConfig)
        WebViewProxyPolicy.awaitReadyForDirect()

        assertEquals(0, backend.supportChecks.get())
        assertTrue(backend.setCalls.isEmpty())
        assertEquals(0, backend.clearCalls.get())
    }

    @Test
    fun `acquire applies proxy with updated bypass rules and direct waits for release clear`() = runBlocking {
        val clearGate = CompletableDeferred<Unit>()
        val backend = FakeBackend(clearGate = clearGate)
        WebViewProxyPolicy.setBackendForTest(backend)

        val token = WebViewProxyPolicy.acquireProxyLease(proxyConfig)
        assertEquals(1, backend.setCalls.size)
        assertEquals("socks5://127.0.0.1:2080", backend.setCalls.single().proxyUrl)
        assertTrue(backend.setCalls.single().bypassRules.contains("bytegoofy.com"))
        assertTrue(backend.setCalls.single().bypassRules.contains("*.bytegoofy.com"))
        assertFalse(backend.setCalls.single().bypassRules.contains("ibytedtos.com"))

        WebViewProxyPolicy.releaseProxyLease(token)
        withTimeout(2_000L) { backend.clearEntered.await() }

        val directWait = async(Dispatchers.Default) { WebViewProxyPolicy.awaitReadyForDirect() }
        delay(50)
        assertFalse(directWait.isCompleted)

        clearGate.complete(Unit)
        withTimeout(2_000L) { directWait.await() }
        assertEquals(1, backend.clearCalls.get())
    }

    @Test
    fun `invalid proxy address keeps failing closed instead of going direct`() = runBlocking {
        val backend = FakeBackend()
        WebViewProxyPolicy.setBackendForTest(backend)

        val invalid = proxyConfig.copy(proxyUrl = "http://:99999")
        val token = WebViewProxyPolicy.acquireProxyLease(invalid)

        assertEquals(1, backend.setCalls.size)
        assertEquals("http://invalid.proxy:1", backend.setCalls.single().proxyUrl)
        WebViewProxyPolicy.releaseProxyLease(token)
        waitUntil { backend.clearCalls.get() == 1 }
    }

    @Test
    fun `overlapping leases only clear after last unique token is released`() = runBlocking {
        val backend = FakeBackend()
        WebViewProxyPolicy.setBackendForTest(backend)

        val first = WebViewProxyPolicy.acquireProxyLease(proxyConfig)
        val second = WebViewProxyPolicy.acquireProxyLease(proxyConfig)
        assertEquals(1, backend.setCalls.size)

        WebViewProxyPolicy.releaseProxyLease(first)
        WebViewProxyPolicy.releaseProxyLease(first)
        delay(50)
        assertEquals(0, backend.clearCalls.get())

        WebViewProxyPolicy.releaseProxyLease(second)
        waitUntil { backend.clearCalls.get() == 1 }
    }

    @Test
    fun `cancelling acquire releases lease and clears proxy once set finishes`() = runBlocking {
        val setGate = CompletableDeferred<Unit>()
        val backend = FakeBackend(setGate = setGate)
        WebViewProxyPolicy.setBackendForTest(backend)

        val acquireJob = async(Dispatchers.Default) {
            WebViewProxyPolicy.acquireProxyLease(proxyConfig)
        }
        withTimeout(2_000L) { backend.setEntered.await() }
        acquireJob.cancel()
        delay(30)
        setGate.complete(Unit)

        waitUntil { backend.clearCalls.get() == 1 }
    }

    @Test
    fun `config change updates active lease and clears when proxy is disabled`() = runBlocking {
        val backend = FakeBackend()
        WebViewProxyPolicy.setBackendForTest(backend)

        val token = WebViewProxyPolicy.acquireProxyLease(proxyConfig)
        val updated = proxyConfig.copy(proxyType = "http", proxyUrl = "127.0.0.1:7890")
        WebViewProxyPolicy.onConfigChanged(updated)
        waitUntil { backend.setCalls.size == 2 }
        assertEquals("http://127.0.0.1:7890", backend.setCalls[1].proxyUrl)

        WebViewProxyPolicy.onConfigChanged(updated.copy(proxyEnabled = false))
        waitUntil { backend.clearCalls.get() == 1 }

        WebViewProxyPolicy.releaseProxyLease(token)
        delay(50)
        assertEquals(1, backend.clearCalls.get())
    }

    @Test
    fun `direct check does not clear proxy held by active overseas login lease`() = runBlocking {
        val backend = FakeBackend()
        WebViewProxyPolicy.setBackendForTest(backend)

        val token = WebViewProxyPolicy.acquireProxyLease(proxyConfig)
        WebViewProxyPolicy.awaitReadyForDirect()
        assertEquals(0, backend.clearCalls.get())

        WebViewProxyPolicy.releaseProxyLease(token)
        waitUntil { backend.clearCalls.get() == 1 }
    }
}
