package com.su.downloader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.su.downloader.SuApp
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.HistoryRecord
import com.su.downloader.data.model.TaskStatus
import com.su.downloader.service.DownloadService
import com.su.downloader.ui.components.GlassCard
import com.su.downloader.ui.components.StatusChip
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/** 页面 03 · 历史记录 */
@Composable
fun HistoryScreen() {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var confirmClear by remember { mutableStateOf(false) }
    // 待确认删除的历史记录(null = 无)
    var deleteTarget by remember { mutableStateOf<HistoryRecord?>(null) }
    val revision by SuApp.historyDb.revisionFlow.collectAsState()
    var records by remember { mutableStateOf<List<HistoryRecord>>(emptyList()) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun deleteRecord(record: HistoryRecord, withFile: Boolean) {
        scope.launch {
            if (withFile && record.savePath.isNotBlank()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val file = File(record.savePath)
                    if (file.exists()) {
                        val stem = file.nameWithoutExtension
                        // 连同同名外挂字幕一起清理
                        file.parentFile?.listFiles()?.forEach { sibling ->
                            if (sibling.isFile && sibling != file && stem.isNotBlank() &&
                                sibling.nameWithoutExtension.startsWith(stem) &&
                                (sibling.extension.equals("srt", true) || sibling.extension.equals("vtt", true))
                            ) {
                                sibling.delete()
                            }
                        }
                        file.delete()
                    }
                }
            }
            SuApp.historyDb.deleteByTaskId(record.taskId)
        }
    }

    LaunchedEffect(search, revision) {
        records = SuApp.historyDb.query(search, "all")
    }

    // 分类计数与筛选在内存中做(对齐设计稿"全部 · 128"样式)
    val counts = remember(records) {
        val video = records.count { it.optionsJson.contains("VIDEO") }
        val audio = records.count { it.optionsJson.contains("AUDIO") || it.optionsJson.contains("MP3") }
        val completed = records.count { it.status == "completed" }
        val failed = records.count { it.status == "failed" }
        arrayOf(video, audio, completed, failed)
    }
    val filtered = remember(records, filter) {
        when (filter) {
            "video" -> records.filter { it.optionsJson.contains("VIDEO") }
            "audio" -> records.filter { it.optionsJson.contains("AUDIO") || it.optionsJson.contains("MP3") }
            "completed" -> records.filter { it.status == "completed" }
            "failed" -> records.filter { it.status == "failed" }
            else -> records
        }
    }

    Column(Modifier.fillMaxSize()) {
        HistoryHeader(
            total = records.size,
            shown = filtered.size,
            onClear = { confirmClear = true },
        )

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("搜索标题、链接或保存位置…", fontSize = 13.sp) },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingIcon = if (search.isNotEmpty()) {
                {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { search = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "清除搜索",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            shape = RoundedCornerShape(16.dp),
            colors = com.su.downloader.ui.components.glassTextFieldColors(),
        )

        HistoryFilters(
            options = listOf(
                Triple("all", "全部", records.size),
                Triple("video", "视频", counts[0]),
                Triple("audio", "音频", counts[1]),
                Triple("completed", "已完成", counts[2]),
                Triple("failed", "失败", counts[3]),
            ),
            selected = filter,
            onSelect = { filter = it },
        )

        LazyColumn(
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(filtered, key = { it.id }) { record ->
                HistoryRow(
                    record = record,
                    onRetry = {
                        val existing = SuApp.queueManager.task(record.taskId)
                        if (existing != null) {
                            if (existing.status in TaskStatus.TERMINAL) {
                                SuApp.queueManager.retry(record.taskId)
                            }
                        } else {
                            val options = runCatching { JSONObject(record.optionsJson) }.getOrNull()
                            val subtitleLanguages = buildList {
                                val array = options?.optJSONArray("subtitle_languages")
                                if (array != null) {
                                    for (index in 0 until array.length()) {
                                        array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
                                    }
                                }
                            }.ifEmpty {
                                SuApp.queueManager.config.subtitleLanguage.split(',')
                                    .map { it.trim() }.filter { it.isNotBlank() }
                                    .ifEmpty { listOf("zh-Hans", "en") }
                            }
                            val task = DownloadTask(
                                taskId = record.taskId,
                                url = record.url,
                                title = record.title,
                                outputDir = options?.optString("output_dir")?.ifBlank { null }
                                    ?: SuApp.queueManager.config.defaultDirectory,
                                filename = options?.optString("filename")?.ifBlank { null }
                                    ?: Formatter.safeFilename(record.title),
                                downloadType = DownloadType.from(options?.optString("download_type")),
                                quality = options?.optString("quality")?.ifBlank { null } ?: "best",
                                fileFormat = options?.optString("file_format")?.ifBlank { null } ?: "mp4",
                                subtitleLanguages = subtitleLanguages,
                                subtitleDownload = if (options?.has("subtitle_download") == true) {
                                    options.optBoolean("subtitle_download")
                                } else SuApp.queueManager.config.subtitleDownload,
                                subtitleEmbed = if (options?.has("subtitle_embed") == true) {
                                    options.optBoolean("subtitle_embed")
                                } else SuApp.queueManager.config.subtitleEmbed,
                                filenameAllocated = record.status == TaskStatus.FAILED &&
                                    if (options?.has("filename_allocated") == true) {
                                        options.optBoolean("filename_allocated")
                                    } else true,
                                site = record.site,
                                thumbnail = record.thumbnail,
                            )
                            SuApp.queueManager.addTask(task)
                        }
                        runCatching { DownloadService.start(context) }
                    },
                    onDelete = { deleteTarget = record },
                    onOpen = {
                        com.su.downloader.ui.components.openFileSafe(context, record.savePath)
                    },
                )
            }
            if (filtered.isEmpty()) {
                item {
                    HistoryEmptyState(
                        title = if (records.isEmpty()) "还没有历史记录" else "没有匹配的记录",
                        subtitle = when {
                            records.isEmpty() -> "完成或失败的下载会显示在这里"
                            search.isNotBlank() -> "换个关键词试试"
                            else -> "当前分类下暂时没有记录"
                        },
                    )
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空已结束任务") },
            text = { Text("将删除所有已完成/失败/已取消的历史记录(不会删除已下载的文件)。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { SuApp.historyDb.clearFinished() }
                    confirmClear = false
                }) { Text("清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }

    deleteTarget?.let { record ->
        val fileExists = record.savePath.isNotBlank() && File(record.savePath).exists()
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这条记录?") },
            text = {
                Column {
                    Text(record.title, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    if (fileExists) {
                        Text(
                            "文件:${record.savePath}",
                            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Text(
                            "「删除记录和文件」会连同磁盘上的文件与同名字幕一起删除,不可恢复。",
                            fontSize = 11.5.sp, color = Color(0xFFFF919C),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    } else {
                        Text(
                            "文件不存在或已被移动,将仅删除记录。",
                            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteRecord(record, withFile = true)
                    deleteTarget = null
                }) { Text("删除记录和文件", color = Color(0xFFFF919C)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        deleteRecord(record, withFile = false)
                        deleteTarget = null
                    }) { Text("仅删记录") }
                    TextButton(onClick = { deleteTarget = null }) { Text("取消") }
                }
            },
        )
    }
}

@Composable
private fun HistoryHeader(total: Int, shown: Int, onClear: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 22.dp, end = 18.dp, top = 14.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "历史记录",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                if (total == shown) "共 $total 条下载记录" else "共 $total 条 · 当前显示 $shown 条",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(11.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.055f))
                .clickable { onClear() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                "清空已结束",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryFilters(
    options: List<Triple<String, String, Int>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (value, label, count) ->
            HistoryFilterChip(
                label = label,
                count = count,
                selected = value == selected,
                onClick = { onSelect(value) },
            )
        }
    }
}

@Composable
private fun HistoryFilterChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val primary = MaterialTheme.colorScheme.primary
    val foreground = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .clip(shape)
            .background(
                if (selected) primary.copy(alpha = 0.24f)
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f),
            )
            .border(
                width = 1.dp,
                color = if (selected) primary.copy(alpha = 0.62f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                shape = shape,
            )
            .clickable { onClick() }
            .padding(start = 13.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = foreground)
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (selected) primary.copy(alpha = 0.28f)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.065f),
                )
                .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
            Text(
                count.toString(),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = foreground,
            )
        }
    }
}

@Composable
private fun HistoryEmptyState(title: String, subtitle: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 92.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(25.dp),
            )
        }
        Text(
            title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            subtitle,
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 5.dp),
        )
    }
}

