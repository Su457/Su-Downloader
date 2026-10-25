package com.su.downloader.ui.components

import android.content.ComponentName
import android.content.Intent
import android.provider.DocumentsContract
import android.os.Build
import com.su.downloader.ui.glass.LiquidGlassSurface
import com.su.downloader.ui.glass.LiquidGlassDefaults

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.su.downloader.ui.theme.LocalIsDark
import com.su.downloader.ui.theme.StatusColors


/**
 * 构造带 Referer / UA 的图片请求,绕过 B 站图床等防盗链;
 * 配合清单里的 usesCleartextTraffic 解决封面不显示。
 */
fun imageRequestOf(context: android.content.Context, url: String): coil.request.ImageRequest {
    val referer = when {
        url.contains("hdslb.com", true) -> "https://www.bilibili.com/"
        url.contains("ytimg.com", true) -> "https://www.youtube.com/"
        url.contains("douyinpic", true) || url.contains("douyinstatic", true) -> "https://www.douyin.com/"
        else -> ""
    }
    val builder = coil.request.ImageRequest.Builder(context)
        .data(url)
        .setHeader("User-Agent", com.su.downloader.SuApp.DESKTOP_UA)
    if (referer.isNotEmpty()) builder.setHeader("Referer", referer)
    return builder.build()
}

/**
 * Android 13+ 使用真实折射玻璃，旧系统保留原有静态卡片。
 *
 * 页面内卡片采样独立背景层，不包含卡片内容，避免循环录制。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shadowElevation: Dp? = null,
    content: @Composable () -> Unit,
) {
    if (Build.VERSION.SDK_INT >= 33) {
        val style = LiquidGlassDefaults.cardStyle()
        LiquidGlassSurface(
            modifier = modifier,
            style = shadowElevation?.let { style.copy(shadowElevation = it) } ?: style,
        ) { content() }
        return
    }
    val dark = LocalIsDark.current
    val shape = RoundedCornerShape(18.dp)
    val colors = MaterialTheme.colorScheme
    val base = if (dark) {
        colors.surfaceVariant.copy(alpha = 0.24f)
    } else {
        Color.White.copy(alpha = 0.88f)
    }
    val highlight = if (dark) {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.075f),
            0.32f to colors.primary.copy(alpha = 0.035f),
            0.7f to Color.Transparent,
            1f to colors.tertiary.copy(alpha = 0.028f),
        )
    } else {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.52f),
            0.38f to colors.primary.copy(alpha = 0.025f),
            0.72f to Color.Transparent,
            1f to colors.tertiary.copy(alpha = 0.02f),
        )
    }
    val glassBorder = if (dark) {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.24f),
            0.35f to colors.primary.copy(alpha = 0.17f),
            0.72f to Color.White.copy(alpha = 0.065f),
            1f to colors.tertiary.copy(alpha = 0.13f),
        )
    } else {
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.96f),
            0.4f to colors.primary.copy(alpha = 0.2f),
            0.75f to colors.outline.copy(alpha = 0.14f),
            1f to colors.tertiary.copy(alpha = 0.12f),
        )
    }
    Box(
        modifier
            .clip(shape)
            .background(base, shape)
            .background(highlight, shape)
            .border(1.dp, glassBorder, shape),
    ) { content() }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(start = 6.dp, top = 6.dp, bottom = 2.dp),
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 可读性优先的玻璃输入框配色：深色轻透，浅色保持足够的不透明度。 */
@Composable
fun glassTextFieldColors(): TextFieldColors {
    val dark = LocalIsDark.current
    val colors = MaterialTheme.colorScheme
    val focusedContainer = if (dark) {
        Color.White.copy(alpha = 0.075f)
    } else {
        Color.White.copy(alpha = 0.94f)
    }
    val unfocusedContainer = if (dark) {
        Color.White.copy(alpha = 0.045f)
    } else {
        Color.White.copy(alpha = 0.88f)
    }
    val unfocusedBorder = if (dark) {
        Color.White.copy(alpha = 0.18f)
    } else {
        colors.outline.copy(alpha = 0.24f)
    }
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.onSurface,
        unfocusedTextColor = colors.onSurface,
        focusedContainerColor = focusedContainer,
        unfocusedContainerColor = unfocusedContainer,
        focusedBorderColor = colors.primary.copy(alpha = if (dark) 0.78f else 0.64f),
        unfocusedBorderColor = unfocusedBorder,
        cursorColor = colors.primary,
        focusedPlaceholderColor = colors.onSurfaceVariant.copy(alpha = 0.88f),
        unfocusedPlaceholderColor = colors.onSurfaceVariant.copy(alpha = 0.78f),
    )
}

