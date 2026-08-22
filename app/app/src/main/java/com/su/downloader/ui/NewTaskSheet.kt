package com.su.downloader.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.ParsedVideo
import com.su.downloader.data.model.SiteDirectories
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import com.su.downloader.ui.components.GlassCard
import com.su.downloader.ui.components.glassTextFieldColors
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 解析会话:提升为单例,关闭弹窗后解析继续在后台跑,重开弹窗直接看到结果。
 */
private object ParseSession {
    var url by androidx.compose.runtime.mutableStateOf("")
    var parsing by androidx.compose.runtime.mutableStateOf(false)
    var parseError by androidx.compose.runtime.mutableStateOf<String?>(null)
    var parsed by androidx.compose.runtime.mutableStateOf<ParsedVideo?>(null)
    /** 解析完成后按默认设置自动开始下载 */
    var autoDownloadNext by androidx.compose.runtime.mutableStateOf(false)
    var job: kotlinx.coroutines.Job? = null

    fun reset() {
        stopPrevious()
        autoDownloadNext = false
        url = ""
        parsed = null
    }

    /** 停掉正在进行的解析;不清除 autoDownloadNext(用户点了"解析并自动下载"后重开解析不受影响) */
    fun stopPrevious() {
        job?.cancel()
        com.su.downloader.engine.YdlEngine.cancelParseProcess()
        parsing = false
        parseError = null
    }

    /** 用户主动停止:连自动下载意图一起取消 */
    fun cancelParse() {
        stopPrevious()
        autoDownloadNext = false
    }
}

