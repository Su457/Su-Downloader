package com.su.downloader.data.model

/**
 * 应用配置,分组与键名镜像桌面版 config/config.json,
 * usePublicStorage / appearance / notify 分组为安卓端新增。
 */
data class AppConfig(
    // download
    val defaultDirectory: String = "Download/Su Downloader",
    val storageMode: String = "public",
    val customTreeUri: String = "",
    val defaultQuality: String = "best",
    val defaultFormat: String = "mp4",
    /** 新建任务的默认下载内容:VIDEO / VIDEO_SUBS / AUDIO / MP3 */
    val defaultContentType: String = "VIDEO",
    val autoUpdateYtdlp: Boolean = false,
    val maxConcurrent: Int = 2,
    val retries: Int = 3,
    // 与用户桌面版配置一致:默认按站点分类建文件夹
    val autoClassify: Boolean = true,
    val conflictAction: String = "rename",
    val rateLimit: String = "",
    // subtitles(安卓端嵌入默认开启:选「视频+字幕」即封进视频,对齐用户预期)
    val subtitleDownload: Boolean = false,
    val subtitleEmbed: Boolean = true,
    val subtitleLanguage: String = "zh-Hans,en",
    // network
    val proxyEnabled: Boolean = false,
    val proxyType: String = "http",
    val proxyUrl: String = "",
    // advanced
    val douyinParseMode: String = DOUYIN_PARSE_MODE_FAST,
    val ytDlpArgs: String = "",
    // appearance
    val themeMode: String = "system",
    val themePreset: Int = 0,
    val dynamicColor: Boolean = false,
    // Flutter appearance additions; existing keys remain readable by the old UI.
    val themeSeed: Int? = null,
    val themeColors: String = "[]",
    val colorStyle: String = "vivid",
    val glassMode: String = "standard",
    val pureBlack: Boolean = false,
    val tabAnimation: String = "fade",
    val textScale: String = "1.0",
    // notify
    val notifyOnComplete: Boolean = true,
    val persistentProgress: Boolean = true,
    // privacy
    val clipboardAutoDetect: Boolean = true,
    val saveHistory: Boolean = true,
    val shareMode: String = "sheet",
    val onboardingCompleted: Boolean = false,
    val notificationTipPending: Boolean = false,
    val completionTipPending: Boolean = false,
    val migrationTipDismissed: Boolean = false,
    val updateChannel: String = "stable",
    val wifiOnly: Boolean = false,
    val mobileDataWarnMb: Int = 100,
    val autoResumeOnNetwork: Boolean = true,
    val appLanguage: String = "system",
) {
    val usePublicStorage: Boolean get() = storageMode == "public"

    companion object {
        val APP_LANGUAGES = setOf("system", "zh", "en")
        val SHARE_MODES = setOf("sheet", "preview", "quick")
        val UPDATE_CHANNELS = setOf("stable", "prerelease")

        fun resolveOnboardingCompleted(explicit: Boolean?, hasAnyExistingPrefs: Boolean): Boolean =
            explicit ?: hasAnyExistingPrefs

        fun resolveStorageMode(mode: String?, legacy: Boolean?): String =
            mode?.takeIf { it in setOf("public", "private", "custom") }
                ?: if (legacy == false) "private" else "public"

        const val DOUYIN_PARSE_MODE_HD = "hd"
        const val DOUYIN_PARSE_MODE_FAST = "fast"
        val DOUYIN_PARSE_MODE_CHOICES = listOf(
            DOUYIN_PARSE_MODE_FAST to "极速优先（720p）",
            DOUYIN_PARSE_MODE_HD to "高清优先",
        )
        val QUALITY_CHOICES = listOf("best", "2160", "1440", "1080", "720", "480")
        val QUALITY_LABELS = mapOf(
            "best" to "自动最佳", "2160" to "2160p (4K)", "1440" to "1440p (2K)",
            "1080" to "1080p", "720" to "720p", "480" to "480p",
        )
        private val videoFormats = listOf("mp4", "mkv", "webm")
        private val audioFormats = listOf("mp3", "flac")
        val FORMAT_CHOICES = videoFormats + audioFormats

        fun resolveFormat(audio: Boolean, format: String?): String {
            val formats = if (audio) audioFormats else videoFormats
            return format?.lowercase()?.takeIf { it in formats } ?: formats.first()
        }

        val CONFLICT_CHOICES = listOf("rename" to "自动重命名", "overwrite" to "覆盖", "skip" to "跳过")
        val PROXY_CHOICES = listOf("http" to "HTTP", "https" to "HTTPS", "socks4" to "SOCKS4", "socks5" to "SOCKS5")
        val THEME_PRESETS = listOf("蓝紫(默认)", "青碧", "翡翠绿", "樱粉", "落日橙", "绯红", "琥珀金", "灰蓝")
    }
}
