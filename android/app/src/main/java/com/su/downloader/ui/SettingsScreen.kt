package com.su.downloader.ui

import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.RuleFolder
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import com.su.downloader.engine.ProxyPolicy
import com.su.downloader.engine.YdlEngine
import com.su.downloader.ui.components.GlassCard
import com.su.downloader.ui.components.SectionLabel
import com.su.downloader.ui.theme.ThemePresets
import kotlinx.coroutines.launch

private val ConfigKeys = com.su.downloader.data.ConfigStore.Keys

/** 页面 04 · 设置 */
@Composable
fun SettingsScreen(
    onOpenLogin: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
) {
    val config by SuApp.configStore.config.collectAsState(initial = AppConfig())
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    fun save(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        scope.launch { SuApp.configStore.update(block) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(bottom = 130.dp),
    ) {
        Text(
            "设置",
            fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 22.dp, top = 14.dp, bottom = 8.dp),
        )
        Column(
            Modifier.padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---------- 下载 ----------
            SectionLabel("下载")
            GlassCard {
                Column {
                    SettingSwitch(
                        icon = Icons.Outlined.RuleFolder,
                        name = "保存到公共 Download",
                        sub = effectiveDirLabel(config),
                        checked = config.usePublicStorage,
                    ) { want ->
                        if (want && Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        android.net.Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            }
                        }
                        save { it[ConfigKeys.usePublicStorage] = want }
                    }
                    SettingSlider(
                        icon = Icons.Outlined.Download,
                        name = "并发任务数",
                        value = config.maxConcurrent.toFloat(),
                        valueRange = 1f..10f,
                        steps = 8,
                        valueLabel = "${config.maxConcurrent}",
                    ) { v -> save { it[ConfigKeys.maxConcurrent] = v.toInt() } }
                    SettingSlider(
                        icon = Icons.Outlined.Bolt,
                        name = "失败重试次数",
                        value = config.retries.toFloat(),
                        valueRange = 0f..20f,
                        steps = 19,
                        valueLabel = "${config.retries}",
                    ) { v -> save { it[ConfigKeys.retries] = v.toInt() } }
                    SettingSwitch(
                        icon = Icons.Outlined.Layers,
                        name = "站点自动分类",
                        sub = "按来源网站建子文件夹",
                        checked = config.autoClassify,
                    ) { v -> save { it[ConfigKeys.autoClassify] = v } }
                    SettingSelect(
                        icon = Icons.Outlined.Speed,
                        name = "下载限速",
                        selected = config.rateLimit.ifBlank { "none" },
                        options = listOf(
                            "none" to "不限速", "512K" to "512KB/s", "1M" to "1MB/s",
                            "2M" to "2MB/s", "5M" to "5MB/s", "10M" to "10MB/s",
                        ),
                    ) { v -> save { it[ConfigKeys.rateLimit] = if (v == "none") "" else v } }
                    SettingSelect(
                        icon = Icons.Outlined.RuleFolder,
                        name = "文件冲突策略",
                        selected = config.conflictAction,
                        options = AppConfig.CONFLICT_CHOICES,
                    ) { v -> save { it[ConfigKeys.conflictAction] = v } }
                    SettingSelect(
                        icon = Icons.Outlined.Download,
                        name = "默认画质",
                        selected = config.defaultQuality,
                        options = AppConfig.QUALITY_CHOICES.map { it to (AppConfig.QUALITY_LABELS[it] ?: it) },
                    ) { v -> save { it[ConfigKeys.defaultQuality] = v } }
                    SettingSelect(
                        icon = Icons.Outlined.MusicNote,
                        name = "默认格式",
                        selected = config.defaultFormat,
                        options = AppConfig.FORMAT_CHOICES.map { it to it.uppercase() },
                    ) { v -> save { it[ConfigKeys.defaultFormat] = v } }
                    SettingSelect(
                        icon = Icons.Outlined.Download,
                        name = "默认下载内容",
                        selected = config.defaultContentType,
                        options = com.su.downloader.data.model.DownloadType.entries.map { it.name to it.label },
                    ) { v -> save { it[ConfigKeys.defaultContentType] = v } }
                }
            }

            // ---------- 字幕 ----------
            SectionLabel("字幕")
            GlassCard {
                Column {
                    SettingSwitch(
                        icon = Icons.Outlined.Subtitles,
                        name = "嵌入字幕",
                        sub = "选「视频+字幕」时封进视频文件(MP4/MKV/WebM 软字幕轨)",
                        checked = config.subtitleEmbed,
                    ) { v -> save { it[ConfigKeys.subtitleEmbed] = v } }
                    SettingSwitch(
                        icon = Icons.Outlined.Subtitles,
                        name = "同时保留独立字幕文件",
                        sub = "嵌入开启时额外保留一份 .srt/.vtt",
                        checked = config.subtitleDownload,
                    ) { v -> save { it[ConfigKeys.subtitleDownload] = v } }
                    SettingInput(
                        icon = Icons.Outlined.Language,
                        name = "字幕语言",
                        placeholder = "zh-Hans,en",
                        value = config.subtitleLanguage,
                    ) { v -> save { it[ConfigKeys.subtitleLanguage] = v } }
                }
            }

            // ---------- 网络与认证 ----------
            SectionLabel("网络与认证")
            GlassCard {
                Column {
                    SettingSwitch(
                        icon = Icons.Outlined.Language,
                        name = "代理",
                        sub = "国内站点直连，其他站点使用代理",
                        checked = config.proxyEnabled,
                    ) { v -> save { it[ConfigKeys.proxyEnabled] = v } }
                    if (config.proxyEnabled) {
                        SettingSelect(
                            icon = Icons.Outlined.Language,
                            name = "代理类型",
                            selected = config.proxyType,
                            options = AppConfig.PROXY_CHOICES,
                        ) { v -> save { it[ConfigKeys.proxyType] = v } }
                        SettingInput(
                            icon = Icons.Outlined.Language,
                            name = "代理地址",
                            placeholder = "127.0.0.1:7890",
                            value = config.proxyUrl,
                        ) { value ->
                            val candidate = config.copy(proxyUrl = value)
                            val error = ProxyPolicy.validationError(candidate)
                            if (error == null) {
                                save { it[ConfigKeys.proxyUrl] = value }
                            } else {
                                Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
        var cookieRevision by remember { mutableStateOf(0) }
        val savedSites = remember(cookieRevision) { CookieStore.savedSites(context) }
        var confirmClearCookies by remember { mutableStateOf(false) }
        var clearingCookies by remember { mutableStateOf(false) }
                    SettingAction(
                        icon = Icons.Outlined.Cookie,
                        name = "登录账号",
                        sub = if (savedSites.isEmpty()) "未登录 · 支持 YouTube / Bilibili / X"
                        else "已登录:${savedSites.joinToString("、")}",
                        value = "前往",
                        onClick = onOpenLogin,
                    )
                    if (savedSites.isNotEmpty()) {
                        SettingAction(
                            icon = Icons.Outlined.Delete,
                            name = "清除已保存的 Cookie",
                            sub = "登出所有站点,不影响已下载文件",
                            value = "清除",
                            onClick = { confirmClearCookies = true },
                        )
                    }
                    if (confirmClearCookies) {
                        AlertDialog(
                            onDismissRequest = { if (!clearingCookies) confirmClearCookies = false },
                            title = { Text("清除 Cookie") },
                            text = { Text("将删除所有站点的登录凭证,需要时可重新在内置浏览器登录。") },
                            confirmButton = {
                                TextButton(
                                    enabled = !clearingCookies,
                                    onClick = {
                                        clearingCookies = true
                                        CookieStore.clear(context) {
                                            cookieRevision++
                                            clearingCookies = false
                                            confirmClearCookies = false
                                        }
                                    },
                                ) { Text(if (clearingCookies) "清除中…" else "清除", color = Color(0xFFFF919C)) }
                            },
                            dismissButton = {
                                TextButton(
                                    enabled = !clearingCookies,
                                    onClick = { confirmClearCookies = false },
                                ) { Text("取消") }
                            },
                        )
                    }
                    SettingInput(
                        icon = Icons.Outlined.Terminal,
                        name = "yt-dlp 高级参数",
                        placeholder = "--no-mtime",
                        value = config.ytDlpArgs,
                    ) { v -> save { it[ConfigKeys.ytDlpArgs] = v } }
                }
            }

            // ---------- 外观(主题调色) ----------
            SectionLabel("外观")
            GlassCard {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column {
                        Text("主题模式", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Row(
                            Modifier.padding(top = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("dark" to "深色", "light" to "浅色", "system" to "跟随系统").forEach { (v, label) ->
                                SelectPill(label, config.themeMode == v) { save { it[ConfigKeys.themeMode] = v } }
                            }
                        }
                    }
                    RowSwitch(
                        name = "动态取色(Material You)",
                        sub = if (Build.VERSION.SDK_INT >= 31) "跟随系统壁纸配色" else "需要 Android 12 及以上",
                        checked = config.dynamicColor,
                        enabled = Build.VERSION.SDK_INT >= 31,
                    ) { v -> save { it[ConfigKeys.dynamicColor] = v } }
                    Column {
                        Text("主题色", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Row(
                            Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            ThemePresets.forEachIndexed { index, preset ->
                                val selected = index == config.themePreset && !config.dynamicColor
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(listOf(preset.primary, preset.tertiary)))
                                        .border(
                                            width = if (selected) 3.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.onSurface else Color.White.copy(alpha = 0.25f),
                                            shape = CircleShape,
                                        )
                                        .clickable { save { it[ConfigKeys.themePreset] = index } },
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 引擎 ----------
            SectionLabel("引擎")
            GlassCard {
                Column {
                    SettingSwitch(
                        icon = Icons.Outlined.Terminal,
                        name = "启动时自动更新 yt-dlp",
                        sub = "联网时后台静默升级,修复站点解析变化",
                        checked = config.autoUpdateYtdlp,
                    ) { v -> save { it[ConfigKeys.autoUpdateYtdlp] = v } }
                    SettingEngine(config)
                    SettingRow(
                        icon = Icons.Outlined.Movie,
                        name = "FFmpeg",
                        sub = "内置,用于合并 / 转码 / 嵌入字幕",
                    ) {
                        Text("内置", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // ---------- 通知 ----------
            SectionLabel("通知")
            GlassCard {
                Column {
                    SettingSwitch(
                        icon = Icons.Outlined.Notifications,
                        name = "下载完成通知",
                        checked = config.notifyOnComplete,
                    ) { v -> save { it[ConfigKeys.notifyOnComplete] = v } }
                    SettingSwitch(
                        icon = Icons.Outlined.Notifications,
                        name = "后台进度常驻通知",
                        sub = "前台服务,息屏继续下载",
                        checked = config.persistentProgress,
                    ) { v -> save { it[ConfigKeys.persistentProgress] = v } }
                }
            }

            Text(
            "Su Downloader v1.6.0 · 与 Windows 桌面版同源 · 仅限个人使用",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun SettingEngine(config: AppConfig) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        version = runCatching { YdlEngine.versionName(context) }.getOrNull()
    }
    SettingRow(
        icon = Icons.Outlined.Terminal,
        name = "版本",
        sub = "内置运行时,可在线升级",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(version ?: "…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(
                onClick = {
                    updating = true
                    scope.launch {
                        val outcome = runCatching { YdlEngine.update(context, config) }
                        val result = outcome.getOrNull()
                        message = outcome.fold(
                            onSuccess = { if (it != null) "已更新到 $it" else "已是最新版本" },
                            onFailure = { "更新失败：${it.message.orEmpty().ifBlank { "代理或网络连接异常" }}" },
                        )
                        version = runCatching { YdlEngine.versionName(context) }.getOrNull()
                        updating = false
                    }
                },
                enabled = !updating,
            ) { Text(if (updating) "更新中…" else "检查更新", fontSize = 12.sp) }
        }
    }
    if (message != null) {
        Text(
            message!!, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 62.dp, bottom = 10.dp),
        )
    }
}

// ---------- 通用设置行 ----------

@Composable
private fun SettingRow(
    icon: ImageVector,
    name: String,
    sub: String? = null,
    trailing: @Composable () -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
            }
            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                Text(name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                if (sub != null) {
                    Text(
                        sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            trailing()
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 62.dp)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
        )
    }
}

@Composable
private fun SettingSwitch(
    icon: ImageVector,
    name: String,
    sub: String? = null,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    SettingRow(icon, name, sub) {
        Switch(
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
private fun RowSwitch(name: String, sub: String?, checked: Boolean, enabled: Boolean = true, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (sub != null) {
                Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = { if (enabled) onChecked(it) },
            enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
private fun SettingSelect(
    icon: ImageVector,
    name: String,
    sub: String? = null,
    selected: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.first == selected }?.second ?: selected
    SettingRow(icon, name, sub) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.clickable { open = true },
        ) {
            Text(currentLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.AutoMirrored.Outlined.ArrowForwardIos, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(11.dp))
        }
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(name) },
            text = {
                Column {
                    options.forEach { (value, label) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(value)
                                    open = false
                                }
                                .padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(17.dp).clip(CircleShape)
                                    .background(if (value == selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
                            )
                            Text(label, Modifier.padding(start = 12.dp), fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun SettingInput(
    icon: ImageVector,
    name: String,
    placeholder: String,
    value: String,
    onCommit: (String) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value) }
    Column {
        SettingRow(icon, name, null) {
            TextButton(onClick = { onCommit(text.trim()) }) { Text("保存", fontSize = 12.sp) }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(placeholder, fontSize = 12.sp) },
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp),
            shape = RoundedCornerShape(11.dp),
            colors = com.su.downloader.ui.components.glassTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 62.dp, end = 15.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun SettingSlider(
    icon: ImageVector,
    name: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: String,
    onChange: (Float) -> Unit,
) {
    SettingRow(icon, name, null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = valueRange,
                steps = steps,
                modifier = Modifier.width(130.dp),
            )
            Text(valueLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun SettingAction(
    icon: ImageVector,
    name: String,
    sub: String?,
    value: String,
    onClick: () -> Unit,
) {
    SettingRow(icon, name, sub) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.clickable { onClick() },
        ) {
            Text(value, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.AutoMirrored.Outlined.ArrowForwardIos, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(11.dp))
        }
    }
}

@Composable
private fun SelectPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Box(
        Modifier
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
            )
            .clickable { onClick() }
            .padding(horizontal = 15.dp, vertical = 8.dp),
    ) {
        Text(
            label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun effectiveDirLabel(config: AppConfig): String =
    if (config.usePublicStorage) "公共 Download/Su Downloader(未授权时回退应用目录)"
    else "应用专属目录(文件管理器可见)"
