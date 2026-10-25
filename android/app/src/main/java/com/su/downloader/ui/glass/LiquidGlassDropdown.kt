package com.su.downloader.ui.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.su.downloader.ui.theme.LocalIsDark

/** End-aligned below the selector; flip above when the lower viewport is too small. */
internal class GlassDropdownPositionProvider(
    private val margin: Int,
    private val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - popupContentSize.width
        } else {
            anchorBounds.left
        }
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = when {
            below + popupContentSize.height <= windowSize.height - margin -> below
            above >= margin -> above
            else -> below
        }
        return IntOffset(
            x.coerceIn(margin, (windowSize.width - margin - popupContentSize.width).coerceAtLeast(margin)),
            y.coerceIn(margin, (windowSize.height - margin - popupContentSize.height).coerceAtLeast(margin)),
        )
    }
}

@Composable
internal fun LiquidGlassDropdown(
    name: String,
    selected: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second ?: selected
    val colors = MaterialTheme.colorScheme
    val dark = LocalIsDark.current
    val interactions = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(18.dp)
    val arrowRotation by animateFloatAsState(if (expanded) 180f else 0f, label = "dropdownArrow")
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) expanded = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val density = LocalDensity.current
    val positionProvider = remember(density) {
        with(density) { GlassDropdownPositionProvider(margin = 16.dp.roundToPx(), gap = 2.dp.roundToPx()) }
    }
    val configuration = LocalConfiguration.current
    val menuWidth = minOf(184.dp, (configuration.screenWidthDp.dp - 32.dp).coerceAtLeast(48.dp))
    val menuHeight = minOf(288.dp, (configuration.screenHeightDp.dp - 32.dp).coerceAtLeast(48.dp))
    val selectorStyle = LiquidGlassDefaults.controlStyle().copy(
        blurRadius = 5.dp,
        refraction = 5.dp,
        dispersion = 0f,
        bevelWidth = 6.dp,
        tint = colors.primary.copy(alpha = if (dark) 0.14f else 0.06f),
        shadowElevation = 0.dp,
    )

    // The 48dp touch target wraps a visually compact 34dp glass capsule.
    Box(
        Modifier.widthIn(min = 88.dp, max = 180.dp).height(48.dp)
            .semantics {
                contentDescription = "$name，$label"
                stateDescription = if (expanded) "已展开" else "已收起"
            }
            .clickable(
                enabled = options.isNotEmpty(),
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
            ) { expanded = !expanded },
        contentAlignment = Alignment.CenterEnd,
    ) {
        LiquidGlassSurface(
            modifier = Modifier.height(34.dp),
            shape = shape,
            cornerRadius = 18.dp,
            style = selectorStyle,
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    label,
                    modifier = Modifier.weight(1f, fill = false),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Outlined.ExpandMore, null,
                    modifier = Modifier.size(16.dp).rotate(arrowRotation),
                    tint = colors.primary,
                )
            }
        }
        if (expanded) {
            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                // Sample the page, not this popup, so the backdrop cannot include itself.
                LiquidGlassSurface(
                    backdrop = LocalGlassSceneBackdrop.current,
                    modifier = Modifier.width(menuWidth),
                    shape = RoundedCornerShape(20.dp),
                    cornerRadius = 20.dp,
                    style = LiquidGlassDefaults.cardStyle().copy(
                        blurRadius = 12.dp,
                        refraction = 6.dp,
                        bevelWidth = 8.dp,
                        dispersion = 0f,
                        tint = colors.surface.copy(alpha = if (dark) 0.88f else 0.84f),
                        shadowElevation = if (dark) 0.dp else 2.dp,
                    ),
                ) {
                    Column(
                        Modifier.heightIn(max = menuHeight)
                            .verticalScroll(rememberScrollState())
                            .selectableGroup()
                            .padding(6.dp),
                    ) {
                        options.forEach { (value, optionLabel) ->
                            val isSelected = value == selected
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(colors.primary.copy(alpha = if (isSelected) 0.12f else 0f))
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = {
                                            expanded = false
                                            onSelect(value)
                                        },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    optionLabel,
                                    modifier = Modifier.weight(1f),
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = colors.onSurface,
                                )
                                if (isSelected) Icon(
                                    Icons.Outlined.Check, null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