@Composable
private fun HistoryRow(record: HistoryRecord, onRetry: () -> Unit, onDelete: () -> Unit, onOpen: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val downloadType = HistoryDb.downloadTypeOf(record.optionsJson)
    val typeLabel = when (downloadType) {
        DownloadType.AUDIO -> "音频"
        DownloadType.MP3 -> "MP3"
        DownloadType.VIDEO_SUBS -> "视频+字幕"
        DownloadType.VIDEO -> "视频"
    }
    GlassCard(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = record.status == TaskStatus.COMPLETED) { onOpen() },
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(width = 86.dp, height = 66.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF2A4474), Color(0xFF5B3A8F)))),
                ) {
                    if (record.thumbnail.isNotBlank()) {
                        val thumbModel = androidx.compose.runtime.remember(record.thumbnail) {
                            com.su.downloader.ui.components.imageRequestOf(context, record.thumbnail)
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
                            .align(Alignment.BottomStart)
                            .padding(5.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xC90A0F1E))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(typeLabel, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        record.title,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${record.site} · ${record.downloadTime}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (record.fileSize > 0) {
                        Text(
                            "文件大小 ${Formatter.humanBytes(record.fileSize)}",
                            fontSize = 10.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
            }

            if (record.status == TaskStatus.FAILED && record.error.isNotBlank()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.09f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        record.error,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        color = Color(0xFFFF919C),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(record.status)
                Box(Modifier.weight(1f))
                if (record.status == TaskStatus.COMPLETED) {
                    Text(
                        "点击卡片打开",
                        fontSize = 10.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                if (record.status == TaskStatus.FAILED || record.status == TaskStatus.CANCELLED) {
                    HistoryActionButton("重试", Icons.Outlined.Refresh, onClick = onRetry)
                    Box(Modifier.size(7.dp))
                }
                if (record.status in TaskStatus.TERMINAL) {
                    HistoryActionButton(null, Icons.Outlined.Delete, danger = true, onClick = onDelete)
                }
            }
        }
    }
}

@Composable
private fun HistoryActionButton(
    label: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (danger) MaterialTheme.colorScheme.error.copy(alpha = 0.08f)
                else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            )
            .clickable { onClick() }
            .padding(horizontal = if (label == null) 9.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val tint = if (danger) Color(0xFFFF919C) else MaterialTheme.colorScheme.primary
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(15.dp))
        if (label != null) {
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint)
        }
    }
}
