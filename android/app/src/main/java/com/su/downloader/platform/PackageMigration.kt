package com.su.downloader.platform

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

private const val RELEASE_PACKAGE = "com.su.downloader"
private const val PREVIEW_PACKAGE = "com.su.downloader.preview"

data class SiblingInstallInfo(
    val siblingPackage: String,
    val siblingLabel: String,
    val versionName: String,
    val isPreviewToRelease: Boolean,
    val guidance: String,
)

private fun siblingOf(currentPackageName: String): String? = when (currentPackageName) {
    RELEASE_PACKAGE -> PREVIEW_PACKAGE
    PREVIEW_PACKAGE -> RELEASE_PACKAGE
    else -> null
}

fun detectSiblingEdition(
    currentPackageName: String,
    installedPackages: Map<String, String>,
): SiblingInstallInfo? {
    val sibling = siblingOf(currentPackageName) ?: return null
    val version = installedPackages[sibling] ?: return null
    val fromPreview = sibling == PREVIEW_PACKAGE
    return SiblingInstallInfo(
        siblingPackage = sibling,
        siblingLabel = if (fromPreview) "Su Downloader 预览版" else "Su Downloader 旧版 / 正式版",
        versionName = version,
        isPreviewToRelease = fromPreview,
        guidance = if (fromPreview) {
            "检测到本机已安装预览版（com.su.downloader.preview）。如需迁移配置与历史记录，" +
                "可先在预览版「设置 → 隐私与备份（旧版为隐私与安全）」导出备份，再在本版一键恢复；公共相册中的已下载文件已互通。"
        } else {
            "检测到本机同时安装了 com.su.downloader。两个版本的配置与历史记录独立存放，" +
                "可通过「备份与恢复」迁移设置与历史；公共相册中的媒体文件互不影响。"
        },
    )
}

object PackageMigration {
    fun inspect(context: Context): Map<String, Any?>? {
        val current = context.packageName
        val sibling = siblingOf(current) ?: return null
        val manager = context.packageManager
        val installed = try {
            if (Build.VERSION.SDK_INT >= 33) {
                manager.getPackageInfo(sibling, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                manager.getPackageInfo(sibling, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        val info = detectSiblingEdition(current, mapOf(sibling to installed.versionName.orEmpty()))
            ?: return null
        return mapOf(
            "siblingPackage" to info.siblingPackage,
            "siblingLabel" to info.siblingLabel,
            "versionName" to info.versionName,
            "isPreviewToRelease" to info.isPreviewToRelease,
            "guidance" to info.guidance,
        )
    }
}
