package com.dilink.floatinglyrics.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Zero-permission, read-only diagnostics and smart settings launcher tailored for BYD DiLink 150 (Android 14).
 */
object BydSystemProbe {

    fun buildDeepProbeReport(context: Context): String {
        val pm = context.packageManager
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        return buildString {
            appendLine("=== 车机系统与音频状态 ===")
            appendLine("设备=${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}/API ${Build.VERSION.SDK_INT})")
            val musicActive = runCatching { audio?.isMusicActive }.getOrNull()
            val activeConfigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { audio?.activePlaybackConfigurations?.size }.getOrNull()
            } else null
            appendLine("系统音乐流活跃(AudioManager.isMusicActive)=$musicActive | 活跃音频流数=${activeConfigs ?: "-"}")
            appendLine("360全景影像状态(sys.byd.pano)=${PanoramaStateReader.isOpen()}")

            appendLine()
            appendLine("=== 车机设置与自启动入口探测 ===")
            appendLine("悬浮窗设置路由=${resolveRoute(pm, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))}")
            appendLine("通知使用权路由=${resolveRoute(pm, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}")
            appendLine("应用详情页路由=${resolveRoute(pm, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))}")
            appendLine("com.android.settings=${isPkgInstalled(pm, "com.android.settings")} | com.byd.carsettings=${isPkgInstalled(pm, "com.byd.carsettings")} | com.byd.appstartmanagement=${isPkgInstalled(pm, "com.byd.appstartmanagement")}")

            val autoStartActs = probeExportedActivities(pm, "com.byd.appstartmanagement")
            if (autoStartActs.isNotEmpty()) {
                appendLine("appstartmanagement公开页(${autoStartActs.size}):")
                autoStartActs.take(8).forEach { appendLine("  - $it") }
            }

            val carSettingsActs = probeExportedActivities(pm, "com.byd.carsettings")
            if (carSettingsActs.isNotEmpty()) {
                appendLine("carsettings相关公开页(${carSettingsActs.size}):")
                carSettingsActs.take(10).forEach { appendLine("  - $it") }
            }

            val inspectPkgs = listOf(
                "com.byd.mediacenter",
                "com.byd.mediacontroller",
                "com.byd.widget.mediacenter"
            )
            val openInterfaces = mutableListOf<String>()
            for (pkg in inspectPkgs) {
                if (!isPkgInstalled(pm, pkg)) continue
                val pkgInfo = runCatching {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(
                        pkg,
                        PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS
                    )
                }.getOrNull() ?: continue

                pkgInfo.services?.filter { it.exported }?.forEach { svc ->
                    val perm = svc.permission ?: "无权限"
                    openInterfaces.add("  [Service] $pkg/${svc.name.substringAfterLast('.')} (perm=$perm)")
                }
                pkgInfo.providers?.filter { it.exported }?.forEach { prov ->
                    val perm = prov.readPermission ?: "无权限"
                    openInterfaces.add("  [Provider] content://${prov.authority} (perm=$perm)")
                }
            }

            appendLine()
            appendLine("=== 车机媒体公开 Service / Provider (${openInterfaces.size}) ===")
            if (openInterfaces.isEmpty()) {
                appendLine("  (未发现)")
            } else {
                openInterfaces.take(20).forEach { appendLine(it) }
            }
        }
    }

    fun tryOpenNotificationListenerSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?: return false
        val cls = resolved.activityInfo.name
        if (cls.contains("Unsupport", ignoreCase = true) || cls.contains("Stub", ignoreCase = true)) {
            return false
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun tryOpenBydNotificationOrPermissionSettings(context: Context): String? {
        val candidates = listOf(
            Intent().setComponent(
                ComponentName(
                    "com.byd.carsettings",
                    "com.byd.systemsettings.notification.NotificationActivity"
                )
            ),
            Intent().setComponent(
                ComponentName(
                    "com.byd.carsettings",
                    "com.byd.systemsettings.permission.view.PermissionActivity"
                )
            ),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?: continue
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) {
                return "${resolved.activityInfo.packageName}/${resolved.activityInfo.name.substringAfterLast('.')}"
            }
        }
        return null
    }

    private fun resolveRoute(pm: PackageManager, intent: Intent): String {
        val list = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrElse { emptyList() }
        if (list.isEmpty()) return "无"
        return list.joinToString("; ") { "${it.activityInfo.packageName}/${it.activityInfo.name.substringAfterLast('.')}" }
    }

    private fun isPkgInstalled(pm: PackageManager, pkg: String): Boolean =
        runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    private fun probeExportedActivities(pm: PackageManager, pkg: String): List<String> {
        val info = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
        }.getOrNull() ?: return emptyList()
        val keywords = listOf("notif", "perm", "special", "app", "start", "overlay", "float", "auth")
        return info.activities.orEmpty()
            .filter { it.exported }
            .map { it.name }
            .filter { name ->
                val lower = name.lowercase()
                pkg.contains("appstart") || keywords.any { lower.contains(it) }
            }
    }
}
