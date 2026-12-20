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
        if (!started) Looper.myQueue().addIdleHandler(this)
    }

    override fun onPause(owner: LifecycleOwner) {
        Looper.myQueue().removeIdleHandler(this)
    }

    override fun queueIdle(): Boolean {
        if (started) return false
        started = true
        val start = SystemClock.elapsedRealtime()
        try {
            val config = WebViewStartUpConfig.Builder(Dispatchers.IO.asExecutor()).build()
            WebViewCompat.startUpWebView(
                SuApp.instance, config,
                object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(result: WebViewStartUpResult) {
                        Log.d(TAG, "WebView warm-up completed in ${SystemClock.elapsedRealtime() - start} ms")
                    }

                    override fun onError(error: WebViewStartupException) {
                        Log.w(TAG, "WebView warm-up failed", error)
                    }
                },
            )
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not schedule WebView warm-up", error)
        }
        return false
    }

    private companion object {
        const val TAG = "WebViewWarmUp"
        // Lifecycle and idle callbacks run on the main thread. Activity recreation must not repeat startup.
        var started = false
    }
}
