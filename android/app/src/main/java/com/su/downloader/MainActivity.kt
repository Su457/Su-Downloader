package com.su.downloader

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.su.downloader.data.model.AppConfig
import com.su.downloader.service.DownloadService
import com.su.downloader.ui.HistoryScreen
import com.su.downloader.ui.LoginScreen
import com.su.downloader.ui.QueueScreen
import com.su.downloader.ui.SettingsScreen
import com.su.downloader.ui.theme.LocalIsDark
import com.su.downloader.ui.theme.SuTheme
import com.su.downloader.ui.theme.backgroundBrush
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            val config by SuApp.configStore.config.collectAsState(initial = AppConfig())
            SuTheme(mode = config.themeMode, preset = config.themePreset, dynamic = config.dynamicColor) {
                AppRoot()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // 退到后台:保住前台服务继续下载,并把未完成任务落盘
        if (SuApp.queueManager.hasActiveWork) {
            runCatching { DownloadService.start(this) }
        }
        SuApp.instance.appScope.launch { SuApp.queueManager.persistNow() }
    }
}

@Composable
fun AppRoot() {
    val navController = rememberNavController()
    val stack by navController.currentBackStackEntryAsState()
    val route = stack?.destination?.route ?: "queue"
    val showBottomBar = route in setOf("queue", "history", "settings")
    val dark = LocalIsDark.current

    Box(Modifier.fillMaxSize().background(backgroundBrush(dark))) {
        Scaffold(
            containerColor = Color.Transparent,
        ) { padding ->
            Box(Modifier.padding(padding)) {
                NavHost(
                    navController,
                    startDestination = "queue",
                    // 页面切换:淡入淡出 + 轻微横移
                    enterTransition = {
                        val direction = topLevelSlideDirection(
                            from = initialState.destination.route,
                            to = targetState.destination.route,
                            fallback = 1,
                        )
                        fadeIn(tween(160)) + slideInHorizontally(tween(160)) { direction * it / 16 }
                    },
                    exitTransition = {
                        val direction = topLevelSlideDirection(
                            from = initialState.destination.route,
                            to = targetState.destination.route,
                            fallback = 1,
                        )
                        fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -direction * it / 16 }
                    },
                    popEnterTransition = {
                        val direction = topLevelSlideDirection(
                            from = initialState.destination.route,
                            to = targetState.destination.route,
                            fallback = -1,
                        )
                        fadeIn(tween(160)) + slideInHorizontally(tween(160)) { direction * it / 16 }
                    },
                    popExitTransition = {
                        val direction = topLevelSlideDirection(
                            from = initialState.destination.route,
                            to = targetState.destination.route,
                            fallback = -1,
                        )
                        fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { -direction * it / 16 }
                    },
                ) {
                    composable("queue") {
                        RouteScreen(
                            self = "queue",
                            current = route,
                            onSwipeLeft = { navController.navigateTopLevel("history") },
                        ) { QueueScreen() }
                    }
                    composable("history") {
                        RouteScreen(
                            self = "history",
                            current = route,
                            onSwipeRight = { navController.navigateTopLevel("queue") },
                        ) { HistoryScreen() }
                    }
                    composable("settings") {
                        RouteScreen(
                            self = "settings",
                            current = route,
                            onSwipeRight = { navController.navigateTopLevel("history") },
                        ) {
                            SettingsScreen(
                                onOpenLogin = {
                                    navController.navigate("login") { launchSingleTop = true }
                                },
                            )
                        }
                    }
                    composable("login") {
                        RouteScreen("login", route) {
                            LoginScreen(onDone = { navController.popBackStack() })
                        }
                    }
                }
            }
        }
        if (showBottomBar) {
            Box(Modifier.align(Alignment.BottomCenter)) {
                SuBottomBar(navController, route)
            }
        }
    }
}

