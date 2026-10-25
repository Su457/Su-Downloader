package com.su.downloader.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.ParsedVideo
import com.su.downloader.data.model.SiteDirectories
import com.su.downloader.engine.GifCompression
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import com.su.downloader.ui.components.GlassCard
import com.su.downloader.ui.components.glassTextFieldColors
import com.su.downloader.ui.glass.LiquidGlassDefaults
import com.su.downloader.ui.glass.LiquidGlassSurface
import com.su.downloader.ui.glass.LocalGlassSceneBackdrop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 解析会话:提升为单例,关闭弹窗后解析继续在后台跑,重开弹窗直接看到结果。
 */
private object ParseSession {
    data class Attempt(
        val generation: Long,
        val processId: String,
        val autoDownload: Boolean,
    )

    var url by androidx.compose.runtime.mutableStateOf("")
    var parsing by androidx.compose.runtime.mutableStateOf(false)
    var parseError by androidx.compose.runtime.mutableStateOf<String?>(null)
    var parsed by androidx.compose.runtime.mutableStateOf<ParsedVideo?>(null)
    var job: kotlinx.coroutines.Job? = null
    private var generation = 0L
    private var processId: String? = null

    fun reset() {
        stopPrevious()
        url = ""
        parsed = null
    }

    /** 停掉正在进行的解析并使当前请求失效。 */
    fun stopPrevious() {
        generation++
        val oldJob = job
        val oldProcessId = processId
        job = null
        processId = null
        parsing = false
        parseError = null
        oldJob?.cancel()
        com.su.downloader.engine.YdlEngine.cancelParseProcess(oldProcessId)
        DownloadService.finishParsing()
    }

    fun beginAttempt(autoDownload: Boolean): Attempt {
        stopPrevious()
        val attempt = Attempt(generation, YdlEngine.newParseProcessId(), autoDownload)
        processId = attempt.processId
        parsing = true
        return attempt
    }

    fun attachJob(attempt: Attempt, value: kotlinx.coroutines.Job) {
        if (isCurrent(attempt)) job = value else value.cancel()
    }

    fun isCurrent(attempt: Attempt): Boolean =
        generation == attempt.generation && processId == attempt.processId

    fun finish(attempt: Attempt) {
        if (!isCurrent(attempt)) return
        job = null
        processId = null
        parsing = false
        DownloadService.finishParsing()
    }

    fun cancelParse() = stopPrevious()

    /** 修改链接后收起旧解析结果，重新进入解析流程。 */
    fun replaceUrl(value: String) {
        if (value != url) {
            if (parsing) stopPrevious()
            if (parsed != null) {
                parsed = null
                parseError = null
            }
        }
        url = value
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
    var gallerySelection by remember { mutableStateOf(GallerySelection.ALL) }
    var gifCompressionEnabled by remember { mutableStateOf(false) }
    var gifTargetChoice by remember { mutableStateOf("10") }
    var gifCustomTargetMb by remember { mutableStateOf("10") }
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

    fun defaultGallerySelection(info: ParsedVideo): GallerySelection =
        if (info.motionCount > 0) GallerySelection.SMART else GallerySelection.ALL

    fun startDownload(info: ParsedVideo, autoStarted: Boolean = false) {
        val dir = if (config.autoClassify) {
            "$baseDir/${SiteDirectories.forSite(info.site)}"
        } else baseDir
        val langs = config.subtitleLanguage.split(",")
            .map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("zh-Hans", "en") }
        val filename = customName.trim().ifBlank { Formatter.safeFilename(info.title) }
        val isAnimatedGif = info.mediaKind == MediaKind.ANIMATED_GIF
        val isTwitterCollection = info.downloadBackend == DownloadBackend.TWITTER_MEDIA
        val compressAnimatedGif = isAnimatedGif &&
            !info.sourceExtension.equals("gif", true) &&
            !autoStarted && gifCompressionEnabled
        val gifTargetBytes = GifCompression.targetBytes(
            if (gifTargetChoice == "custom") {
                gifCustomTargetMb.toDoubleOrNull() ?: 10.0
            } else {
                gifTargetChoice.toDoubleOrNull() ?: 10.0
            },
        )
        SuApp.queueManager.addTask(
            DownloadTask(
                url = info.webpageUrl,
                title = info.title,
                outputDir = dir,
                filename = filename,
                downloadType = if (isAnimatedGif || isTwitterCollection) DownloadType.VIDEO else contentType,
                quality = quality,
                fileFormat = when {
                    isAnimatedGif -> "gif"
                    isTwitterCollection -> "mp4"
                    else -> format
                },
                gifCompressionEnabled = compressAnimatedGif,
                gifTargetBytes = gifTargetBytes,
                subtitleLanguages = langs,
                subtitleDownload = config.subtitleDownload,
                subtitleEmbed = config.subtitleEmbed,
                site = info.site,
                thumbnail = info.thumbnail,
                mediaKind = info.mediaKind,
                downloadBackend = info.downloadBackend,
                gallerySelection = if (autoStarted) defaultGallerySelection(info) else gallerySelection,
                imageCount = info.imageCount,
                videoCount = info.videoCount,
                motionCount = info.motionCount,
                gifCount = info.gifCount,
                conflictAction = config.conflictAction,
            ),
        )
        // 一键解析下载时前台服务已在解析阶段启动，可直接复用，避免从后台重复启动。
        if (!autoStarted || !DownloadService.isRunning()) {
            runCatching { DownloadService.start(context) }
        }
        if (autoStarted) {
            android.widget.Toast.makeText(
                context, "已按默认设置开始下载:${info.title}", android.widget.Toast.LENGTH_LONG,
            ).show()
        }
        session.reset()
        onDismiss()
    }

