package com.su.downloader.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.su.downloader.data.model.AppConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/**
 * 配置存储(DataStore),键名与桌面版 config/config.json 对应,
 * 外观/通知为安卓端新增分组。
 */
class ConfigStore(private val context: Context) {

    object Keys {
        val onboardingCompleted = booleanPreferencesKey("app.onboarding_completed")
        val notificationTipPending = booleanPreferencesKey("app.notification_tip_pending")
        val completionTipPending = booleanPreferencesKey("app.completion_tip_pending")
        val migrationTipDismissed = booleanPreferencesKey("app.migration_tip_dismissed")
        val updateChannel = stringPreferencesKey("app.update_channel")
        val defaultDirectory = stringPreferencesKey("download.default_directory")
        val storageMode = stringPreferencesKey("download.storage_mode")
        val customTreeUri = stringPreferencesKey("download.custom_tree_uri")
        val usePublicStorage = booleanPreferencesKey("download.use_public_storage")
        val defaultQuality = stringPreferencesKey("download.default_quality")
        val defaultFormat = stringPreferencesKey("download.default_format")
        val defaultContentType = stringPreferencesKey("download.default_content_type")
        val autoUpdateYtdlp = booleanPreferencesKey("engine.auto_update_ytdlp")
        val maxConcurrent = intPreferencesKey("download.max_concurrent")
        val retries = intPreferencesKey("download.retries")
        val autoClassify = booleanPreferencesKey("download.auto_classify")
        val conflictAction = stringPreferencesKey("download.conflict_action")
        val rateLimit = stringPreferencesKey("download.rate_limit")
        val subtitleDownload = booleanPreferencesKey("subtitles.download")
        val subtitleEmbed = booleanPreferencesKey("subtitles.embed")
        val subtitleLanguage = stringPreferencesKey("subtitles.language")
        val proxyEnabled = booleanPreferencesKey("network.proxy_enabled")
        val proxyType = stringPreferencesKey("network.proxy_type")
        val proxyUrl = stringPreferencesKey("network.proxy_url")
        val wifiOnly = booleanPreferencesKey("network.wifi_only")
        val mobileDataWarnMb = intPreferencesKey("network.mobile_data_warn_mb")
        val autoResumeOnNetwork = booleanPreferencesKey("network.auto_resume_on_network")
        val douyinParseMode = stringPreferencesKey("engine.douyin_parse_mode")
        val ytDlpArgs = stringPreferencesKey("advanced.yt_dlp_args")
        val appLanguage = stringPreferencesKey("appearance.language")
        val themeMode = stringPreferencesKey("appearance.theme_mode")
        val themePreset = intPreferencesKey("appearance.theme_preset")
        val dynamicColor = booleanPreferencesKey("appearance.dynamic_color")
        val themeSeed = intPreferencesKey("appearance.theme_seed")
        val themeColors = stringPreferencesKey("appearance.theme_colors")
        val colorStyle = stringPreferencesKey("appearance.color_style")
        val glassMode = stringPreferencesKey("appearance.glass_mode")
        val pureBlack = booleanPreferencesKey("appearance.pure_black")
        val tabAnimation = stringPreferencesKey("appearance.tab_animation")
        val textScale = stringPreferencesKey("appearance.text_scale")
        val notifyOnComplete = booleanPreferencesKey("notify.complete")
        val persistentProgress = booleanPreferencesKey("notify.persistent")
        val clipboardAutoDetect = booleanPreferencesKey("privacy.clipboard_auto_detect")
        val saveHistory = booleanPreferencesKey("privacy.save_history")
        val shareMode = stringPreferencesKey("share.mode")
    }