/**
 * 切走中的页面盖上透明点击拦截层:切换动画期间新旧两页同时存在,
 * 不拦截的话快速点击会误触到上一页对应位置的内容。
 */
@Composable
private fun RouteScreen(
    self: String,
    current: String,
    onSwipeLeft: (() -> Unit)? = null,
    onSwipeRight: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val thresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
    val edgeGuardPx = with(LocalDensity.current) { 24.dp.toPx() }
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)
    val swipeEnabled = self == current && (onSwipeLeft != null || onSwipeRight != null)
    val visualDragOffset = remember(self) { mutableFloatStateOf(0f) }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                // 仅做合成层位移，避免整页缩放/透明度带来的额外绘制开销。
                translationX = visualDragOffset.floatValue * 0.58f
            }
            .topLevelPageSwipe(
                enabled = swipeEnabled,
                thresholdPx = thresholdPx,
                edgeGuardPx = edgeGuardPx,
                canSwipeLeft = onSwipeLeft != null,
                canSwipeRight = onSwipeRight != null,
                visualDragOffset = visualDragOffset,
                onSwipeLeft = { currentOnSwipeLeft?.invoke() },
                onSwipeRight = { currentOnSwipeRight?.invoke() },
            ),
    ) {
        content()
        if (self != current) {
            val interaction = remember { MutableInteractionSource() }
            Spacer(
                Modifier
                    .matchParentSize()
                    .clickable(interactionSource = interaction, indication = null) {},
            )
        }
    }
}

/**
 * 顶层页面的方向受限手势：只有允许的方向才会消费拖动。
 * 子控件（如历史记录左滑删除、设置滑块）先消费时，本手势会自动取消。
 */
