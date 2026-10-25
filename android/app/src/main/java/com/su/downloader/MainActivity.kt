package com.su.downloader

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.su.downloader.ui.glass.LiquidGlassScene
import com.su.downloader.ui.glass.LiquidBottomBar
import com.su.downloader.ui.theme.LocalIsDark
import com.su.downloader.ui.theme.SuTheme
import com.su.downloader.ui.theme.backgroundBrush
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
    val pagerRoutes = remember { listOf("queue", "history", "settings") }
    val pagerState = rememberPagerState(pageCount = { pagerRoutes.size })
    val queueListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val settingsScrollState = rememberScrollState()
    var historySearchDismissRequest by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val stack by navController.currentBackStackEntryAsState()
    val route = stack?.destination?.route ?: "queue"
    val selectedRoute = if (route == "queue") pagerRoutes[pagerState.currentPage] else route
    val showBottomBar = route == "queue"
    val dark = LocalIsDark.current

    LiquidGlassScene(
        background = backgroundBrush(dark),
        modifier = Modifier.fillMaxSize(),
        content = {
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
                            RouteScreen(self = "queue", current = route) {
                                HorizontalPager(
                                    state = pagerState,
                                    modifier = Modifier.fillMaxSize(),
                                    beyondViewportPageCount = 2,
                                    key = { page -> pagerRoutes[page] },
                                ) { page ->
                                    when (pagerRoutes[page]) {
                                        "queue" -> QueueScreen(listState = queueListState)
                                        "history" -> HistoryScreen(
                                            listState = historyListState,
                                            dismissRevealed = pagerState.isScrollInProgress,
                                            isActive = route == "queue" && pagerState.currentPage == page &&
                                                !pagerState.isScrollInProgress,
                                            dismissSearchRequest = historySearchDismissRequest,
                                        )
                                        "settings" -> SettingsScreen(
                                            scrollState = settingsScrollState,
                                            onOpenLogin = {
                                                navController.navigate("login") { launchSingleTop = true }
                                            },
                                        )
                                    }
                                }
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
        },
        overlay = {
            Box(Modifier.fillMaxSize()) {
                if (showBottomBar) {
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        SuBottomBar(
                            current = selectedRoute,
                            pagePosition = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                            onSelect = { targetRoute ->
                                historySearchDismissRequest += 1
                                val page = pagerRoutes.indexOf(targetRoute)
                                if (page >= 0) {
                                    scope.launch { pagerState.animateScrollToPage(page) }
                                }
                            },
                        )
                    }
                }
            }
        },
    )
}

/**
 * 切走中的页面盖上透明点击拦截层:切换动画期间新旧两页同时存在,
 * 不拦截的话快速点击会误触到上一页对应位置的内容。
 */
@Composable
private fun RouteScreen(
    self: String,
    current: String,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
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

private fun topLevelSlideDirection(from: String?, to: String?, fallback: Int): Int {
    val routes = listOf("queue", "login")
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
private fun SuBottomBar(current: String, pagePosition: () -> Float, onSelect: (String) -> Unit) {
    if (Build.VERSION.SDK_INT >= 33) {
        LiquidBottomBar(current, pagePosition, onSelect)
        return
    }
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
                        onClick = { onSelect(item.route) },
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