    fun doParse(autoDownload: Boolean) {
        if (session.url.isBlank() || session.parsing) return
        // 从噪声文本中自动提取链接(对齐桌面版 extract_media_url)
        val cleaned = YdlEngine.extractMediaUrl(session.url)
        session.url = cleaned
        // 每次解析使用独立进程号和代次；旧任务即使晚结束也不能覆盖新链接。
        val attempt = session.beginAttempt(autoDownload)
        // 用户点击时应用仍在前台；此时启动服务才能可靠跨后台继续解析。
        runCatching { DownloadService.startParsing(context, autoDownload = attempt.autoDownload) }
        // 用应用级作用域:弹窗关闭后解析继续
        // 应用级任务仍可跨弹窗存活，但 UI 状态、Toast 与关闭弹窗必须在主线程执行。
        val parseJob = SuApp.instance.appScope.launch(
            Dispatchers.Main.immediate,
            start = kotlinx.coroutines.CoroutineStart.LAZY,
        ) {
            try {
                // 启动迁移先于引擎 ready；等待后再取文件，首次解析也不会漏掉旧版 Cookie。
                YdlEngine.awaitReady()
                val cookieFile = CookieStore.cookieFile(context).takeIf { it.exists() }
                val result = YdlEngine.parse(cleaned, config, cookieFile, attempt.processId)
                if (!session.isCurrent(attempt)) return@launch
                session.parsed = result
                // 解析后保留空输入框；需要编辑标题时由右侧按钮主动填入。
                customName = ""
                DownloadService.notifyParsingResult(
                    context = context,
                    success = true,
                    message = result.title,
                    autoDownload = attempt.autoDownload,
                )
                // "解析并自动下载":完成后按默认设置直接开下
                if (attempt.autoDownload) {
                    startDownload(result, autoStarted = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // 用户主动停止导致的进程被杀,不算错误
                if (!isActive || !session.isCurrent(attempt)) return@launch
                val msg = YdlEngine.cleanError(e.message)
                val lower = msg.lowercase()
                val isXiaohongshu = listOf("xiaohongshu.com", "xhslink.com", "xhslink.cn")
                    .any { cleaned.contains(it, true) }
                session.parseError = when {
                    msg.contains("412") ->
                        msg + "\n提示:Bilibili 风控。到 设置→网络与认证→登录账号 打开 Bilibili 保存 Cookie(不登录也可以),或升级 yt-dlp 后重试"
                    lower.contains("fresh cookies") ->
                        msg + "\n提示:该站点要求提供 Cookie。到 设置→网络与认证→登录账号 打开对应站点,页面加载后点「保存并返回」即可(抖音无需账号)"
                    isXiaohongshu && listOf("no video", "no formats", "initial state")
                        .any(lower::contains) ->
                        msg + "\n提示:请到 设置→网络与认证→登录账号 打开小红书并保存 Cookie，然后复制最新分享链接重试"
                    lower.contains("no video could be found") ->
                        when {
                            !(cleaned.contains("x.com/", true) || cleaned.contains("twitter.com/", true) ||
                                lower.contains("[twitter]")) -> msg
                            !CookieStore.hasUsableXAuth(context) ->
                                msg + "\n提示:没有检测到能发送给 X API 的 auth_token 与 ct0。请到 设置→网络与认证→登录账号 → X 重新登录并保存 Cookie"
                            else ->
                                msg + "\n提示:已检测到可用的 X 登录 Cookie。请确认该账号能在登录页直接播放此内容；若仍失败，请到 设置→引擎→检查更新 后重试"
                        }
                    listOf(
                        "nsig", "signature", "javascript", "throttl", "not a bot", "update yt-dlp", "please update",
                    ).any { lower.contains(it) } ->
                        msg + "\n提示:可到 设置 → 引擎 → 检查更新 升级 yt-dlp 后重试"
                    else -> msg
                }
                DownloadService.notifyParsingResult(
                    context = context,
                    success = false,
                    message = session.parseError.orEmpty(),
                )
            } finally {
                session.finish(attempt)
            }
        }
        session.attachJob(attempt, parseJob)
        parseJob.start()
    }

    val hasParsedResult = session.parsed != null
    // 未解析时保留自然的半展开交互；已有解析结果时（包括关闭后再次点加号）
    // 直接使用全高状态，避免先半展开再跳到全高。
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = hasParsedResult,
        // 未解析时锁定半展开：禁止向上进入全高，但仍允许向下滑到隐藏。
        confirmValueChange = { target ->
            hasParsedResult || target != SheetValue.Expanded
        },
    )
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val videoContentOptions = remember { DownloadType.entries.map { it.name to it.label } }
    val qualityOptions = remember {
        AppConfig.QUALITY_CHOICES.map { it to (AppConfig.QUALITY_LABELS[it] ?: it) }
    }
    val formatOptions = remember(contentType) {
        (if (contentType == DownloadType.AUDIO || contentType == DownloadType.MP3)
            listOf("mp3", "flac") else listOf("mp4", "mkv", "webm"))
            .map { it to it.uppercase() }
    }

    // 剪贴板智能填入:打开时检测一次,能提取出链接才提示
    var clipSuggestion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (session.url.isBlank()) {
            kotlinx.coroutines.delay(500)
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                val cleaned = YdlEngine.extractMediaUrl(text)
                if (cleaned.startsWith("http", ignoreCase = true) || cleaned.startsWith("www.", ignoreCase = true)) {
                    clipSuggestion = cleaned
                }
            }
        }
    }

    // 解析出结果:自动动画到全高展示完整选项
    LaunchedEffect(session.parsed) {
        session.parsed?.let { parsed ->
            gallerySelection = defaultGallerySelection(parsed)
            gifCompressionEnabled = false
            gifTargetChoice = "10"
            gifCustomTargetMb = "10"
            runCatching { sheetState.expand() }
        }
    }

    val dark = com.su.downloader.ui.theme.LocalIsDark.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // 全高长表单只交给 LazyColumn 滚动，避免与外层弹窗拖动争抢手势。
        // 未解析时仍保留原来的弹窗拖动与半展开体验。
        sheetGesturesEnabled = !hasParsedResult,
        dragHandle = if (android.os.Build.VERSION.SDK_INT >= 33 || hasParsedResult) null else {
            { BottomSheetDefaults.DragHandle() }
        },
        // 玻璃面板质感(对齐设计稿 02):深色半透明面板 + 62% 遮罩
        containerColor = if (android.os.Build.VERSION.SDK_INT >= 33) Color.Transparent
            else if (dark) Color(0xF7131A30) else Color(0xFDFFFFFF),
        scrimColor = Color(0x9E050812),
    ) {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            backdrop = LocalGlassSceneBackdrop.current,
            shape = RoundedCornerShape(28.dp),
            cornerRadius = 28.dp,
            style = LiquidGlassDefaults.sheetStyle(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = 30.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                item(key = "header") {
                    if (!hasParsedResult && android.os.Build.VERSION.SDK_INT >= 33) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            BottomSheetDefaults.DragHandle()
                        }
                    }
                    TaskSheetHeader(onDismiss)
                }

                // 剪贴板链接提示条(链接框为空且检测到可提取链接时)
                if (clipSuggestion != null && session.url.isBlank()) {
                    item(key = "clip") {
                        val host = runCatching {
                            android.net.Uri.parse(clipSuggestion).host
                        }.getOrNull() ?: ""
                        GlassCard {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .padding(start = 9.dp),
                                ) {
                                    Text(
                                        "检测到剪贴板链接",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        host,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    "填入",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            session.replaceUrl(clipSuggestion.orEmpty())
                                            clipSuggestion = null
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                item(key = "link") { TaskLinkInput(context, focusRequester) }

                if (session.parsed == null) {
                    item(key = "parse-actions") { TaskParseActions(onParse = ::doParse) }
                }

                session.parseError?.let { error ->
                    item(key = "parse-error") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.09f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(error, color = Color(0xFFFF919C), fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }

                session.parsed?.let { info ->
                    item(key = "preview") { ParsedVideoCard(info, context) }

                    // 文件名(对齐桌面版:可自定义,支持 %(title)s 等命名模板)
                    item(key = "filename") {
                        TaskFilenameInput(
                            value = customName,
                            onValueChange = { customName = it },
                            onFillTitle = { customName = Formatter.safeFilename(info.title) },
                            folder = info.mediaKind.isGallery,
                        )
                    }

                    if (info.mediaKind.isGallery) {
                        val allLabel = when (info.mediaKind) {
                            MediaKind.GALLERY -> "全部原图"
                            MediaKind.MULTI_VIDEO -> "全部视频"
                            MediaKind.GIF -> "全部动图"
                            MediaKind.LIVE_PHOTO -> "原图 + 动态视频"
                            MediaKind.MIXED_GALLERY -> "全部原始内容"
                            MediaKind.MIXED_MEDIA -> "全部图片和视频"
                            MediaKind.ANIMATED_GIF -> "原始动图"
                            MediaKind.VIDEO -> "全部内容"
                        }
                        val galleryOptions = buildList {
                            if (info.motionCount > 0) {
                                add(
                                    GallerySelection.SMART.name to
                                        if (info.mediaKind == MediaKind.LIVE_PHOTO) {
                                            "实况照片（推荐）"
                                        } else {
                                            "智能下载（推荐）"
                                        },
                                )
                            }
                            add(GallerySelection.ALL.name to allLabel)
                            if (info.imageCount > 0 && info.videoCount > 0) {
                                add(GallerySelection.STATIC_ONLY.name to "仅图片")
                                add(GallerySelection.MOTION_ONLY.name to "仅视频")
                            } else if (info.motionCount > 0) {
                                add(GallerySelection.STATIC_ONLY.name to "仅原图")
                                add(GallerySelection.MOTION_ONLY.name to "仅动态视频")
                            }
                        }
                        item(key = "gallery-content") {
                            ChipGroup("下载内容", galleryOptions, gallerySelection.name) {
                                gallerySelection = GallerySelection.from(it)
                            }
                        }
                    } else if (info.mediaKind == MediaKind.ANIMATED_GIF) {
                        item(key = "animated-gif-content") {
                            ChipGroup(
                                "下载内容",
                                listOf(
                                    "gif" to if (info.sourceExtension.equals("gif", true)) {
                                        "保存原始 GIF"
                                    } else {
                                        "保存为标准 GIF"
                                    },
                                ),
                                "gif",
                            ) {}
                        }
                        item(key = "animated-gif-source") {
                            Text(
                                "原文件：${info.sourceExtension.ifBlank { "MP4" }.uppercase()} · " +
                                    Formatter.humanBytes(info.estimatedSize),
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!info.sourceExtension.equals("gif", true)) {
                            item(key = "animated-gif-compression") {
                                GlassCard {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "压缩 GIF",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                "按目标大小自动降低帧率、颜色数或分辨率",
                                                fontSize = 10.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(top = 3.dp),
                                            )
                                        }
                                        Switch(
                                            checked = gifCompressionEnabled,
                                            onCheckedChange = { gifCompressionEnabled = it },
                                        )
                                    }
                                }
                            }
                            if (gifCompressionEnabled) {
                                item(key = "animated-gif-target") {
                                    ChipGroup(
                                        "目标大小",
                                        listOf(
                                            "5" to "5 MB",
                                            "10" to "10 MB",
                                            "20" to "20 MB",
                                            "custom" to "自定义",
                                        ),
                                        gifTargetChoice,
                                    ) { gifTargetChoice = it }
                                }
                                if (gifTargetChoice == "custom") {
                                    item(key = "animated-gif-custom-target") {
                                        OutlinedTextField(
                                            value = gifCustomTargetMb,
                                            onValueChange = { value ->
                                                gifCustomTargetMb = value.filter { it.isDigit() || it == '.' }
                                            },
                                            label = { Text("自定义目标大小（MB）") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(14.dp),
                                            colors = glassTextFieldColors(),
                                        )
                                    }
                                }
                            }
                            item(key = "animated-gif-estimate") {
                                val targetBytes = GifCompression.targetBytes(
                                    if (gifTargetChoice == "custom") {
                                        gifCustomTargetMb.toDoubleOrNull() ?: 10.0
                                    } else {
                                        gifTargetChoice.toDoubleOrNull() ?: 10.0
                                    },
                                )
                                val estimate = GifCompression.estimateOutputRange(
                                    sourceBytes = info.estimatedSize,
                                    compressionEnabled = gifCompressionEnabled,
                                    targetBytes = targetBytes,
                                )
                                GlassCard {
                                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                        Text(
                                            if (estimate.first > 0L) {
                                                val prefix = if (gifCompressionEnabled) "预计压缩后" else "预计标准 GIF"
                                                "$prefix ${Formatter.humanBytes(estimate.first)}～${Formatter.humanBytes(estimate.last)}"
                                            } else {
                                                "暂时无法预估 GIF 大小"
                                            },
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (gifCompressionEnabled) {
                                            Text(
                                                GifCompression.profileForTarget(targetBytes).summary,
                                                fontSize = 10.5.sp,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                        Text(
                                            "GIF 无法按码率精确控制，最终大小以转换完成后显示为准",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "content-type") {
                            ChipGroup("下载内容", videoContentOptions, contentType.name) {
                                contentTypeSel = DownloadType.from(it)
                            }
                        }
                        item(key = "quality") {
                            ChipGroup("画质", qualityOptions, quality) { quality = it }
                        }
                        item(key = "format") {
                            ChipGroup("格式", formatOptions, format) { format = it }
                        }
                    }

                    // 保存位置(对齐桌面版"单任务目录":点击可改)
                    item(key = "save-location") {
                        GlassCard {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { editDir = true }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(17.dp),
                                )
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp),
                                ) {
                                    Text(
                                        "保存位置",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        run {
                                            val root = if (config.autoClassify) {
                                                "$baseDir/${SiteDirectories.forSite(info.site)}"
                                            } else baseDir
                                            if (info.mediaKind.isGallery) {
                                                val folderName = customName.trim().ifBlank {
                                                    Formatter.safeFilename(info.title)
                                                }
                                                "$root/$folderName"
                                            } else root
                                        },
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                                Text("修改", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }

                    item(key = "start") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(Brush.horizontalGradient(listOf(Color(0xFF6878F3), Color(0xFF9B5DE5))))
                                .clickable { startDownload(info) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.FileDownload,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp),
                                )
                                Text(
                                    if (info.mediaKind == MediaKind.ANIMATED_GIF) {
                                        "下载 GIF 动图"
                              } else if (info.mediaKind.isGallery) {
                                  when (gallerySelection) {
                                      GallerySelection.ALL -> when {
                                          info.imageCount > 0 && info.videoCount > 0 ->
                                              "下载全部 ${info.imageCount + info.videoCount} 项内容"
                                          info.videoCount > 0 -> "下载全部 ${info.videoCount} 个视频"
                                          else -> "下载全部 ${info.imageCount} 张图片"
                                      }
                                      GallerySelection.SMART -> if (info.mediaKind == MediaKind.LIVE_PHOTO) {
                                          "下载 ${info.motionCount} 张实况照片"
                                      } else {
                                          "智能下载 ${info.imageCount} 项内容"
                                      }
                                      GallerySelection.STATIC_ONLY -> if (info.videoCount > 0) {
                                          "下载 ${info.imageCount} 张图片"
                                      } else {
                                          "下载 ${info.imageCount} 张原图"
                                      }
                                      GallerySelection.MOTION_ONLY -> if (info.videoCount > 0) {
                                          "下载 ${info.videoCount} 个视频"
                                      } else {
                                          "下载 ${info.motionCount} 个动态视频"
                                      }
                                  }
                              } else "开始下载",
                                    color = Color.White,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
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
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
}

@Composable
private fun TaskSheetHeader(onDismiss: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "新建下载任务",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "粘贴链接，解析后选择下载选项",
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        GlassIconButton(icon = {
            Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }) { onDismiss() }
    }
}

/** 链接输入独立重组，输入长链接时不让后面的长表单一起刷新。 */
@Composable
private fun TaskLinkInput(context: Context, focusRequester: FocusRequester) {
    val session = ParseSession
    OutlinedTextField(
        value = session.url,
        onValueChange = { session.replaceUrl(it) },
        label = { Text("作品链接", fontSize = 12.sp) },
        placeholder = { Text("粘贴图片、实况或视频作品链接", fontSize = 13.sp) },
        leadingIcon = {
            Icon(
                Icons.Outlined.Link,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = {
            Text(
                "粘贴",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.primaryClip?.getItemAt(0)?.text?.let { session.replaceUrl(it.toString().trim()) }
                    }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            )
        },
        singleLine = true,
        shape = RoundedCornerShape(15.dp),
        colors = glassTextFieldColors(),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
    )
}

/** 解析状态独立重组；按钮形式与原版保持一致。 */
@Composable
private fun TaskParseActions(onParse: (autoDownload: Boolean) -> Unit) {
    val session = ParseSession
    val parseEnabled = session.url.isNotBlank() && !session.parsing
    val gradient = remember {
        Brush.horizontalGradient(listOf(Color(0xFF6878F3), Color(0xFF9B5DE5)))
    }
    val parseBackground = if (parseEnabled) {
        Modifier.background(gradient)
    } else {
        Modifier.background(Color(0xFF6878F3).copy(alpha = 0.35f))
    }
    val quickBackground = if (session.parsing) {
        Modifier.background(Color(0xFFFF6E7D).copy(alpha = 0.18f))
    } else {
        Modifier.background(gradient)
    }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .height(52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .then(parseBackground)
                    .clickable(enabled = parseEnabled) { onParse(false) },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (session.parsing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Text("正在解析…", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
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
                    .then(quickBackground)
                    .clickable {
                        if (session.parsing) {
                            session.cancelParse()
                        } else {
                            onParse(true)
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
            if (session.parsing) "解析可在后台继续，旁侧按钮可停止"
            else "旁侧按钮会在解析完成后按默认设置直接下载",
            fontSize = 10.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ParsedVideoCard(info: ParsedVideo, context: Context) {
    val qualityLabel = when {
        info.mediaKind == MediaKind.GALLERY && info.imageCount == 1 -> "图片"
        info.mediaKind.isGallery -> info.mediaKind.label
        info.mediaKind == MediaKind.ANIMATED_GIF -> info.mediaKind.label
        info.bestVideoEdge >= 2160 -> "最高 4K"
        info.bestVideoEdge >= 1440 -> "最高 2K"
        info.bestVideoEdge >= 1080 -> "最高 1080p"
        info.bestVideoEdge >= 720 -> "最高 720p"
        info.bestVideoEdge >= 480 -> "最高 480p"
        info.bestVideoEdge > 0 -> "最高 ${info.bestVideoEdge}p"
        else -> ""
    }
    GlassCard {
        Column(Modifier.padding(12.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(158.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2A4474), Color(0xFF5B3A8F)))),
            ) {
                if (info.thumbnail.isNotBlank()) {
                    val coverModel = remember(info.thumbnail) {
                        com.su.downloader.ui.components.imageRequestOf(context, info.thumbnail)
                    }
                    AsyncImage(
                        model = coverModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!info.mediaKind.isGallery) {
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(44.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(Color(0xA10A0F1E)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(27.dp),
                        )
                    }
                }
                QualityBadge(
                    label = qualityLabel,
                    modifier = Modifier.align(Alignment.TopStart),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color(0xC90A0F1E))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        if (info.mediaKind == MediaKind.ANIMATED_GIF) "循环"
                        else if (info.mediaKind.isGallery) when {
                            info.imageCount > 0 && info.videoCount > 0 ->
                                "${info.imageCount} 图 + ${info.videoCount} 视频"
                            info.videoCount > 0 -> "${info.videoCount} 个视频"
                            else -> "${info.imageCount} 张图片"
                        }
                        else Formatter.humanDuration(info.duration.toInt()),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
            Text(
                info.title,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
            )
            Text(
                if (info.mediaKind == MediaKind.ANIMATED_GIF) {
                    if (info.sourceExtension.equals("gif", true)) {
                        "${info.uploader} · 循环动图 · GIF · ${Formatter.humanBytes(info.estimatedSize)}"
                    } else {
                        "${info.uploader} · 循环动图 · ${info.sourceExtension.ifBlank { "mp4" }.uppercase()} 源 · ${Formatter.humanBytes(info.estimatedSize)}"
                    }
                } else if (info.mediaKind.isGallery) {
                    buildString {
                        append(info.uploader)
                        if (info.imageCount > 0) append(" · ${info.imageCount} 张图片")
                        if (info.videoCount > 0) append(" · ${info.videoCount} 个视频")
                        if (info.motionCount > 0) append(" · ${info.motionCount} 张实况")
                        if (info.gifCount > 0) append(" · ${info.gifCount} 张 GIF")
                    }
                } else "${info.uploader} · 预估 ${Formatter.humanBytes(info.estimatedSize)}",
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

@Composable
private fun TaskFilenameInput(
    value: String,
    onValueChange: (String) -> Unit,
    onFillTitle: () -> Unit,
    folder: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(if (folder) "文件夹名称" else "文件名", fontSize = 12.sp) },
        placeholder = {
            Text(if (folder) "留空则使用作品标题" else "留空则使用视频标题", fontSize = 13.sp)
        },
        trailingIcon = {
            Text(
                "标题",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onFillTitle)
                    .padding(horizontal = 7.dp, vertical = 5.dp),
            )
        },
        singleLine = true,
        shape = RoundedCornerShape(13.dp),
        colors = glassTextFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun QualityBadge(label: String, modifier: Modifier = Modifier) {
    if (label.isEmpty()) return
    Box(
        modifier.padding(8.dp).clip(RoundedCornerShape(7.dp))
            .background(Color(0xB303060F)),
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
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            options.forEach { (value, label) ->
                val interaction = remember(value) { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val pressure = animateFloatAsState(
                    if (pressed) 1f else 0f,
                    spring(dampingRatio = 0.72f, stiffness = 500f),
                    label = "choiceChipPressure",
                )
                LiquidGlassSurface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = value == selected,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.RadioButton,
                            onClick = { onSelect(value) },
                        ),
                    shape = RoundedCornerShape(11.dp),
                    cornerRadius = 11.dp,
                    style = if (value == selected) LiquidGlassDefaults.selectionStyle()
                        else LiquidGlassDefaults.controlStyle(),
                    pressProgressProvider = { pressure.value },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (value == selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (value == selected) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
