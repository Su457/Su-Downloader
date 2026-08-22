package com.su.downloader.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** 主题预设色板:主色 + 渐变辅色(用于进度条/FAB 渐变) */
data class PresetColor(val name: String, val primary: Color, val tertiary: Color)

val ThemePresets = listOf(
    PresetColor("蓝紫(默认)", Color(0xFF8D9BFF), Color(0xFFC08BFF)),
    PresetColor("青碧", Color(0xFF3BC6CE), Color(0xFF6FD3C0)),
    PresetColor("翡翠绿", Color(0xFF3CBE82), Color(0xFF8ED67A)),
    PresetColor("樱粉", Color(0xFFEC82B4), Color(0xFFE8A2E8)),
    PresetColor("落日橙", Color(0xFFF0924E), Color(0xFFE8B04E)),
    PresetColor("绯红", Color(0xFFEF6B6B), Color(0xFFE86E9E)),
    PresetColor("琥珀金", Color(0xFFDDB13F), Color(0xFFC9CC66)),
    PresetColor("灰蓝", Color(0xFF8AA3CC), Color(0xFF7FB6C9)),
)

/** 任务状态色,与桌面版 components.py status_colors 一致 */
object StatusColors {
    val completed = Color(0xFF7EE2AD)
    val failed = Color(0xFFFF919C)
    val cancelled = Color(0xFF9EABC9)
    val paused = Color(0xFFFFD27E)
    val processing = Color(0xFFB7A1FF)
    val downloading = Color(0xFFAEBCCF)
    val queued = Color(0xFF9EABC9)

    fun of(status: String): Color = when (status) {
        "completed" -> completed
        "failed" -> failed
        "cancelled" -> cancelled
        "paused" -> paused
        "processing" -> processing
        "queued", "cancelling" -> queued
        else -> downloading
    }
}

/** 由预设主色推导整套 Material 3 配色(Liquid Glass 风格) */
fun schemeFor(presetIndex: Int, dark: Boolean): androidx.compose.material3.ColorScheme {
    val preset = ThemePresets[presetIndex.coerceIn(0, ThemePresets.size - 1)]
    return if (dark) {
        val bg = lerp(Color(0xFF0E1326), preset.primary, 0.05f)
        androidx.compose.material3.darkColorScheme(
            primary = preset.primary,
            onPrimary = Color(0xFF0B0F1E),
            primaryContainer = lerp(preset.primary, Color.Black, 0.55f),
            onPrimaryContainer = lerp(preset.primary, Color.White, 0.82f),
            secondary = lerp(preset.primary, Color.White, 0.18f),
            onSecondary = Color(0xFF0B0F1E),
            secondaryContainer = lerp(preset.primary, Color.Black, 0.68f),
            onSecondaryContainer = lerp(preset.primary, Color.White, 0.86f),
            tertiary = preset.tertiary,
            onTertiary = Color(0xFF0B0F1E),
            background = bg,
            onBackground = Color(0xFFE8EDFF),
            surface = lerp(bg, Color.White, 0.04f),
            onSurface = Color(0xFFE8EDFF),
            surfaceVariant = lerp(bg, Color.White, 0.08f),
            onSurfaceVariant = Color(0xFF9FACCB),
            outline = Color(0xFF4A5470),
            outlineVariant = Color(0xFF2A3350),
            error = Color(0xFFFF919C),
            onError = Color(0xFF2B0A10),
        )
    } else {
        val bg = lerp(Color(0xFFF3F5FC), preset.primary, 0.06f)
        androidx.compose.material3.lightColorScheme(
            primary = lerp(preset.primary, Color.Black, 0.18f),
            onPrimary = Color.White,
            primaryContainer = lerp(preset.primary, Color.White, 0.72f),
            onPrimaryContainer = lerp(preset.primary, Color.Black, 0.55f),
            secondary = lerp(preset.primary, Color.Black, 0.08f),
            onSecondary = Color.White,
            secondaryContainer = lerp(preset.primary, Color.White, 0.78f),
            onSecondaryContainer = lerp(preset.primary, Color.Black, 0.5f),
            tertiary = lerp(preset.tertiary, Color.Black, 0.12f),
            onTertiary = Color.White,
            background = bg,
            onBackground = Color(0xFF1A2138),
            surface = Color.White,
            onSurface = Color(0xFF1A2138),
            surfaceVariant = lerp(bg, Color.White, 0.6f),
            onSurfaceVariant = Color(0xFF5A6480),
            outline = Color(0xFF8D97B4),
            outlineVariant = Color(0xFFD8DEF0),
            error = Color(0xFFD64550),
            onError = Color.White,
        )
    }
}
