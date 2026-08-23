package com.su.downloader.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

val LocalIsDark = staticCompositionLocalOf { true }

/** 深色 Liquid Glass 渐变背景(桌面版同款) */
private val DarkGradient = listOf(Color(0xFF10152A), Color(0xFF172849), Color(0xFF241A3F))
private val LightGradient = listOf(Color(0xFFEEF1FA), Color(0xFFE6EBF9), Color(0xFFEFE8FA))

@Composable
fun backgroundBrush(dark: Boolean): Brush =
    Brush.linearGradient(if (dark) DarkGradient else LightGradient)

@Composable
fun SuTheme(
    mode: String,
    preset: Int,
    dynamic: Boolean,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    val context = LocalContext.current
    val scheme = if (dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        schemeFor(preset, dark)
    }
    CompositionLocalProvider(LocalIsDark provides dark) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
