package com.su.downloader

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
                NavHost(navController, startDestination = "queue") {
                    composable("queue") { QueueScreen() }
                    composable("history") { HistoryScreen() }
                    composable("settings") { SettingsScreen(onOpenLogin = { navController.navigate("login") }) }
                    composable("login") { LoginScreen(onDone = { navController.popBackStack() }) }
                }
            }
        }
    }
}

private data class NavItem(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun SuBottomBar(navController: NavHostController, current: String) {
    val items = listOf(
        NavItem("queue", "下载", Icons.Outlined.Download),
        NavItem("history", "历史", Icons.Outlined.History),
        NavItem("settings", "设置", Icons.Outlined.Settings),
    )
    NavigationBar(
        containerColor = if (LocalIsDark.current) Color(0xE60A0F1F) else Color(0xF2F3F7FD),
        tonalElevation = 0.dp,
    ) {
        items.forEach { item ->
            val selected = item.route == current
            NavigationBarItem(
                selected = selected,
                onClick = {
                    navController.navigate(item.route) {
                        popUpTo("queue") { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Icon(item.icon, null) },
                label = { Text(item.label, fontSize = 10.5.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}
