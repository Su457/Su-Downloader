package com.su.downloader.engine

import android.util.Log
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 按场景以租约管理 WebView 全局代理：
 * 仅在活跃的外网登录页持有租约时挂起 ProxyOverride，避免启动期提前拉起 Chromium
 * 及日常抖音解析 WebView 被全局代理误伤。
 */
object WebViewProxyPolicy {
    private const val TAG = "WebViewProxyPolicy"
    private const val INVALID_PROXY_FALLBACK = "http://invalid.proxy:1"
    private const val PROXY_APPLY_TIMEOUT_MS = 3_000L

    internal data class ProxySpec(
        val proxyUrl: String,
        val bypassRules: List<String>,
    )

    internal interface ProxyBackend {
        fun isSupported(): Boolean
        suspend fun setProxyOverride(spec: ProxySpec)
        suspend fun clearProxyOverride()
    }

    private object AndroidWebViewProxyBackend : ProxyBackend {
        override fun isSupported(): Boolean =
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

        override suspend fun setProxyOverride(spec: ProxySpec) {
            withContext(Dispatchers.Main.immediate) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@withContext
                val context = SuApp.instance
                val executor = ContextCompat.getMainExecutor(context)
                val builder = ProxyConfig.Builder()
                    .addProxyRule(spec.proxyUrl)
                    .bypassSimpleHostnames()
                spec.bypassRules.forEach(builder::addBypassRule)
                val proxyConfig = builder.build()
                suspendCancellableCoroutine { cont ->
                    ProxyController.getInstance().setProxyOverride(proxyConfig, executor) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }

        override suspend fun clearProxyOverride() {
            withContext(Dispatchers.Main.immediate) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@withContext
                val executor = ContextCompat.getMainExecutor(SuApp.instance)
                suspendCancellableCoroutine { cont ->
                    ProxyController.getInstance().clearProxyOverride(executor) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }
    }

    private val stateLock = Any()
    private val syncMutex = Mutex()
    private val policyScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val leaseSequence = AtomicLong(0)
    private val activeLeases = linkedSetOf<String>()

    private var latestConfig = AppConfig()
    private var overrideActive = false
    private var appliedSpec: ProxySpec? = null
    private var activeSyncJob: Job? = null
    private var lastAbortedSyncJob: Job? = null
    private var backend: ProxyBackend = AndroidWebViewProxyBackend

    /** 仅在存在活跃外网登录租约或待清理代理覆盖时触发同步，启动阶段绝不触碰 WebView。 */
    fun onConfigChanged(config: AppConfig) {
        val shouldSync = synchronized(stateLock) {
            latestConfig = config
            activeLeases.isNotEmpty() || overrideActive
        }
        if (shouldSync) scheduleSync()
    }

    /** 外网登录页申请 WebView 代理租约，并等待代理覆盖生效。 */
    suspend fun acquireProxyLease(config: AppConfig): String {
        val token = "webview-proxy-${leaseSequence.incrementAndGet()}"
        synchronized(stateLock) {
            latestConfig = config
            activeLeases += token
        }
        try {
            awaitSync()
            return token
        } catch (e: CancellationException) {
            releaseProxyLease(token)
            throw e
        }
    }

    /** 幂等释放租约；全部外网租约退出后在独立作用域异步清理代理覆盖。 */
    fun releaseProxyLease(token: String) {
        val shouldSync = synchronized(stateLock) {
            activeLeases.remove(token) && activeLeases.isEmpty() && overrideActive
        }
        if (shouldSync) scheduleSync()
    }

    /**
     * 国内 WebView（抖音解析、国内登录页）加载前调用：
     * 无租约且无进行中清理时零开销返回；正在清理时等待完成；若外网登录页正在活跃使用代理则不破坏它。
     */
    suspend fun awaitReadyForDirect() {
        val needsWait = synchronized(stateLock) {
            when {
                activeLeases.isNotEmpty() -> false
                overrideActive -> true
                activeSyncJob?.isActive == true -> true
                else -> false
            }
        }
        if (!needsWait) return
        awaitSync()
    }

    internal fun buildSpec(config: AppConfig): ProxySpec {
        val proxyUrl = runCatching { ProxyPolicy.endpoint(config).webViewUrl }
            .getOrElse { INVALID_PROXY_FALLBACK }
        return ProxySpec(proxyUrl = proxyUrl, bypassRules = ProxyPolicy.webViewBypassRules())
    }

    private fun scheduleSync(): Job = synchronized(stateLock) {
        activeSyncJob?.takeIf { it.isActive }?.let { return it }
        policyScope.launch { runSyncLoop(coroutineContext[Job]!!) }.also { activeSyncJob = it }
    }

    private suspend fun awaitSync() {
        while (true) {
            val job = scheduleSync()
            job.join()
            val done = synchronized(stateLock) {
                val desired = desiredSpecLocked()
                val settled = (desired == appliedSpec && (desired != null) == overrideActive) ||
                    (desired == null && !overrideActive)
                settled || lastAbortedSyncJob === job
            }
            if (done) return
        }
    }

    private fun desiredSpecLocked(): ProxySpec? =
        if (activeLeases.isNotEmpty() && latestConfig.proxyEnabled) buildSpec(latestConfig) else null

    private suspend fun runSyncLoop(currentJob: Job) {
        try {
            syncMutex.withLock {
                synchronized(stateLock) { lastAbortedSyncJob = null }
                while (true) {
                    var shouldReturn = false
                    var desired: ProxySpec? = null
                    var currentBackend: ProxyBackend = AndroidWebViewProxyBackend
                    synchronized(stateLock) {
                        desired = desiredSpecLocked()
                        currentBackend = backend
                        val alreadyMatches = (desired == null && !overrideActive) ||
                            (desired != null && overrideActive && desired == appliedSpec)
                        if (alreadyMatches) {
                            if (activeSyncJob === currentJob) activeSyncJob = null
                            shouldReturn = true
                        }
                    }
                    if (shouldReturn) return
                    val supported = runCatching { currentBackend.isSupported() }.getOrElse { error ->
                        synchronized(stateLock) {
                            lastAbortedSyncJob = currentJob
                            if (activeSyncJob === currentJob) activeSyncJob = null
                        }
                        runCatching { Log.w(TAG, "检查 WebView 代理支持失败: ${error.message}") }
                        return
                    }
                    if (!supported) {
                        synchronized(stateLock) {
                            lastAbortedSyncJob = currentJob
                            if (activeSyncJob === currentJob) activeSyncJob = null
                        }
                        runCatching { Log.w(TAG, "当前 WebView 不支持代理覆盖") }
                        return
                    }
                    val targetSpec = desired
                    val applied = runCatching {
                        withTimeoutOrNull(PROXY_APPLY_TIMEOUT_MS) {
                            if (targetSpec != null) currentBackend.setProxyOverride(targetSpec)
                            else currentBackend.clearProxyOverride()
                            true
                        } ?: false
                    }.getOrElse { error ->
                        runCatching { Log.w(TAG, "更新 WebView 代理覆盖失败: ${error.message}") }
                        false
                    }
                    if (!applied) {
                        synchronized(stateLock) {
                            lastAbortedSyncJob = currentJob
                            if (activeSyncJob === currentJob) activeSyncJob = null
                        }
                        runCatching { Log.w(TAG, "更新 WebView 代理覆盖超时或失败") }
                        return
                    }
                    synchronized(stateLock) {
                        overrideActive = targetSpec != null
                        appliedSpec = targetSpec
                    }
                }
            }
        } finally {
            synchronized(stateLock) {
                if (activeSyncJob === currentJob) activeSyncJob = null
            }
        }
    }

    internal fun setBackendForTest(testBackend: ProxyBackend?) {
        synchronized(stateLock) {
            backend = testBackend ?: AndroidWebViewProxyBackend
        }
    }

    internal fun resetForTest() {
        val jobToCancel = synchronized(stateLock) {
            val job = activeSyncJob
            activeSyncJob = null
            activeLeases.clear()
            latestConfig = AppConfig()
            overrideActive = false
            appliedSpec = null
            lastAbortedSyncJob = null
            backend = AndroidWebViewProxyBackend
            job
        }
        jobToCancel?.cancel()
    }
}
