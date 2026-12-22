package com.su.downloader.engine

import android.os.Looper
import android.os.MessageQueue
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import com.su.downloader.SuApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** 首帧后等前台主线程空闲，只预热内核，不创建页面或发起解析。 */
internal class WebViewWarmUp : DefaultLifecycleObserver, MessageQueue.IdleHandler {
    override fun onResume(owner: LifecycleOwner) {
        if (++resumedOwners == 1) foregroundSession = ++sessionSequence
        if (!started) Looper.myQueue().addIdleHandler(this)
    }

    override fun onPause(owner: LifecycleOwner) {
        if (--resumedOwners == 0) foregroundSession = 0L
        Looper.myQueue().removeIdleHandler(this)
    }

    override fun queueIdle(): Boolean {
        if (started) return false
        started = true
        status = "running"
        val start = SystemClock.elapsedRealtime()
        try {
            val config = WebViewStartUpConfig.Builder(Dispatchers.IO.asExecutor()).build()
            WebViewCompat.startUpWebView(
                SuApp.instance, config,
                object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(result: WebViewStartUpResult) {
                        status = "ready"
                        Log.i(TAG, "WebView warm-up completed in ${SystemClock.elapsedRealtime() - start} ms")
                    }

                    override fun onError(error: WebViewStartupException) {
                        status = "failed"
                        Log.w(TAG, "WebView warm-up failed", error)
                    }
                },
            )
        } catch (error: RuntimeException) {
            status = "failed"
            Log.w(TAG, "Could not schedule WebView warm-up", error)
        }
        return false
    }

    companion object {
        private const val TAG = "WebViewWarmUp"
        // Lifecycle and idle callbacks run on the main thread. Activity recreation must not repeat startup.
        private var started = false
        private var resumedOwners = 0
        private var sessionSequence = 0L

        @Volatile var status = "pending"
            private set

        // Zero outside the foreground. A new session also detects a pause followed by a resume.
        @Volatile var foregroundSession = 0L
            private set
    }
}
