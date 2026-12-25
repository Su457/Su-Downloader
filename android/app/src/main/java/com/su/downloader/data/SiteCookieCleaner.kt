package com.su.downloader.data

import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal data class WebCookieKey(val host: String, val path: String, val name: String)

internal object SiteCookieCleaner {
    // 按站点删除会扩展至整个注册域。仅内置站点可以这样做，自定义域名不能波及兄弟站点。
    suspend fun clear(site: String?, roots: List<String>?, keys: List<WebCookieKey>): Boolean =
        withContext(Dispatchers.Main.immediate) {
            try {
                withTimeoutOrNull(10_000L) {
                    val manager = CookieManager.getInstance()
                    val complete = when {
                        site == null -> {
                            suspendCancellableCoroutine<Unit> { done ->
                                manager.removeAllCookies { done.resume(Unit) }
                            }
                            val storage = WebStorage.getInstance()
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                                suspendCancellableCoroutine<Unit> { done ->
                                    WebStorageCompat.deleteBrowsingData(storage) { done.resume(Unit) }
                                }
                            } else {
                                storage.deleteAllData()
                            }
                            true
                        }
                        roots != null && WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA) -> {
                            for (root in roots) suspendCancellableCoroutine<Unit> { done ->
                                WebStorageCompat.deleteBrowsingDataForSite(WebStorage.getInstance(), root) {
                                    done.resume(Unit)
                                }
                            }
                            true
                        }
                        else -> {
                            expireKnownCookies(manager, roots, keys)
                            false
                        }
                    }
                    withContext(Dispatchers.IO) { manager.flush() }
                    complete
                } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 本地文件已更新。让界面提示用户检查网页会话，绝不扩大到全局清理。
                false
            }
        }

    private suspend fun expireKnownCookies(manager: CookieManager, roots: List<String>?, keys: List<WebCookieKey>) {
        val targets = keys.toMutableSet()
        // 旧版 WebView 可能没有导出真实的 host-only 属性，补查登录轮询会访问的域名。
        for (root in roots.orEmpty()) {
            for (host in listOf(root, "www.$root")) {
                manager.getCookie("https://$host/")?.split(';')?.forEach { pair ->
                    targets += WebCookieKey(host, "/", pair.substringBefore('=').trim())
                }
            }
        }
        for ((host, path, name) in targets) {
            if (name.isBlank() || !path.startsWith('/') || (name + path).any { it == ';' || it.isISOControl() }) continue
            val expired = "$name=; Max-Age=0; Path=$path; Secure; HttpOnly"
            for (suffix in listOf("", "; Domain=$host")) {
                suspendCancellableCoroutine<Unit> { done ->
                    manager.setCookie("https://$host/", expired + suffix) { done.resume(Unit) }
                }
            }
        }
    }
}
