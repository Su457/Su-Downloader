package com.su.downloader.engine

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.su.downloader.data.model.AppConfig

/** 将与下载一致的国内直连规则应用到应用内登录 WebView。 */
object WebViewProxyPolicy {
    private const val TAG = "WebViewProxyPolicy"

    fun apply(context: Context, config: AppConfig) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            Log.w(TAG, "当前 WebView 不支持代理覆盖")
            return
        }
        val executor = ContextCompat.getMainExecutor(context)
        val controller = ProxyController.getInstance()
        if (!config.proxyEnabled) {
            controller.clearProxyOverride(executor) {}
            return
        }

        val proxyUrl = runCatching { ProxyPolicy.endpoint(config).webViewUrl }
            .getOrElse { "http://invalid.proxy:1" }
        val builder = ProxyConfig.Builder()
            .addProxyRule(proxyUrl)
            .bypassSimpleHostnames()
        ProxyPolicy.webViewBypassRules().forEach(builder::addBypassRule)
        controller.setProxyOverride(builder.build(), executor) {}
    }
}