/** 页面 02 · 新建下载任务底部弹窗 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewTaskSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val config by SuApp.configStore.config.collectAsState(initial = AppConfig())

    val session = ParseSession
    var contentTypeSel by remember { mutableStateOf<DownloadType?>(null) }
    // 默认下载内容取设置(默认仅视频),弹窗内手动选择后以手动为准
    val contentType = contentTypeSel ?: DownloadType.from(config.defaultContentType)
    var quality by remember { mutableStateOf("") }
    var format by remember { mutableStateOf("") }
    // 自定义文件名(支持 %(title)s 等 yt-dlp 模板)与保存目录,对齐桌面版
    var customName by remember { mutableStateOf("") }
    var baseDir by remember { mutableStateOf("") }
    var editDir by remember { mutableStateOf(false) }
    LaunchedEffect(config) {
        if (quality.isEmpty()) quality = config.defaultQuality
        if (format.isEmpty()) format = config.defaultFormat
        if (baseDir.isEmpty()) baseDir = config.defaultDirectory
    }
    // 音频类型强制音频格式
    LaunchedEffect(contentType) {
        val audio = contentType == DownloadType.AUDIO || contentType == DownloadType.MP3
        if (audio && format !in listOf("mp3", "flac")) format = "mp3"
        if (!audio && format in listOf("mp3", "flac")) format = "mp4"
    }

    fun startDownload(info: ParsedVideo, autoStarted: Boolean = false) {
        val dir = if (config.autoClassify) {
            "$baseDir/${SiteDirectories.forSite(info.site)}"
        } else baseDir
        val langs = config.subtitleLanguage.split(",")
            .map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("zh-Hans", "en") }
        val filename = customName.trim().ifBlank { Formatter.safeFilename(info.title) }
        SuApp.queueManager.addTask(
            DownloadTask(
                url = info.webpageUrl,
                title = info.title,
                outputDir = dir,
                filename = filename,
                downloadType = contentType,
                quality = quality,
                fileFormat = format,
                subtitleLanguages = langs,
                site = info.site,
                thumbnail = info.thumbnail,
                conflictAction = config.conflictAction,
            ),
        )
        runCatching { DownloadService.start(context) }
        if (autoStarted) {
            android.widget.Toast.makeText(
                context, "已按默认设置开始下载:${info.title}", android.widget.Toast.LENGTH_LONG,
            ).show()
        }
        session.reset()
        onDismiss()
    }

    fun doParse() {
        if (session.url.isBlank() || session.parsing) return
        // 先停掉上一次解析(含后台仍在跑的进程);保留 autoDownloadNext 标志
        session.stopPrevious()
        // 从噪声文本中自动提取链接(对齐桌面版 extract_media_url)
        val cleaned = YdlEngine.extractMediaUrl(session.url)
        session.url = cleaned
        // 用应用级作用域:弹窗关闭后解析继续
        session.job = SuApp.instance.appScope.launch {
            session.parsing = true
            val cookieFile = CookieStore.cookieFile(context).takeIf { it.exists() }
            try {
                val result = YdlEngine.parse(cleaned, config, cookieFile)
                session.parsed = result
                customName = Formatter.safeFilename(result.title)
                // "解析并自动下载":完成后按默认设置直接开下
                if (session.autoDownloadNext) {
                    session.autoDownloadNext = false
                    startDownload(result, autoStarted = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // 用户主动停止导致的进程被杀,不算错误
                if (!isActive) return@launch
                val msg = YdlEngine.cleanError(e.message)
                val lower = msg.lowercase()
                session.parseError = when {
                    msg.contains("412") ->
                        msg + "\n提示:Bilibili 风控。到 设置→网络与认证→登录账号 打开 Bilibili 保存 Cookie(不登录也可以),或升级 yt-dlp 后重试"
                    lower.contains("fresh cookies") ->
                        msg + "\n提示:该站点要求提供 Cookie。到 设置→网络与认证→登录账号 打开对应站点,页面加载后点「保存并返回」即可(抖音无需账号)"
                    listOf(
                        "nsig", "signature", "javascript", "throttl", "not a bot", "update yt-dlp", "please update",
                    ).any { lower.contains(it) } ->
                        msg + "\n提示:可到 设置 → 引擎 → 检查更新 升级 yt-dlp 后重试"
                    else -> msg
                }
            } finally {
                session.parsing = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            // 标题 + 关闭(对齐设计稿)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("新建下载任务", fontSize = 17.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Box(Modifier.weight(1f))
                GlassIconButton(icon = {
                    Icon(Icons.Outlined.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }) { onDismiss() }
            }

            // 全宽链接输入框:粘贴按钮在框内右侧,支持长链接换行显示
            OutlinedTextField(
                value = session.url,
                onValueChange = { session.url = it },
                placeholder = { Text("粘贴视频链接,支持 yt-dlp 站点", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Outlined.Link, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingIcon = {
                    Text(
                        "粘贴",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.primaryClip?.getItemAt(0)?.text?.let { session.url = it.toString().trim() }
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                },
                singleLine = false,
                maxLines = 2,
                shape = RoundedCornerShape(13.dp),
                colors = glassTextFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            // 解析按钮 + 旁侧小按钮(解析并自动下载;解析中变为停止解析)
            val parseEnabled = session.url.isNotBlank() && !session.parsing
            val parseBg = if (parseEnabled) {
                Modifier.background(Brush.horizontalGradient(listOf(Color(0xFF6878F3), Color(0xFF9B5DE5))))
            } else {
                Modifier.background(Color(0xFF6878F3).copy(alpha = 0.35f))
            }
            val smallBg = if (session.parsing) {
                Modifier.background(Color(0xFFFF6E7D).copy(alpha = 0.18f))
            } else {
                Modifier.background(Brush.linearGradient(listOf(Color(0xFF6878F3), Color(0xFF9B5DE5))))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .then(parseBg)
                        .clickable(enabled = parseEnabled) { doParse() },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (session.parsing) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Text("正在解析…(可关闭本窗口)", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Outlined.Search, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Text("解析链接", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .then(smallBg)
                        .clickable {
                            if (session.parsing) {
                                session.cancelParse()
                            } else {
                                session.autoDownloadNext = true
                                doParse()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (session.parsing) Icons.Outlined.Close else Icons.Outlined.FileDownload,
                        contentDescription = if (session.parsing) "停止解析" else "解析并自动下载",
                        tint = if (session.parsing) Color(0xFFFF919C) else Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Text(
                if (session.parsing) "解析中…点旁边红色按钮可停止"
                else "旁侧按钮:解析完成后按默认设置自动开始下载",
                fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            session.parseError?.let {
                Text(it, color = Color(0xFFFF919C), fontSize = 12.sp, lineHeight = 17.sp)
            }

            session.parsed?.let { info ->
                GlassCard {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(138.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF2A4474), Color(0xFF5B3A8F)))),
                        ) {
                            if (info.thumbnail.isNotBlank()) {
                                val coverModel = androidx.compose.runtime.remember(info.thumbnail) {
                                    com.su.downloader.ui.components.imageRequestOf(context, info.thumbnail)
                                }
                                AsyncImage(
                                    model = coverModel,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            QualityBadge(
                                if (info.bestHeight >= 2160) "4K 可用"
                                else if (info.bestHeight >= 1440) "2K 可用"
                                else if (info.bestHeight >= 1080) "1080p"
                                else "",
                            )
                        }
                        Column(Modifier.padding(horizontal = 2.dp)) {
                            Text(info.title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "${info.uploader} · 时长 ${Formatter.humanDuration(info.duration.toInt())} · 预估 ${Formatter.humanBytes(info.estimatedSize)}",
                                fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 5.dp),
                            )
                        }
                    }
                }

                // 文件名(对齐桌面版:可自定义,支持 %(title)s 等命名模板)
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    placeholder = { Text("文件名,留空使用标题", fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(13.dp),
                    colors = glassTextFieldColors(),
                    supportingText = {
                        Text(
                            "支持 yt-dlp 模板,如 %(title)s · 第%(section_number)s集",
                            fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                ChipGroup("下载内容", DownloadType.entries.map { it.name to it.label }, contentType.name) {
                    contentTypeSel = DownloadType.from(it)
                }
                ChipGroup(
                    "画质",
                    AppConfig.QUALITY_CHOICES.map { it to (AppConfig.QUALITY_LABELS[it] ?: it) },
                    quality,
                ) { quality = it }
                ChipGroup(
                    "格式",
                    (if (contentType == DownloadType.AUDIO || contentType == DownloadType.MP3)
                        listOf("mp3", "flac") else listOf("mp4", "mkv", "webm"))
                        .map { it to it.uppercase() },
                    format,
                ) { format = it }

                // 保存位置(对齐桌面版"单任务目录":点击可改)
                GlassCard {
                    Row(
                        Modifier
                            .clickable { editDir = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            androidx.compose.material.icons.Icons.Outlined.FolderOpen, null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "保存到",
                            fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 9.dp),
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (config.autoClassify) "$baseDir/${SiteDirectories.forSite(info.site)}" else baseDir,
                            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }

                if (editDir) {
                    var dirText by remember { mutableStateOf(baseDir) }
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { editDir = false },
                        title = { Text("保存目录") },
                        text = {
                            Column {
                                Text(
                                    "相对路径,位于下载根目录下;站点自动分类会在其后追加站点子文件夹",
                                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 10.dp),
                                )
                                OutlinedTextField(
                                    value = dirText,
                                    onValueChange = { dirText = it.trimStart('/') },
                                    singleLine = true,
                                    shape = RoundedCornerShape(11.dp),
                                    colors = glassTextFieldColors(),
                                )
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                baseDir = dirText.trim().ifBlank { config.defaultDirectory }
                                editDir = false
                            }) { Text("确定") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { editDir = false }) { Text("取消") }
                        },
                    )
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF6878F3), Color(0xFF9B5DE5))))
                        .clickable { startDownload(info) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("开始下载", color = Color.White, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun QualityBadge(label: String) {
    if (label.isEmpty()) return
    Box(
        Modifier.padding(8.dp).clip(RoundedCornerShape(7.dp))
            .background(Color(0xB303060F))
            .clickable(enabled = false) {},
    ) {
        Text(
            label, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB7C4FF),
        )
    }
}

@Composable
fun ChipGroup(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column {
        Text(
            title,
            fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(label, fontSize = 12.5.sp) },
                    shape = RoundedCornerShape(11.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                        selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = value == selected,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    ),
                )
            }
        }
    }
}
