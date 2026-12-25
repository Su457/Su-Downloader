package com.su.downloader.platform

import com.su.downloader.SuApp
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val MAX_BATCH_URLS = 20

internal enum class BatchLinkStatus { PENDING, PARSING, ENQUEUED, FAILED, CANCELLED }

internal data class BatchLinkItem(
    val url: String,
    val status: BatchLinkStatus = BatchLinkStatus.PENDING,
    val title: String = "",
    val error: String = "",
)

internal data class BatchParseState(
    val token: String = "",
    val items: List<BatchLinkItem> = emptyList(),
) {
    val links = items.associate { it.url to it.status }
    val total = items.size
    val currentUrl = items.firstOrNull { it.status == BatchLinkStatus.PARSING }?.url.orEmpty()
    val active = items.any { it.status == BatchLinkStatus.PARSING || it.status == BatchLinkStatus.PENDING }
    val succeeded = links.values.count { it == BatchLinkStatus.ENQUEUED }
    val failed = links.values.count { it == BatchLinkStatus.FAILED }
    val completed = succeeded + failed
    val summary = "$succeeded 条已加入队列" + if (failed > 0) "，$failed 条失败" else ""
}

/** One application-wide runner. The state describes the active or most recently completed batch. */
internal class BatchParseCoordinator(
    private val scope: CoroutineScope,
    private val start: (String) -> Unit,
    private val finish: (String) -> Unit,
    private val notifyResult: (BatchParseState) -> Unit,
    private val cancelProcess: (String) -> Unit = YdlEngine::cancelParseProcess,
    private val parseAndEnqueue: suspend Attempt.(String, Map<String, Any?>) -> Unit,
) {
    class Attempt(val processId: String) {
        var title = ""
    }

    constructor(app: SuApp) : this(
        scope = app.appScope + Dispatchers.Main.immediate,
        start = { DownloadService.startParsing(app, autoDownload = true, token = it) },
        finish = { DownloadService.finishParsing(it) },
        notifyResult = { result ->
            try {
                DownloadService.notifyParsingResult(
                    app, success = result.succeeded > 0, message = result.summary,
                    isShare = true, title = "批量链接处理完成",
                )
            } catch (_: SecurityException) {
                // Notification permission can be revoked while parsing.
            }
        },
        parseAndEnqueue = { url, options ->
            val pid = processId
            val task = withContext(Dispatchers.IO) {
                DownloadActions(app, isShare = true).prepareBatchTask(url, options, pid)
            }
            currentCoroutineContext().ensureActive()
            // Once handed to the queue, let admission finish and count it even if Stop is tapped.
            withContext(NonCancellable) { SuApp.queueManager.addTaskAndWait(task) }
            title = task.title
        },
    )

    private val serial = Mutex()
    private val progress = MutableStateFlow(BatchParseState())
    val state: StateFlow<BatchParseState> = progress.asStateFlow()

    // Accessed on the platform thread. Waiting batches only acquire ownership inside the lock.
    private var activeJob: Job? = null
    private var processId: String? = null

    fun cancel() {
        val job = activeJob?.takeIf { it.isActive } ?: return
        val pid = processId
        job.cancel()
        if (pid != null) cancelProcess(pid)
    }

    fun clear() {
        if (!progress.value.active) progress.value = BatchParseState()
    }

    fun enqueueAll(urls: List<String>, options: Map<String, Any?> = emptyMap()): Int {
        val links = urls.asSequence().distinct().take(MAX_BATCH_URLS).toList()
        require(links.isNotEmpty()) { "请选择至少一个链接" }
        val shared = options.toMap()
        val token = "batch-${UUID.randomUUID()}"
        // Start while the caller is foreground, even if an earlier batch still owns the mutex.
        scope.ensureActive()
        start(token)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                serial.withLock {
                    runBatch(token, links, shared)
                }
            } finally {
                finish(token)
            }
        }
        return links.size
    }

    private suspend fun runBatch(token: String, links: List<String>, options: Map<String, Any?>) {
        val items = links.map { BatchLinkItem(it) }.toMutableList()
        activeJob = currentCoroutineContext()[Job]
        try {
            for ((index, url) in links.withIndex()) {
                currentCoroutineContext().ensureActive()
                val attempt = Attempt(YdlEngine.newParseProcessId())
                processId = attempt.processId
                items[index] = BatchLinkItem(url, BatchLinkStatus.PARSING)
                progress.value = BatchParseState(token, items.toList())
                items[index] = try {
                    parseAndEnqueue(attempt, url, options)
                    BatchLinkItem(url, BatchLinkStatus.ENQUEUED, title = attempt.title)
                } catch (e: Exception) {
                    // Extractor timeouts can also be CancellationExceptions.
                    currentCoroutineContext().ensureActive()
                    BatchLinkItem(url, BatchLinkStatus.FAILED, error = YdlEngine.cleanError(e.message))
                }
                processId = null
                progress.value = BatchParseState(token, items.toList())
            }
            currentCoroutineContext().ensureActive()
            notifyResult(progress.value)
        } finally {
            processId = null
            activeJob = null
            if (progress.value.token == token && progress.value.active) {
                progress.value = BatchParseState(token, items.map {
                    when (it.status) {
                        BatchLinkStatus.PENDING, BatchLinkStatus.PARSING -> it.copy(status = BatchLinkStatus.CANCELLED)
                        else -> it
                    }
                })
            }
        }
    }
}
