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
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
            bottomBar = { if (showBottomBar) SuBottomBar(navController, route) },
        ) { padding ->
            Box(Modifier.padding(padding)) {
                NavHost(
                    navController,
                    startDestination = "queue",
                    // 页面切换:淡入淡出 + 轻微横移
                    enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 14 } },
                    exitTransition = { fadeOut(tween(180)) },
                    popEnterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(220)) { -it / 14 } },
                    popExitTransition = { fadeOut(tween(180)) },
                ) {
                    composable("queue") { RouteScreen("queue", route) { QueueScreen() } }
                    composable("history") { RouteScreen("history", route) { HistoryScreen() } }
                    composable("settings") {
                        RouteScreen("settings", route) {
                            SettingsScreen(onOpenLogin = { navController.navigate("login") })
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
    }
}

/**
 * 切走中的页面盖上透明点击拦截层:切换动画期间新旧两页同时存在,
 * 不拦截的话快速点击会误触到上一页对应位置的内容。
 */
@Composable
private fun RouteScreen(self: String, current: String, content: @Composable () -> Unit) {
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

private data class NavItem(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun SuBottomBar(navController: NavHostController, current: String) {
    val items = remember {
        listOf(
            NavItem("queue", "下载", Icons.Outlined.Download),
            NavItem("history", "历史", Icons.Outlined.History),
            NavItem("settings", "设置", Icons.Outlined.Settings),
        )
    }
    // 透明悬浮导航；选中态只强调图标和短指示线，避免整块矩形割裂背景。
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            items.forEach { item ->
                val selected = item.route == current
                SuNavigationItem(
                    modifier = Modifier.weight(1f),
                    item = item,
                    selected = selected,
                    onClick = {
                        navController.navigate(item.route) {
                            popUpTo("queue") { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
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
    val container by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
        label = "navContainer",
    )
    val content by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "navContent",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.96f,
        label = "navScale",
    )
    Box(
        modifier
            .padding(horizontal = 7.dp, vertical = 8.dp)
            .height(46.dp)
            .clip(RoundedCornerShape(15.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(31.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(container),
                contentAlignment = Alignment.Center,
            ) {
                Icon(item.icon, contentDescription = item.label, tint = content, modifier = Modifier.size(21.dp))
            }
            Text(
                item.label,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = content,
                modifier = Modifier.padding(start = 5.dp),
            )
        }
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .width(18.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(content),
            )
        }
    }
}
