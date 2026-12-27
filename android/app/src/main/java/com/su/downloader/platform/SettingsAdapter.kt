package com.su.downloader.platform

import androidx.datastore.preferences.core.MutablePreferences
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.model.AppConfig

internal fun validatedShareMode(value: Any?): String {
    require(value is String && value in AppConfig.SHARE_MODES) { "无效的系统分享方式" }
    return value
}

internal suspend fun updateSetting(store: ConfigStore, key: String, value: Any?) {
    store.update(updateSetting(key, value))
}

internal fun updateSetting(key: String, value: Any?): (MutablePreferences) -> Unit =
    { prefs ->
        when (key) {
            "updateChannel" -> {
                require(value is String && value in AppConfig.UPDATE_CHANNELS) { "无效的应用更新通道" }
                prefs[ConfigStore.Keys.updateChannel] = value
            }
            "onboardingCompleted" -> {
                prefs[ConfigStore.Keys.onboardingCompleted] = requireNotNull(value as? Boolean) { "设置值必须为开关" }
            }
            "notificationTipPending", "completionTipPending", "migrationTipDismissed" -> {
                val tip = when (key) {
                    "notificationTipPending" -> ConfigStore.Keys.notificationTipPending
                    "completionTipPending" -> ConfigStore.Keys.completionTipPending
                    else -> ConfigStore.Keys.migrationTipDismissed
                }
                prefs[tip] = requireNotNull(value as? Boolean) { "设置值必须为开关" }
            }
            "shareMode" -> prefs[ConfigStore.Keys.shareMode] = validatedShareMode(value)
            "defaultDirectory" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected.isNotBlank()) { "保存目录不能为空" }
                prefs[ConfigStore.Keys.defaultDirectory] = selected
            }
            "usePublicStorage" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.usePublicStorage] = selected
                prefs[ConfigStore.Keys.storageMode] = if (selected) "public" else "private"
            }
            "storageMode" -> {
                val mode = value as? String ?: error("无效的保存位置")
                require(mode in setOf("public", "private", "custom"))
                require(mode != "custom" || !prefs[ConfigStore.Keys.customTreeUri].isNullOrBlank()) { "请先选择目录" }
                prefs[ConfigStore.Keys.storageMode] = mode
                prefs[ConfigStore.Keys.usePublicStorage] = mode == "public"
            }
            "defaultQuality" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("best","2160","1440","1080","720","480")) { "无效选项" }
                prefs[ConfigStore.Keys.defaultQuality] = selected
            }
            "defaultFormat" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in AppConfig.FORMAT_CHOICES) { "无效选项" }
                prefs[ConfigStore.Keys.defaultFormat] = selected
            }
            "defaultContentType" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("VIDEO","VIDEO_SUBS","AUDIO","MP3")) { "无效选项" }
                prefs[ConfigStore.Keys.defaultContentType] = selected
            }
            "autoUpdateYtdlp" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.autoUpdateYtdlp] = selected
            }
            "maxConcurrent" -> {
                val selected = (value as? Number)?.toInt() ?: error("设置值必须为整数")
                require(selected in 1..10) { "数值超出允许范围" }
                prefs[ConfigStore.Keys.maxConcurrent] = selected
            }
            "retries" -> {
                val selected = (value as? Number)?.toInt() ?: error("设置值必须为整数")
                require(selected in 0..20) { "数值超出允许范围" }
                prefs[ConfigStore.Keys.retries] = selected
            }
            "autoClassify" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.autoClassify] = selected
            }
            "conflictAction" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("rename","overwrite","skip")) { "无效选项" }
                prefs[ConfigStore.Keys.conflictAction] = selected
            }
            "rateLimit" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                prefs[ConfigStore.Keys.rateLimit] = selected
            }
            "subtitleDownload" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.subtitleDownload] = selected
            }
            "subtitleEmbed" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.subtitleEmbed] = selected
            }
            "subtitleLanguage" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                prefs[ConfigStore.Keys.subtitleLanguage] = selected
            }
            "wifiOnly" -> prefs[ConfigStore.Keys.wifiOnly] =
                requireNotNull(value as? Boolean) { "设置值必须为开关" }
            "autoResumeOnNetwork" -> prefs[ConfigStore.Keys.autoResumeOnNetwork] =
                requireNotNull(value as? Boolean) { "设置值必须为开关" }
            "mobileDataWarnMb" -> {
                require(value is Int && value in 0..10240) { "提醒阈值须为 0 至 10240 之间的整数" }
                prefs[ConfigStore.Keys.mobileDataWarnMb] = value
            }
            "proxyEnabled" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.proxyEnabled] = selected
            }
            "proxyType" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("http","https","socks4","socks5")) { "无效选项" }
                prefs[ConfigStore.Keys.proxyType] = selected
            }
            "proxyUrl" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                prefs[ConfigStore.Keys.proxyUrl] = selected
            }
            "douyinParseMode" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("hd", "fast")) { "无效选项" }
                prefs[ConfigStore.Keys.douyinParseMode] = selected
            }
            "ytDlpArgs" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                prefs[ConfigStore.Keys.ytDlpArgs] = selected
            }
            "appLanguage" -> {
                require(value is String && value in AppConfig.APP_LANGUAGES) { "无效的应用语言" }
                prefs[ConfigStore.Keys.appLanguage] = value
            }
            "themeMode" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("system","light","dark")) { "无效选项" }
                prefs[ConfigStore.Keys.themeMode] = selected
            }
            "themePreset" -> {
                val selected = (value as? Number)?.toInt() ?: error("设置值必须为整数")
                prefs[ConfigStore.Keys.themePreset] = selected
            }
            "dynamicColor" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.dynamicColor] = selected
            }
            "themeSeed" -> {
                val selected = (value as? Number)?.toInt() ?: error("设置值必须为整数")
                prefs[ConfigStore.Keys.themeSeed] = selected
            }
            "themeColors" -> {
                val selected = requireNotNull(value as? String)
                val colors = org.json.JSONArray(selected)
                require(colors.length() in 1..32) { "最多保存 32 个颜色" }
                for (i in 0 until colors.length()) require(colors.getLong(i) in 0L..0xFFFFFFFFL)
                prefs[ConfigStore.Keys.themeColors] = selected
            }
            "colorStyle" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("vivid","tinted","soft","monochrome")) { "无效选项" }
                prefs[ConfigStore.Keys.colorStyle] = selected
            }
            "glassMode" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("none","standard","ultra")) { "无效选项" }
                prefs[ConfigStore.Keys.glassMode] = selected
            }
            "pureBlack" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.pureBlack] = selected
            }
            "tabAnimation" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require(selected in setOf("fade","slide")) { "无效选项" }
                prefs[ConfigStore.Keys.tabAnimation] = selected
            }
            "textScale" -> {
                val selected = requireNotNull(value as? String) { "设置值必须为文本" }
                require((selected.toDoubleOrNull() ?: 0.0) in 0.85..1.4) { "字号超出范围" }
                prefs[ConfigStore.Keys.textScale] = selected
            }
            "clipboardAutoDetect", "saveHistory" -> {
                val pref = if (key == "clipboardAutoDetect") ConfigStore.Keys.clipboardAutoDetect
                    else ConfigStore.Keys.saveHistory
                prefs[pref] = requireNotNull(value as? Boolean) { "设置值必须为开关" }
            }
            "notifyOnComplete" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.notifyOnComplete] = selected
            }
            "persistentProgress" -> {
                val selected = requireNotNull(value as? Boolean) { "设置值必须为开关" }
                prefs[ConfigStore.Keys.persistentProgress] = selected
            }
            else -> error("未知设置项")
        }
    }
