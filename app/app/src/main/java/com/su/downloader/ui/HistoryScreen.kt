package com.su.downloader.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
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
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.su.downloader.SuApp
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.HistoryRecord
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

    LaunchedEffect(search, filter, revision) {
        records = SuApp.historyDb.query(search, filter)
    }

    Column(Modifier.fillMaxSize()) {
        // 标题行
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 22.dp, end = 18.dp, top = 14.dp, bottom = 10.dp),
        ) {
            Text("历史记录", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Box(Modifier.weight(1f))
            TextButton(onClick = { confirmClear = true }) {
                Text("清空已结束", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("搜索标题、作者或链接…", fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            shape = RoundedCornerShape(13.dp),
            colors = com.su.downloader.ui.components.glassTextFieldColors(),
        )

        ChipGroup(
            "",
            listOf(
                "all" to "全部", "video" to "视频", "audio" to "音频",
                "completed" to "已完成", "failed" to "失败",
            ),
            filter,
        ) { filter = it }

        LazyColumn(
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(records, key = { it.id }) { record ->
                HistoryRow(
                    record = record,
                    onRetry = {
                        val options = runCatching { JSONObject(record.optionsJson) }.getOrNull()
                        val task = DownloadTask(
                            url = record.url,
                            title = record.title,
                            outputDir = options?.optString("output_dir")?.ifBlank { null }
                                ?: SuApp.queueManager.config.defaultDirectory,
                            filename = options?.optString("filename")?.ifBlank { null }
                                ?: Formatter.safeFilename(record.title),
                            downloadType = DownloadType.from(options?.optString("download_type")),
                            quality = options?.optString("quality")?.ifBlank { null } ?: "best",
                            fileFormat = options?.optString("file_format")?.ifBlank { null } ?: "mp4",
                            site = record.site,
                            thumbnail = record.thumbnail,
                        )
                        SuApp.queueManager.addTask(task)
                        runCatching { DownloadService.start(context) }
                    },
                    onDelete = { deleteTarget = record },
                    onOpen = {
                        com.su.downloader.ui.components.openFileSafe(context, record.savePath)
                    },
                )
            }
            if (records.isEmpty()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 110.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            if (search.isBlank() && filter == "all") "还没有历史记录" else "没有匹配的记录",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
private fun HistoryRow(record: HistoryRecord, onRetry: () -> Unit, onDelete: () -> Unit, onOpen: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth().clickable(enabled = record.status == "completed") { onOpen() }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(54.dp).clip(RoundedCornerShape(11.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2A4474), Color(0xFF5B3A8F)))),
            ) {
                if (record.thumbnail.isNotBlank()) {
                    AsyncImage(
                        model = record.thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    record.title,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(record.site)
                        append(" · ")
                        append(record.downloadTime)
                        if (record.fileSize > 0) {
                            append(" · ")
                            append(Formatter.humanBytes(record.fileSize))
                        }
                    },
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp),
                )
                if (record.status == "failed" && record.error.isNotBlank()) {
                    Text(
                        record.error, fontSize = 10.5.sp, color = Color(0xFFFF919C),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusChip(record.status)
                if (record.status == "failed" || record.status == "cancelled") {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        MiniIcon(Icons.Outlined.Refresh, onRetry)
                        MiniIcon(Icons.Outlined.Delete, onDelete)
                    }
                } else if (record.status == "completed") {
                    MiniIcon(Icons.Outlined.Delete, onDelete)
                }
            }
        }
    }
}

@Composable
private fun MiniIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
    }
}