private fun Modifier.topLevelPageSwipe(
    enabled: Boolean,
    thresholdPx: Float,
    edgeGuardPx: Float,
    canSwipeLeft: Boolean,
    canSwipeRight: Boolean,
    visualDragOffset: MutableFloatState,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier {
    if (!enabled) return this
    return pointerInput(thresholdPx, edgeGuardPx, canSwipeLeft, canSwipeRight) {
        coroutineScope {
            var settleJob: kotlinx.coroutines.Job? = null
            var transitionStarted = false
            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    settleJob?.cancel()
                    val startsAtSystemEdge = down.position.x <= edgeGuardPx ||
                        down.position.x >= size.width - edgeGuardPx
                    var overSlop = 0f
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, amount ->
                        val directionAllowed = !startsAtSystemEdge &&
                            ((amount < 0f && canSwipeLeft) || (amount > 0f && canSwipeRight))
                        if (directionAllowed) {
                            overSlop = amount
                            change.consume()
                        }
                    }
                    if (drag != null && drag.isConsumed) {
                        var distance = overSlop
                        var triggered = false

                        fun updateVisualOffset() {
                            visualDragOffset.floatValue = when {
                                canSwipeLeft && canSwipeRight -> distance.coerceIn(-thresholdPx, thresholdPx)
                                canSwipeLeft -> distance.coerceIn(-thresholdPx, 0f)
                                else -> distance.coerceIn(0f, thresholdPx)
                            }
                        }

                        fun triggerIfNeeded() {
                            val leftReached = canSwipeLeft && distance <= -thresholdPx
                            val rightReached = canSwipeRight && distance >= thresholdPx
                            if (!triggered && (leftReached || rightReached)) {
                                triggered = true
                                transitionStarted = true
                                if (leftReached) onSwipeLeft() else onSwipeRight()
                            }
                        }

                        updateVisualOffset()
                        // 快速甩动可能在越过 touch slop 时已经达到阈值。
                        triggerIfNeeded()
                        horizontalDrag(drag.id) { change ->
                            distance += change.positionChange().x
                            change.consume()
                            updateVisualOffset()
                            // 不再等待抬手；达到阈值的这一帧就开始切页动画。
                            triggerIfNeeded()
                        }

                        if (triggered) {
                            // 正常导航会取消本手势；若导航未发生，兜底恢复页面位置。
                            settleJob = launch {
                                delay(220)
                                visualDragOffset.floatValue = 0f
                            }
                        } else {
                            val startOffset = visualDragOffset.floatValue
                            settleJob = launch {
                                animate(
                                    initialValue = startOffset,
                                    targetValue = 0f,
                                    animationSpec = tween(120),
                                ) { value, _ ->
                                    visualDragOffset.floatValue = value
                                }
                            }
                        }
                    }
                }
            } finally {
                // 导航成功时保留当前位移，让旧页面从该位置继续退出，避免阈值处跳回原位。
                if (!transitionStarted) visualDragOffset.floatValue = 0f
            }
        }
    }
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo("queue") { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun topLevelSlideDirection(from: String?, to: String?, fallback: Int): Int {
    val routes = listOf("queue", "history", "settings")
    val fromIndex = routes.indexOf(from)
    val toIndex = routes.indexOf(to)
    return if (fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex) {
        if (toIndex > fromIndex) 1 else -1
    } else {
        fallback
    }
}

private data class NavItem(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun SuBottomBar(navController: NavHostController, current: String) {
    val dark = LocalIsDark.current
    val items = remember {
        listOf(
            NavItem("queue", "下载", Icons.Outlined.Download),
            NavItem("history", "历史", Icons.Outlined.History),
            NavItem("settings", "设置", Icons.Outlined.Settings),
        )
    }
    val barShape = RoundedCornerShape(22.dp)
    val glassBrush = Brush.verticalGradient(
        colors = if (dark) {
            listOf(
                Color(0xDE2B3454),
                Color(0xD51C2442),
            )
        } else {
            listOf(
                Color(0xF0FFFFFF),
                Color(0xE3E9EDFA),
            )
        },
    )
    val glassBorder = Brush.linearGradient(
        colors = if (dark) {
            listOf(
                Color.White.copy(alpha = 0.28f),
                MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                Color.White.copy(alpha = 0.08f),
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.96f),
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                Color.White.copy(alpha = 0.52f),
            )
        },
    )

    // 不使用实时模糊：用半透明层、渐变高光和细描边模拟轻量玻璃质感。
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .shadow(14.dp, barShape, clip = false)
                .clip(barShape)
                .background(glassBrush)
                .border(0.8.dp, glassBorder, barShape),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 5.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                items.forEach { item ->
                    val selected = item.route == current
                    SuNavigationItem(
                        modifier = Modifier.weight(1f),
                        item = item,
                        selected = selected,
                        onClick = { navController.navigateTopLevel(item.route) },
                    )
                }
            }
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(0.82f)
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = if (dark) 0.22f else 0.72f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun SuNavigationItem(
    item: NavItem,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val dark = LocalIsDark.current
    val content by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "navContent",
    )
    val selectionProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(220),
        label = "navSelectionProgress",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.97f,
        animationSpec = tween(220),
        label = "navScale",
    )
    val pillShape = RoundedCornerShape(16.dp)
    val primary = MaterialTheme.colorScheme.primary
    val pillBrush = Brush.verticalGradient(
        listOf(
            primary.copy(alpha = 0.22f * selectionProgress),
            Color.White.copy(alpha = (if (dark) 0.055f else 0.38f) * selectionProgress),
            primary.copy(alpha = 0.12f * selectionProgress),
        ),
    )
    val pillBorder = Color.White.copy(
        alpha = (if (dark) 0.20f else 0.72f) * selectionProgress,
    )
    Box(
        modifier
            .padding(horizontal = 3.dp)
            .height(50.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(pillShape)
                .background(pillBrush)
                .border(0.75.dp, pillBorder, pillShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(item.icon, contentDescription = item.label, tint = content, modifier = Modifier.size(21.dp))
            Text(
                item.label,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = content,
                modifier = Modifier.padding(start = 5.dp),
            )
        }
    }
}
