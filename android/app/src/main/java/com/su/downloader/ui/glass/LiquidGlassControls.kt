package com.su.downloader.ui.glass

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.su.downloader.ui.theme.LocalIsDark
import kotlin.math.roundToInt

/** Only the track is recorded: the moving lens must never sample a layer containing itself. */
@Composable
private fun rememberTrackBackdrop(): GlassBackdropState? {
    if (Build.VERSION.SDK_INT < 33) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdropState(layer) }
}

@Composable
private fun TrackBackdrop(
    state: GlassBackdropState?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (state == null) {
        Box(modifier) { content() }
    } else {
        GlassBackdropCapture(state, LocalGlassBackdrop.current, modifier, content)
    }
}

@Composable
internal fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressure = animateFloatAsState(
        if (enabled && pressed) 1f else 0f,
        spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "glassSwitchPressure",
    )
    val position = animateFloatAsState(
        if (checked) 1f else 0f,
        spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "glassSwitchPosition",
    )
    val backdrop = rememberTrackBackdrop()
    Box(
        modifier
            .size(width = 52.dp, height = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interaction,
                indication = null,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 52.dp, height = 32.dp)) {
            TrackBackdrop(backdrop, Modifier.fillMaxSize()) {
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(16.dp),
                    cornerRadius = 16.dp,
                    style = LiquidGlassDefaults.trackStyle(selected = checked, enabled = enabled),
                ) {}
            }
            LiquidGlassSurface(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset {
                        IntOffset(
                            (4.dp.toPx() + 20.dp.toPx() * position.value.coerceIn(0f, 1f)).roundToInt(),
                            0,
                        )
                    }
                    .size(24.dp)
                    .alpha(if (enabled) 1f else 0.45f),
                backdrop = backdrop,
                shape = CircleShape,
                cornerRadius = 12.dp,
                style = LiquidGlassDefaults.smallLensStyle(enabled),
                pressProgressProvider = { pressure.value },
            ) {}
        }
    }
}

internal fun glassSliderFraction(value: Float, range: ClosedFloatingPointRange<Float>): Float {
    val span = range.endInclusive - range.start
    return if (span > 0f) ((value - range.start) / span).coerceIn(0f, 1f) else 0f
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiquidGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val dragged by interaction.collectIsDraggedAsState()
    val pressure = animateFloatAsState(
        if (enabled && (pressed || dragged)) 1f else 0f,
        spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "glassSliderPressure",
    )
    val backdrop = rememberTrackBackdrop()
    val dark = LocalIsDark.current
    val colors = MaterialTheme.colorScheme
    val activeTrack = Brush.horizontalGradient(
        listOf(
            colors.primary.copy(alpha = if (enabled) 0.78f else 0.20f),
            colors.primary.copy(alpha = if (enabled) 0.48f else 0.12f),
        ),
    )
    val thumbStyle = LiquidGlassDefaults.smallLensStyle(enabled).copy(
        tint = colors.primary.copy(alpha = if (dark) 0.52f else 0.25f),
        refraction = 1.5.dp,
        dispersion = 0f,
        highlight = if (dark) 0.12f else 0.16f,
        rimWidth = 0.6.dp,
        border = colors.primary.copy(alpha = 0.20f),
    )
    // Material owns input, snapping and progress semantics; the slots replace drawing only.
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.heightIn(min = 48.dp),
        thumb = {
            LiquidGlassSurface(
                modifier = Modifier.size(20.dp)
                    .alpha(if (enabled) 1f else 0.45f),
                backdrop = backdrop,
                shape = CircleShape,
                cornerRadius = 10.dp,
                style = thumbStyle,
                // Let the glass outline expand with pressure; no fixed border underneath it.
                pressProgressProvider = { pressure.value },
                contentAlignment = Alignment.Center,
            ) {}
        },
        track = { state ->
            TrackBackdrop(backdrop, Modifier.fillMaxWidth().height(32.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth().height(8.dp)
                            .border(0.5.dp, colors.onSurface.copy(alpha = 0.10f), RoundedCornerShape(4.dp)),
                        shape = RoundedCornerShape(4.dp),
                        cornerRadius = 4.dp,
                        style = LiquidGlassDefaults.trackStyle(enabled = enabled).copy(
                            tint = colors.onSurface.copy(alpha = if (enabled) 0.08f else 0.035f),
                            refraction = 1.dp,
                            highlight = 0.18f,
                        ),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(glassSliderFraction(state.value, state.valueRange))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(4.dp))
                                .background(activeTrack),
                        )
                    }
                }
            }
        },
    )
}