    val config: Flow<AppConfig> = context.dataStore.data.map { p ->
        // Legacy MP3 content is an audio task. Resolve mismatched backups without rewriting them.
        val content = when (val saved = p[Keys.defaultContentType]) {
            "MP3" -> "AUDIO"
            else -> saved ?: "VIDEO"
        }
        AppConfig(
            updateChannel = p[Keys.updateChannel]?.takeIf { it in AppConfig.UPDATE_CHANNELS } ?: "stable",
            onboardingCompleted = AppConfig.resolveOnboardingCompleted(
                p[Keys.onboardingCompleted], hasAnyExistingPrefs = p.asMap().isNotEmpty(),
            ),
            notificationTipPending = p[Keys.notificationTipPending] ?: false,
            completionTipPending = p[Keys.completionTipPending] ?: false,
            migrationTipDismissed = p[Keys.migrationTipDismissed] ?: false,
            defaultDirectory = p[Keys.defaultDirectory] ?: "Download/Su Downloader",
            storageMode = AppConfig.resolveStorageMode(p[Keys.storageMode], p[Keys.usePublicStorage]),
            customTreeUri = p[Keys.customTreeUri].orEmpty(),
            defaultQuality = p[Keys.defaultQuality] ?: "best",
            defaultFormat = AppConfig.resolveFormat(content == "AUDIO", p[Keys.defaultFormat]),
            defaultContentType = content,
            autoUpdateYtdlp = p[Keys.autoUpdateYtdlp] ?: false,
            maxConcurrent = (p[Keys.maxConcurrent] ?: 2).coerceIn(1, 10),
            retries = (p[Keys.retries] ?: 3).coerceIn(0, 20),
            autoClassify = p[Keys.autoClassify] ?: true,
            conflictAction = p[Keys.conflictAction] ?: "rename",
            rateLimit = p[Keys.rateLimit] ?: "",
            subtitleDownload = p[Keys.subtitleDownload] ?: false,
            subtitleEmbed = p[Keys.subtitleEmbed] ?: true,
            subtitleLanguage = p[Keys.subtitleLanguage] ?: "zh-Hans,en",
            proxyEnabled = p[Keys.proxyEnabled] ?: false,
            proxyType = p[Keys.proxyType] ?: "http",
            proxyUrl = p[Keys.proxyUrl] ?: "",
            wifiOnly = p[Keys.wifiOnly] ?: false,
            mobileDataWarnMb = p[Keys.mobileDataWarnMb]?.takeIf { it in 0..10240 } ?: 100,
            autoResumeOnNetwork = p[Keys.autoResumeOnNetwork] ?: true,
            douyinParseMode = p[Keys.douyinParseMode]?.takeIf {
                it in setOf(AppConfig.DOUYIN_PARSE_MODE_HD, AppConfig.DOUYIN_PARSE_MODE_FAST)
            } ?: AppConfig.DOUYIN_PARSE_MODE_FAST,
            ytDlpArgs = p[Keys.ytDlpArgs] ?: "",
            appLanguage = p[Keys.appLanguage]?.takeIf { it in AppConfig.APP_LANGUAGES } ?: "system",
            themeMode = p[Keys.themeMode] ?: "system",
            themePreset = p[Keys.themePreset] ?: 0,
            dynamicColor = p[Keys.dynamicColor] ?: false,
            themeSeed = p[Keys.themeSeed],
            themeColors = p[Keys.themeColors] ?: "[]",
            colorStyle = p[Keys.colorStyle] ?: "vivid",
            glassMode = p[Keys.glassMode] ?: "standard",
            pureBlack = p[Keys.pureBlack] ?: false,
            tabAnimation = p[Keys.tabAnimation] ?: "fade",
            textScale = p[Keys.textScale] ?: "1.0",
            notifyOnComplete = p[Keys.notifyOnComplete] ?: true,
            persistentProgress = p[Keys.persistentProgress] ?: true,
            clipboardAutoDetect = p[Keys.clipboardAutoDetect] ?: true,
            saveHistory = p[Keys.saveHistory] ?: true,
            shareMode = p[Keys.shareMode]?.takeIf { it in AppConfig.SHARE_MODES } ?: "sheet",
        )
    }

    suspend fun update(transform: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { prefs ->
            // A first directory choice must not turn a fresh install into a legacy profile.
            if (prefs.asMap().isEmpty()) prefs[Keys.onboardingCompleted] = false
            transform(prefs)
        }
    }
}

// ConfigStore.update sets an explicit false for a clean install. Missing on older profiles means done.
internal fun markFirstDownload(prefs: androidx.datastore.preferences.core.MutablePreferences) {
    val keys = ConfigStore.Keys
    if (prefs[keys.onboardingCompleted] != false) return
    prefs[keys.onboardingCompleted] = true
    prefs[keys.notificationTipPending] = true
    prefs[keys.completionTipPending] = true
}