/**
 * 在文件管理器中定位到文件所在文件夹(对齐 Win 版"打开位置"):
 * 1) vivo/iQOO 设备优先用黄色图标的“文件管理”定位到目录;
 * 2) 其他设备使用 externalstorage DocumentsProvider;
 * 3) 失败则依次打开系统“下载”列表或直接打开文件。
 */
fun openFolderSafe(context: android.content.Context, filePath: String) {
    val file = java.io.File(filePath)
    val dir = if (file.isDirectory) file else file.parentFile
    if (dir == null || !dir.exists()) {
        openFileSafe(context, filePath)
        return
    }
    val sdcard = android.os.Environment.getExternalStorageDirectory().absolutePath
    val path = dir.absolutePath
    if (path.startsWith(sdcard)) {
        val vivoFileManagerIntent = Intent("com.android.filemanager.FILE_OPEN").apply {
            component = ComponentName(
                "com.android.filemanager",
                "com.android.filemanager.FileManagerListActivity",
            )
            putExtra("OutsideOpenDir", true)
            putExtra("FilePathToBeOpenAfterScan", path)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(vivoFileManagerIntent) }.isSuccess) return

        val docId = "primary:" + path
            .removePrefix(sdcard)
            .removePrefix("/")

        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            docId
        )

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                uri,
                "vnd.android.document/directory"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val pm = context.packageManager

        val activities = pm.queryIntentActivities(
            intent,
            0
        )

        if (activities.isNotEmpty()) {
            // 优先打开支持目录浏览的文件管理器
            context.startActivity(intent)
            return
        }
    }
    runCatching {
        context.startActivity(
            android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return
    }
    openFileSafe(context, filePath)
}

/** 常见媒体扩展名 → MIME,用于"打开文件" */
fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "mp4", "m4a", "m4v" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "webm" -> "video/webm"
    "mp3" -> "audio/mpeg"
    "flac" -> "audio/flac"
    "opus" -> "audio/opus"
    "srt" -> "application/x-subrip"
    "jpg", "jpeg", "png", "webp" -> "image/*"
    else -> "application/octet-stream"
}

/**
 * 打开已下载文件,三级兜底保证一定有响应:
 * 播放器(ACTION_VIEW)→ 系统分享面板(ACTION_SEND)→ Toast 提示。
 */
fun openFileSafe(context: android.content.Context, path: String) {
    val file = java.io.File(path)
    if (path.isBlank() || !file.exists()) {
        android.widget.Toast.makeText(context, "文件不存在或已被移动", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val uri = runCatching {
        androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
    if (uri == null) {
        android.widget.Toast.makeText(context, "无法访问该文件", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val mime = mimeOf(path)
    val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(view)
        return
    } catch (_: Exception) {
    }
    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = mime
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(android.content.Intent.createChooser(share, "选择应用打开").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "未找到可打开该文件的应用", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** 状态胶囊,配色与桌面版一致 */
@Composable
fun StatusChip(status: String) {
    val color = StatusColors.of(status)
    val shape = RoundedCornerShape(7.dp)
    val label = com.su.downloader.data.model.TaskStatus.label(status)
    Box(
        Modifier
            .clip(shape)
            .background(color.copy(alpha = 0.13f), shape)
            .border(1.dp, color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

/** 蓝紫渐变进度条(与桌面版 QProgressBar chunk 一致) */
@Composable
fun GradientProgressBar(progress: Float, busy: Boolean = false, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val track = if (LocalIsDark.current) Color.White.copy(0.09f) else Color.Black.copy(0.08f)
    var fraction = 0f
    if (busy) {
        val transition = rememberInfiniteTransition(label = "busy")
        fraction = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1300)),
            label = "busyOffset",
        ).value
    }
    Canvas(modifier.fillMaxWidth().height(7.dp)) {
        val w = size.width
        val h = size.height
        val corner = CornerRadius(h / 2, h / 2)
        drawRoundRect(color = track, cornerRadius = corner)
        val brush = Brush.horizontalGradient(listOf(primary, tertiary))
        when {
            busy -> {
                val seg = w * 0.38f
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(fraction * (w - seg), 0f),
                    size = Size(seg, h),
                    cornerRadius = corner,
                )
            }
            progress > 0f -> drawRoundRect(
                brush = brush,
                size = Size(w * progress.coerceIn(0f, 1f), h),
                cornerRadius = corner,
            )
        }
    }
}
