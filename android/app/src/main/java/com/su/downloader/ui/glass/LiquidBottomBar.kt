package com.su.downloader.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Nearest tab, shared by drag release and the highlighted label. */
internal fun glassTabIndex(position: Float, count: Int): Int =
    if (count <= 1 || !position.isFinite()) 0 else position.roundToInt().coerceIn(0, count - 1)

internal data class GlassTrail(val offset: Float, val halfWidth: Float, val halfHeight: Float, val reach: Float)

internal fun glassTrail(anchor: Float, position: Float, tabWidth: Float, lensHeight: Float): GlassTrail {
    val distance = abs(anchor - position).coerceIn(0f, 1f)
    return GlassTrail(
        offset = (anchor - position) * tabWidth,
        halfWidth = tabWidth * 0.24f * (1f - distance),
        halfHeight = lensHeight * 0.25f * (1f - distance),
        reach = lensHeight * 0.32f * 4f * distance * (1f - distance),
    )
}

/** The bar is recorded first; a sibling lens refracts that recording, including labels. */
@Composable
fun LiquidBottomBar(current: String, pagePosition: () -> Float, onSelect: (String) -> Unit) {
    val routes = remember { listOf("queue", "history", "settings") }
    val labels = remember { listOf("队列", "历史", "设置") }
    val icons = remember { listOf(Icons.Outlined.Download, Icons.Outlined.History, Icons.Outlined.Settings) }
    val interactions = remember { routes.map { MutableInteractionSource() } }
    val pressed0 by interactions[0].collectIsPressedAsState()
    val pressed1 by interactions[1].collectIsPressedAsState()
    val pressed2 by interactions[2].collectIsPressedAsState()
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var returning by remember { mutableStateOf(false) }
    var stretch by remember { mutableFloatStateOf(0f) }
    var anchor by remember { mutableIntStateOf(routes.indexOf(current).coerceAtLeast(0)) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val settledPosition = remember { Animatable(0f) }
    val latestPagePosition by rememberUpdatedState(pagePosition)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val scope = rememberCoroutineScope()
    val pressure = animateFloatAsState(
        if (pressed0 || pressed1 || pressed2 || dragPosition != null) 1f else 0f,
        spring(dampingRatio = 0.72f, stiffness = 460f),
        label = "glassNavPressure",
    )
    val position = remember {
        { (dragPosition ?: if (returning) settledPosition.value else latestPagePosition()).coerceIn(0f, 2f) }
    }
    val hovered by remember { derivedStateOf { glassTabIndex(position(), routes.size) } }
    val motion = remember { LiquidGlassMotion() }
    val lensLayer = rememberGraphicsLayer()
    val lensBackdrop = remember(lensLayer) { GlassBackdropState(lensLayer) }
    val pageBackdrop = LocalGlassBackdrop.current

    LaunchedEffect(Unit) {
        snapshotFlow { position() }.collect { value ->
            val nearest = glassTabIndex(value, routes.size)
            if (dragPosition == null && !returning && abs(value - nearest) < 0.002f) anchor = nearest
        }
    }

    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(88.dp)) {
            val itemWidth = (maxWidth - 8.dp) / routes.size
            val lensWidth = itemWidth - 6.dp
            val itemPixels = with(androidx.compose.ui.platform.LocalDensity.current) { itemWidth.toPx() }
            GlassBackdropCapture(lensBackdrop, pageBackdrop, Modifier.fillMaxSize()) {
                LiquidGlassSurface(
                    modifier = Modifier.align(Alignment.Center).fillMaxWidth().height(64.dp)
                        .pointerInput(itemPixels) {
                            detectHorizontalDragGestures(
                                onDragStart = { point ->
                                    settleJob?.cancel()
                                    returning = false
                                    dragPosition = ((point.x - 4.dp.toPx()) / itemPixels - 0.5f).coerceIn(0f, 2f)
                                },
                                onDragCancel = {
                                    dragPosition = null
                                    stretch = 0f
                                },
                                onDragEnd = {
                                    val released = dragPosition ?: position()
                                    val target = glassTabIndex(released, routes.size)
                                    returning = true
                                    dragPosition = null
                                    latestOnSelect(routes[target])
                                    settleJob = scope.launch {
                                        settledPosition.snapTo(released)
                                        settledPosition.animateTo(target.toFloat(), spring(0.68f, 420f)) {
                                            stretch = (abs(velocity) * itemPixels * 0.008f).coerceAtMost(itemPixels * 0.18f)
                                        }
                                        stretch = 0f
                                        anchor = target
                                        returning = false
                                    }
                                },
                            ) { change, amount ->
                                change.consume()
                                dragPosition = ((dragPosition ?: position()) + amount / itemPixels).coerceIn(0f, 2f)
                                stretch = (abs(amount) * 0.6f).coerceAtMost(itemPixels * 0.18f)
                            }
                        },
                    shape = RoundedCornerShape(50),
                    cornerRadius = 32.dp,
                    style = LiquidGlassDefaults.navigationStyle(),
                ) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        routes.forEachIndexed { index, route ->
                            val active = index == hovered
                            val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            Column(
                                Modifier.weight(1f).height(64.dp)
                                    .semantics { selected = current == route }
                                    .clickable(
                                        interactionSource = interactions[index],
                                        indication = null,
                                        role = Role.Tab,
                                        onClick = {
                                            settleJob?.cancel()
                                            returning = false
                                            stretch = 0f
                                            latestOnSelect(route)
                                        },
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(icons[index], null, tint = color, modifier = Modifier.size(24.dp))
                                Text(
                                    labels[index], color = color, fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            LiquidGlassSurface(
                modifier = Modifier
                    .offset {
                        val livePosition = position()
                        val held = pressure.value.coerceIn(0f, 1f)
                        motion.swellX = itemPixels * 0.06f * held + stretch / 2f
                        motion.swellY = (8.dp.toPx() * held - stretch * 0.12f).coerceAtLeast(0f)
                        val trail = glassTrail(anchor.toFloat(), livePosition, itemPixels, 56.dp.toPx())
                        motion.trailX = trail.offset
                        motion.trailHalfWidth = trail.halfWidth
                        motion.trailHalfHeight = trail.halfHeight
                        motion.join = trail.reach
                        IntOffset((7.dp.toPx() + itemPixels * livePosition).roundToInt(), 16.dp.roundToPx())
                    }
                    .width(lensWidth).height(56.dp),
                backdrop = lensBackdrop,
                shape = RoundedCornerShape(50),
                cornerRadius = 28.dp,
                style = LiquidGlassDefaults.lensStyle(),
                pressProgressProvider = { pressure.value },
                motion = motion,
            ) {}
        }
    }
}
