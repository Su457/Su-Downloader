package com.su.downloader.ui

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.TaskStatus
import com.su.downloader.service.DownloadService
import com.su.downloader.ui.components.GlassCard
import com.su.downloader.ui.components.GradientProgressBar
import com.su.downloader.ui.components.SectionLabel
import com.su.downloader.ui.components.StatusChip
import com.su.downloader.ui.glass.LiquidGlassButton
import com.su.downloader.ui.glass.LiquidGlassDefaults
import java.io.File

private val PLAYABLE_MEDIA_EXTENSIONS = setOf("mp4", "mkv", "webm", "gif")

internal fun thumbnailMediaBadgeLabel(
    mediaKind: MediaKind,
    imageCount: Int = 0,
    videoCount: Int = 0,
): String = when (mediaKind) {
    MediaKind.ANIMATED_GIF, MediaKind.GIF -> "GIF"
    MediaKind.GALLERY -> if (imageCount == 1) "图片" else "图集"
    MediaKind.LIVE_PHOTO -> "实况图"
    MediaKind.MULTI_VIDEO -> "多视频"
    MediaKind.MIXED_GALLERY, MediaKind.MIXED_MEDIA -> "混合"
    MediaKind.VIDEO -> if (videoCount > 1) "多视频" else "视频"
}

private fun DownloadTask.hasPlayableMediaResult(): Boolean {
    if (status != TaskStatus.COMPLETED || resultPath.isBlank()) return false
    if (downloadType != DownloadType.VIDEO && downloadType != DownloadType.VIDEO_SUBS) return false
    return runCatching {
        val resultFile = File(resultPath)
        resultFile.isFile && resultFile.extension.lowercase() in PLAYABLE_MEDIA_EXTENSIONS
    }.getOrDefault(false)
}

/** 页面 01 · 下载队列 */
@Composable
fun QueueScreen(listState: LazyListState = rememberLazyListState()) {
    val liveTasks = SuApp.queueManager.tasks.collectAsState()
    val context = LocalContext.current
    var showSheet by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // 弹层打开期间，底层队列没有可见交互价值。使用打开瞬间的快照后不再读取
    // 高频任务 State，避免下载进度更新带着整张底层页面和弹层一起重组。
    var frozenTasks by remember { mutableStateOf<List<DownloadTask>?>(null) }
    val tasks = frozenTasks ?: liveTasks.value
    val anyActive = tasks.any { it.status == TaskStatus.STARTING || it.status == TaskStatus.DOWNLOADING }
    val dismissSheet = remember {
        {
            showSheet = false
            frozenTasks = null
        }
    }
    val bannerDismissed by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableStateOf(false)
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 130.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { QueueHeader(activeCount = tasks.count { it.status in TaskStatus.ACTIVE || it.status == TaskStatus.QUEUED }) }

            // 未授予"所有文件"权限时提示:文件默认藏在应用私有目录,不便查找
            if (
                !bannerDismissed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !android.os.Environment.isExternalStorageManager()
            ) {
                item {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                android.net.Uri.parse("package:${context.packageName}"),
                                            ),
                                        )
                                    }
                                }
                                .padding(13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "文件默认保存在应用私有目录,不易查找。点此授权「所有文件访问」,改存到公共 Download/Su Downloader(按站点分文件夹)",
                                fontSize = 11.5.sp, lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "去开启",
                                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }
            }

            val active = tasks.filter { it.status in (TaskStatus.ACTIVE + TaskStatus.QUEUED + TaskStatus.CANCELLING) }
            // 已完成按时间倒序:最新下载的排最上面
            val finished = tasks.filter { it.status in TaskStatus.TERMINAL }
                .sortedByDescending { it.createdAt }

            if (active.isNotEmpty()) {
                item { SectionLabel("进行中 · ${active.size}") }
                items(active, key = { it.taskId }) { TaskCard(it) }
            }
            if (finished.isNotEmpty()) {
                item { SectionLabel("已完成 · ${finished.size}") }
                items(finished, key = { it.taskId }) { TaskCard(it) }
            }
            if (tasks.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 120.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("下载队列是空的", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "点右下角 + 粘贴链接开始下载",
                            fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }

        // FAB:蓝紫渐变加号(对齐设计稿)
        if (Build.VERSION.SDK_INT >= 33) LiquidGlassButton(
            onClick = {
                frozenTasks = liveTasks.value
                showSheet = true
            },
            cornerRadius = 20.dp,
            style = LiquidGlassDefaults.controlStyle(prominent = true),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 105.dp)
                .size(60.dp),
        ) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = "新建任务",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(28.dp),
            )
        }
        /* Previous FAB retained only for pre-Android 13 installations. */
        if (Build.VERSION.SDK_INT < 33) Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 105.dp)
                .size(60.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF6878F3), Color(0xFF9B5DE5))))
                .clickable {
                    frozenTasks = liveTasks.value
                    showSheet = true
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = "新建任务",
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
    }

    // 常驻通知开关打开时,任务开始即挂前台服务;关闭时只在退到后台后由 MainActivity 启动保活
    if (anyActive) {
        androidx.compose.runtime.LaunchedEffect(anyActive) {
            if (SuApp.queueManager.config.persistentProgress) {
                runCatching { DownloadService.start(context) }
            }
        }
    }
    if (showSheet) {
        NewTaskSheet(onDismiss = dismissSheet)
    }
}

