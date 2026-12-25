package com.su.downloader.platform

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.core.view.WindowCompat

/** A derived display cache only; DataStore remains the source of appearance settings. */
internal data class LaunchColors(
    val mode: String = "system",
    val lightBackground: Int = 0xFFEEEEEF.toInt(),
    val darkBackground: Int = 0xFF131315.toInt(),
) {
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        "light" -> false
        "system" -> systemDark
        else -> true
    }
    fun background(systemDark: Boolean): Int = if (isDark(systemDark)) darkBackground else lightBackground
    fun applicationNightMode(): Int = when (mode) {
        "light" -> UiModeManager.MODE_NIGHT_NO
        "dark" -> UiModeManager.MODE_NIGHT_YES
        // For the app-local API, AUTO clears the override and follows the system.
        else -> UiModeManager.MODE_NIGHT_AUTO
    }
    companion object {
        fun fromArguments(args: Map<*, *>): LaunchColors {
            val mode = args["mode"] as? String
            require(mode in setOf("light", "dark", "system")) { "无效主题模式" }
            fun color(key: String): Int {
                val value = (args[key] as? Number)?.toLong() ?: error("缺少启动颜色")
                require(value in 0xFF000000L..0xFFFFFFFFL) { "启动背景必须为不透明颜色" }
                return value.toInt()
            }
            return LaunchColors(mode!!, color("lightBackground"), color("darkBackground"))
        }
    }
}

internal object LaunchTheme {
    private const val CACHE = "flutter_launch_theme"
    private fun read(context: Context): LaunchColors {
        val prefs = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        return LaunchColors(
            prefs.getString("mode", "system") ?: "system",
            prefs.getInt("light", 0xFFEEEEEF.toInt()),
            prefs.getInt("dark", 0xFF131315.toInt()),
        )
    }
    fun applyWindow(activity: Activity, colors: LaunchColors = read(activity)) {
        val systemDark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val dark = colors.isDark(systemDark)
        activity.window.setBackgroundDrawable(ColorDrawable(colors.background(systemDark)))
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    fun synchronize(activity: Activity, colors: LaunchColors) {
        val previous = read(activity)
        if (previous != colors) {
            activity.getSharedPreferences(CACHE, Context.MODE_PRIVATE).edit()
                .putString("mode", colors.mode)
                .putInt("light", colors.lightBackground)
                .putInt("dark", colors.darkBackground)
                .apply()
        }
        applyWindow(activity, colors)
        if (Build.VERSION.SDK_INT >= 31) {
            // Also persist day/night for Android's system-owned icon splash on the next launch.
            activity.getSystemService(UiModeManager::class.java)
                ?.setApplicationNightMode(colors.applicationNightMode())
        }
    }
}
