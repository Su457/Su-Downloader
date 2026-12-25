package com.su.downloader.platform

import android.content.Context
import android.os.Build
import com.su.downloader.data.model.MediaKind
import androidx.core.app.NotificationManagerCompat
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig

internal fun shouldAutoDownloadShare(
    config: AppConfig,
    urls: List<String>,
    accepted: Boolean,
    sdk: Int,
    hasWritePermission: Boolean,
): Boolean = config.shareMode == "quick" && urls.size == 1 && !accepted &&
    (sdk >= 29 || !config.usePublicStorage || hasWritePermission)

/** At most one submission per incoming share. All calls are on the platform thread. */
internal class ShareSession(
    private val context: Context,
    val urls: List<String>,
    alreadyAccepted: Boolean = false,
) {
    val actions = DownloadActions(context, isShare = true)
    var accepted = alreadyAccepted
        private set

    fun snapshot(config: AppConfig): Map<String, Any> {
        val manager = NotificationManagerCompat.from(context)
        val notifications = manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
            manager.getNotificationChannel(SuApp.CHANNEL_PROGRESS)?.importance != android.app.NotificationManager.IMPORTANCE_NONE)
        val kind = actions.parsing.value.parsed?.mediaKind
        val directory = when (config.storageMode) {
            "private" -> "应用专属目录 · ${config.defaultDirectory}"
            "custom" -> "自定义目录 · ${android.net.Uri.decode(config.customTreeUri.substringAfterLast('/'))}"
            else -> when {
                kind in setOf(MediaKind.LIVE_PHOTO, MediaKind.MIXED_MEDIA, MediaKind.MIXED_GALLERY) ->
                    "公共相册 · DCIM/Su Downloader"
                kind in setOf(MediaKind.GALLERY, MediaKind.GIF, MediaKind.ANIMATED_GIF) ->
                    "公共相册 · Pictures/Su Downloader"
                kind != MediaKind.MULTI_VIDEO && config.defaultContentType in setOf("AUDIO", "MP3") ->
                    "公共音乐 · Music/Su Downloader"
                kind == null -> "公共媒体目录 · 按媒体类型保存到 Su Downloader"
                else -> "公共相册 · Movies/Su Downloader"
            }
        }
        return mapOf("urls" to urls, "notifications" to notifications,
            "mode" to config.shareMode, "shareMode" to config.shareMode,
            "directory" to directory, "accepted" to accepted)
    }

    fun preview(url: String, hd: Boolean) {
        check(!accepted) { "分享已处理" }
        val state = actions.parsing.value
        require(url in urls || url == state.url || (hd && url == state.parsed?.webpageUrl)) {
            "请选择分享中的作品链接"
        }
        actions.parse(url, autoDownload = false, forceDouyinHd = hd)
    }

    fun download(url: String): Boolean {
        if (accepted) return true
        require(url in urls) { "请选择分享中的作品链接" }
        actions.parse(url, autoDownload = true)
        accepted = true
        return true
    }

    fun downloadAll(selectedUrls: List<String>): Int {
        check(!accepted) { "分享已处理" }
        require(selectedUrls.isNotEmpty() && selectedUrls.all { it in urls }) { "请选择分享中的作品链接" }
        return SuApp.instance.batchParseCoordinator.enqueueAll(selectedUrls.distinct()).also { accepted = true }
    }

    suspend fun enqueue(options: Map<String, Any?>, generation: Long): String {
        check(!accepted) { "分享已处理" }
        return actions.enqueue(options, generation).also { accepted = true }
    }

    fun close() {
        if (!accepted) actions.stop()
    }
}