@Composable
private fun QueueHeader(activeCount: Int) {
    val tasks = SuApp.queueManager.tasks.collectAsState().value
    val totalSpeed = tasks.filter { it.status == TaskStatus.DOWNLOADING }.sumOf { it.speed }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF6D7CFF), Color(0xFFA35CFF)))),
            contentAlignment = Alignment.Center,
        ) { Text("S", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold) }
        Column(Modifier.padding(start = 13.dp)) {
            Text("Su Downloader", fontSize = 18.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (activeCount > 0) "$activeCount 个任务进行中 · ${Formatter.humanSpeed(totalSpeed)}"
                else "没有正在进行的任务",
                fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        // 单任务可直接操作卡片；只有并发任务时才显示“全部暂停”。
        if (activeCount >= 2) {
            GlassIconButton(icon = { Icon(Icons.Filled.Pause, "全部暂停", tint = MaterialTheme.colorScheme.onSurfaceVariant) }) {
                SuApp.queueManager.pauseAll()
            }
        }
    }
}

@Composable
fun GlassIconButton(icon: @Composable () -> Unit, onClick: () -> Unit) {
    if (Build.VERSION.SDK_INT >= 33) {
        LiquidGlassButton(onClick = onClick, modifier = Modifier.size(40.dp), cornerRadius = 13.dp) {
            icon()
        }
        return
    }
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** 任务卡片:信息结构与桌面版 TaskCard 完全对应 */
@Composable
fun TaskCard(task: DownloadTask) {
    val context = LocalContext.current
    val canOpenMedia = task.hasPlayableMediaResult()
    val thumbnailBadge = if (task.mediaKind == MediaKind.ANIMATED_GIF || task.mediaKind.isGallery) {
        thumbnailMediaBadgeLabel(task.mediaKind, task.imageCount, task.videoCount)
    } else {
        null
    }
    val thumbnailBadgeHeight = if (canOpenMedia) 34.dp else 30.dp
    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(width = 116.dp, height = 74.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF2A4474), Color(0xFF5B3A8F))))
                        .then(
                        if (canOpenMedia) {
                                Modifier
                                    .clickable(
                                    onClickLabel = if (task.mediaKind == MediaKind.ANIMATED_GIF) {
                                        "查看 GIF 动图"
                                    } else {
                                        "播放已下载视频"
                                    },
                                        role = Role.Button,
                                    ) {
                                        com.su.downloader.ui.components.openFileSafe(context, task.resultPath)
                                    }
                                    .semantics(mergeDescendants = true) {
                                    contentDescription = if (task.mediaKind == MediaKind.ANIMATED_GIF) {
                                        "查看 GIF 动图：${task.title}"
                                    } else {
                                        "播放已下载视频：${task.title}"
                                    }
                                    }
                            } else {
                                Modifier.semantics(mergeDescendants = true) {
                                    contentDescription = "下载封面：${task.title}"
                                }
                            },
                        ),
                ) {
                    if (task.thumbnail.isNotBlank()) {
                        // remember 住请求对象:进度频繁刷新时避免重复触发图片加载
                        val thumbModel = androidx.compose.runtime.remember(task.thumbnail) {
                            com.su.downloader.ui.components.imageRequestOf(context, task.thumbnail)
                        }
                        AsyncImage(
                            model = thumbModel,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .width(
                                if (thumbnailBadge == null) thumbnailBadgeHeight
                                else if (thumbnailBadge.length >= 3) 48.dp else 38.dp,
                            )
                            .height(thumbnailBadgeHeight)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (canOpenMedia) MaterialTheme.colorScheme.primary.copy(alpha = 0.82f)
                                else Color(0x8F0A0F1E),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumbnailBadge != null) {
                            Text(
                                thumbnailBadge,
                                color = Color.White,
                                fontSize = if (thumbnailBadge.length >= 3) 9.sp else 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = if (canOpenMedia) 1f else 0.82f),
                                modifier = Modifier.size(if (canOpenMedia) 21.dp else 19.dp),
                            )
                        }
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        task.title,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        lineHeight = 19.sp,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 7.dp),
                    ) {
                        StatusChip(task.status)
                        Text(
                            if (task.mediaKind == MediaKind.ANIMATED_GIF) {
                            "${task.site} · GIF 动图 · GIF"
                            } else if (task.mediaKind.isGallery) {
                                buildString {
                                    append("${task.site} · ${task.mediaKind.label}")
                                    if (task.imageCount > 0) append(" · ${task.imageCount} 张图片")
                                    if (task.videoCount > 0) append(" · ${task.videoCount} 个视频")
                                }
                            } else {
                                "${task.site} · ${task.fileFormat.uppercase()} · ${AppConfig.QUALITY_LABELS[task.quality] ?: task.quality}"
                            },
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            GradientProgressBar(task.progress / 100f, busy = task.status == TaskStatus.PROCESSING)

            Text(
                task.detailText(),
                fontSize = 11.5.sp,
                color = if (task.status == TaskStatus.FAILED) Color(0xFFFF919C)
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )

            // 操作按钮可见性与桌面版一致
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                val showPause = task.status in TaskStatus.ACTIVE && task.status != TaskStatus.PROCESSING
                val showCancel = task.status in TaskStatus.ACTIVE || task.status == TaskStatus.QUEUED
                val showRetry = task.status in setOf(TaskStatus.FAILED, TaskStatus.CANCELLED, TaskStatus.COMPLETED)
                val showOpen = task.status == TaskStatus.COMPLETED && task.resultPath.isNotBlank()
                val showDelete = task.status in setOf(TaskStatus.FAILED, TaskStatus.CANCELLED, TaskStatus.COMPLETED)

                if (showPause) TaskActionButton(
                    if (task.status == TaskStatus.PAUSED) "继续" else "暂停",
                    Icons.Outlined.PlayCircle.takeIf { task.status == TaskStatus.PAUSED } ?: Icons.Outlined.PauseCircle,
                    modifier = Modifier.weight(1f),
                ) {
                    if (task.status == TaskStatus.PAUSED) SuApp.queueManager.resume(task.taskId)
                    else SuApp.queueManager.pause(task.taskId)
                }
                if (showCancel) TaskActionButton("取消", Icons.Outlined.Close, modifier = Modifier.weight(1f)) {
                    SuApp.queueManager.cancel(task.taskId)
                }
                if (showRetry) TaskActionButton(
                    "重新下载",
                    Icons.Outlined.Refresh,
                    modifier = Modifier.weight(1f),
                    primary = true,
                ) {
                    SuApp.queueManager.retry(task.taskId)
                }
                if (showOpen) TaskActionButton("位置", Icons.Outlined.FolderOpen, modifier = Modifier.weight(1f)) {
                    // 对齐 Win 版"打开位置":跳转文件管理器定位到文件所在文件夹
                    com.su.downloader.ui.components.openFolderSafe(context, task.resultPath)
                }
                if (showDelete) TaskActionButton(
                    "移除",
                    Icons.Outlined.Delete,
                    modifier = Modifier.weight(1f),
                    danger = true,
                ) {
                    SuApp.queueManager.removeFromQueue(task.taskId)
                }
            }
        }
    }
}

@Composable
private fun TaskActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val contentColor = when {
        primary -> Color.White
        danger -> Color(0xFFFF9EA8)
        else -> scheme.onSurface
    }
    Row(
        modifier
            .height(40.dp)
            .clip(shape)
            .background(
                when {
                    primary -> scheme.primary.copy(alpha = 0.28f)
                    danger -> Color(0xFFFF6E7D).copy(alpha = 0.07f)
                    else -> scheme.onSurface.copy(alpha = 0.06f)
                },
            )
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, tint = contentColor, modifier = Modifier.size(14.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = contentColor)
    }
}
