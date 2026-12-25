package com.su.downloader.platform

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class RomGuide(
    val vendorKey: String,
    val vendorTitle: String,
    val steps: List<String>,
    val note: String,
)

object RomKeepAlive {
    fun detectRomGuide(manufacturer: String, brand: String = ""): RomGuide {
        val names = listOf(manufacturer, brand).map { it.trim().lowercase() }
        fun matches(vararg brands: String) = names.any { name ->
            brands.any { name == it || name.startsWith("$it ") }
        }
        return when {
            matches("vivo", "iqoo") -> RomGuide(
                "vivo", "vivo / iQOO（OriginOS）",
                listOf(
                    "在「电池 → 后台耗电管理」中允许 Su Downloader 后台高耗电。",
                    "在「应用管理 → 权限管理 → 自启动」中开启自启动。",
                    "打开多任务视图，下拉应用卡片并锁定。",
                ),
                "部分机型可在 i 管家中找到自启动管理。",
            )
            matches("xiaomi", "redmi", "poco") -> RomGuide(
                "xiaomi", "小米 / Redmi（HyperOS / MIUI）",
                listOf(
                    "打开应用详情，将「省电策略」设为「无限制」。",
                    "在「权限管理」中开启后台自启动。",
                    "打开多任务视图，长按应用卡片并点按锁形图标。",
                ),
                "部分版本可在手机管家的「加速设置」中锁定应用。",
            )
            matches("oppo", "oneplus", "realme") -> RomGuide(
                "oppo", "OPPO / 一加 / realme（ColorOS）",
                listOf(
                    "在应用详情的「耗电管理」中选择「允许完全后台行为」。",
                    "在「自启动管理」中允许 Su Downloader 自启动。",
                    "在电池设置中为此应用关闭「休眠应用」。",
                ),
                "部分版本将后台权限放在「应用耗电管理」中。",
            )
            matches("huawei", "honor") -> RomGuide(
                "huawei", "华为 / 荣耀（HarmonyOS / MagicOS）",
                listOf(
                    "打开「电池 → 应用启动管理」，找到 Su Downloader。",
                    "关闭自动管理，改为手动管理。",
                    "开启「允许自启动」「允许关联启动」和「允许后台活动」。",
                ),
                "若找不到入口，可在系统设置中搜索「启动管理」。",
            )
            matches("samsung") -> RomGuide(
                "samsung", "三星（One UI）",
                listOf(
                    "打开应用详情，将「电池」设为「不受限制」。",
                    "在「电池 → 后台使用限制」中，从深度休眠列表移除 Su Downloader。",
                ),
                "也可将应用加入「从不自动休眠的应用程序」。",
            )
            else -> RomGuide(
                "generic", "通用 Android 设备",
                listOf(
                    "在电池设置中找到 Su Downloader，将电池优化设为「不受限制」。",
                    "打开应用详情，在「电池」中允许后台运行。",
                ),
                "菜单名称随系统版本而异，可在设置中搜索「电池优化」。",
            )
        }
    }

    fun guide(activity: Activity): Map<String, Any> {
        val guide = detectRomGuide(Build.MANUFACTURER, Build.BRAND)
        val unrestricted = runCatching {
            activity.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(activity.packageName) == true
        }.getOrDefault(false)
        return mapOf(
            "vendorKey" to guide.vendorKey, "vendorTitle" to guide.vendorTitle,
            "steps" to guide.steps, "note" to guide.note,
            "ignoringBatteryOptimizations" to unrestricted,
        )
    }

    fun openSettings(activity: Activity, target: String) {
        require(target == "battery" || target == "details") { "未知设置页面" }
        fun open(intent: Intent) = runCatching { activity.startActivity(intent) }.isSuccess
        if (target == "battery" && open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return
        val uri = Uri.fromParts("package", activity.packageName, null)
        check(open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))) {
            "无法打开系统设置，请手动进入应用详情"
        }
    }
}
