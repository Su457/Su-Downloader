package com.su.downloader.ui.glass

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.su.downloader.ui.theme.LocalIsDark

@Immutable
data class LiquidGlassStyle(
    val blurRadius: Dp,
    val refraction: Dp,
    val dispersion: Float,
    val saturation: Float,
    val highlight: Float,
    val tint: Color,
    val border: Color,
    val shadowElevation: Dp,
    val bevelWidth: Dp = 12.dp,
    val rimWidth: Dp = 0.9.dp,
    val heldZoom: Float = 1f,
)

object LiquidGlassDefaults {
    @Composable
    fun cardStyle(): LiquidGlassStyle {
        val dark = LocalIsDark.current
        val colors = MaterialTheme.colorScheme
        return LiquidGlassStyle(
            blurRadius = 12.dp,
            refraction = 11.dp,
            dispersion = 0f,
            saturation = 1.18f,
            highlight = if (dark) 0.38f else 0.52f,
            tint = if (dark) {
                colors.surface.copy(alpha = 0.62f)
            } else {
                Color.White.copy(alpha = 0.60f)
            },
            border = Color.White.copy(alpha = if (dark) 0.10f else 0.32f),
            shadowElevation = if (dark) 0.dp else 2.dp,
        )
    }

    @Composable
    fun navigationStyle(): LiquidGlassStyle {
        val dark = LocalIsDark.current
        val colors = MaterialTheme.colorScheme
        return LiquidGlassStyle(
            blurRadius = 3.dp,
            refraction = 21.dp,
            dispersion = 0f,
            saturation = 1.38f,
            highlight = if (dark) 0.36f else 0.56f,
            tint = if (dark) {
                colors.surface.copy(alpha = 0.36f)
            } else {
                Color.White.copy(alpha = 0.24f)
            },
            border = Color.White.copy(alpha = if (dark) 0.12f else 0.38f),
            shadowElevation = 0.dp,
            bevelWidth = 17.dp,
            rimWidth = 0.75.dp,
        )
    }

    @Composable
    fun lensStyle(intensity: Float = 1f): LiquidGlassStyle {
        val dark = LocalIsDark.current
        val amount = intensity.coerceIn(0f, 1f)
        return LiquidGlassStyle(
            blurRadius = 0.dp,
            refraction = (7f + 3f * amount).dp,
            dispersion = 0.10f + 0.04f * amount,
            saturation = 1.16f,
            highlight = if (dark) 0.54f else 0.78f,
            tint = Color.White.copy(alpha = (if (dark) 0.08f else 0.12f) * amount),
            border = Color.White.copy(alpha = (if (dark) 0.16f else 0.4f) * amount),
            shadowElevation = 0.dp,
            bevelWidth = 11.dp,
            heldZoom = 1.16f,
        )
    }

    @Composable
    internal fun smallLensStyle(enabled: Boolean = true): LiquidGlassStyle = lensStyle(
        intensity = if (enabled) 1f else 0.45f,
    ).copy(
        refraction = 3.dp,
        bevelWidth = 4.dp,
        dispersion = 0.06f,
        heldZoom = 1.08f,
    )

    @Composable
    internal fun trackStyle(selected: Boolean = false, enabled: Boolean = true): LiquidGlassStyle =
        controlStyle(prominent = selected).let { style ->
            style.copy(
                refraction = 3.dp,
                dispersion = 0f,
                bevelWidth = 3.dp,
                shadowElevation = 0.dp,
                tint = style.tint.copy(alpha = style.tint.alpha * if (enabled) 1f else 0.45f),
            )
        }

    @Composable
    fun controlStyle(prominent: Boolean = false): LiquidGlassStyle {
        val dark = LocalIsDark.current
        val colors = MaterialTheme.colorScheme
        return LiquidGlassStyle(
            blurRadius = if (prominent) 5.dp else 3.dp,
            refraction = if (prominent) 20.dp else 16.dp,
            dispersion = 0.24f,
            saturation = 1.3f,
            highlight = if (dark) 0.48f else 0.68f,
            tint = if (prominent) {
                colors.primary.copy(alpha = if (dark) 0.28f else 0.20f)
            } else if (dark) {
                colors.surface.copy(alpha = 0.28f)
            } else {
                Color.White.copy(alpha = 0.20f)
            },
            border = Color.White.copy(alpha = if (dark) 0.12f else 0.38f),
            shadowElevation = if (dark) 0.dp else 3.dp,
            bevelWidth = if (prominent) 16.dp else 13.dp,
        )
    }

    @Composable
    fun selectionStyle(): LiquidGlassStyle {
        val dark = LocalIsDark.current
        return controlStyle().copy(
            tint = MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.22f else 0.16f),
            refraction = 10.dp,
            bevelWidth = 10.dp,
        )
    }

    @Composable
    fun sheetStyle(): LiquidGlassStyle {
        val dark = LocalIsDark.current
        return LiquidGlassStyle(
            blurRadius = 16.dp,
            refraction = 10.dp,
            dispersion = 0.12f,
            saturation = 1.12f,
            highlight = if (dark) 0.34f else 0.5f,
            tint = if (dark) {
                Color(0xFF121A31).copy(alpha = 0.78f)
            } else {
                Color.White.copy(alpha = 0.8f)
            },
            border = Color.White.copy(alpha = if (dark) 0.10f else 0.32f),
            shadowElevation = if (dark) 0.dp else 4.dp,
        )
    }
}
