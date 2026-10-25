package com.su.downloader.ui.glass

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize

@Stable
class GlassBackdropState internal constructor(
    internal val layer: GraphicsLayer,
    internal val containsGlass: Boolean = true,
) {
    // Updated during placement without invalidating composition for every scroll frame.
    internal var screenOrigin by mutableStateOf(Offset.Zero)
    internal var screenSize by mutableStateOf(IntSize.Zero)
}

internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }
internal val LocalGlassSceneBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }

/**
 * Records two reusable display lists:
 * - the wallpaper layer is safe for glass surfaces embedded inside page content;
 * - the scene layer includes the wallpaper and the complete page, and is sampled by root overlays.
 *
 * Neither path copies pixels to a bitmap. Both replay the recorded RenderNode display list.
 */
@Composable
fun LiquidGlassScene(
    background: Brush,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
    overlay: @Composable () -> Unit,
) {
    if (Build.VERSION.SDK_INT < 33) {
        Box(modifier.background(background)) {
            content()
            overlay()
        }
        return
    }
    val wallpaperLayer = rememberGraphicsLayer()
    val sceneLayer = rememberGraphicsLayer()
    val wallpaperState = remember(wallpaperLayer) { GlassBackdropState(wallpaperLayer, containsGlass = false) }
    val sceneState = remember(sceneLayer) { GlassBackdropState(sceneLayer) }

    Box(modifier) {
        CompositionLocalProvider(
            LocalGlassBackdrop provides wallpaperState,
            LocalGlassSceneBackdrop provides sceneState,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned {
                        val origin = it.positionOnScreen()
                        wallpaperState.screenOrigin = origin
                        sceneState.screenOrigin = origin
                        wallpaperState.screenSize = it.size
                        sceneState.screenSize = it.size
                    }
                    .drawWithContent {
                        wallpaperLayer.record {
                            drawRect(background)
                        }
                        sceneLayer.record {
                            drawLayer(wallpaperLayer)
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(sceneLayer)
                    },
            ) {
                content()
            }
        }

        CompositionLocalProvider(
            LocalGlassBackdrop provides sceneState,
            LocalGlassSceneBackdrop provides sceneState,
        ) {
            overlay()
        }
    }
}

/**
 * The lens reads this sibling recording, never a recording containing the lens itself.
 * Wallpaper belongs only in the sampling recording. Replaying that recording on screen
 * would put a wallpaper-coloured rectangle over the containing glass card.
 */
@Composable
internal fun GlassBackdropCapture(
    state: GlassBackdropState,
    behind: GlassBackdropState?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .onGloballyPositioned {
                state.screenOrigin = it.positionOnScreen()
                state.screenSize = it.size
            }
            .drawWithContent {
                state.layer.record {
                    clipRect {
                        if (behind != null) {
                            val relative = state.screenOrigin - behind.screenOrigin
                            translate(-relative.x, -relative.y) { drawLayer(behind.layer) }
                        }
                        this@drawWithContent.drawContent()
                    }
                }
                // Display just the track; the lens reads the wallpaper-backed recording separately.
                clipRect { this@drawWithContent.drawContent() }
            },
    ) { content() }
}
