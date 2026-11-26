package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build

object AppRepository {

    data class HomeAppEntry(
        val spec: LauncherConfig.AppSpec,
        val packageName: String?
    )

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(intent, 0)
        }
    }

    fun loadInstalledApps(context: Context): List<LauncherConfig.InstalledApp> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val byPackage = LinkedHashMap<String, LauncherConfig.InstalledApp>()

        val leanbackIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val standardIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val candidates = queryActivities(pm, leanbackIntent) + queryActivities(pm, standardIntent)
        for (ri in candidates) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || byPackage.containsKey(pkg)) continue
            val label = ri.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
            val spec = LauncherConfig.CURATED_APPS.firstOrNull { spec ->
                pkg in spec.packages || spec.matchRegex.containsMatchIn("$label $pkg")
            }
            val icon = runCatching {
                ri.activityInfo.loadBanner(pm) ?: ri.loadIcon(pm)
            }.getOrNull()
            byPackage[pkg] = LauncherConfig.InstalledApp(
                label = label,
                packageName = pkg,
                matchedSpec = spec,
                bannerOrIcon = icon
            )
        }

        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    fun resolveHomeApps(installed: List<LauncherConfig.InstalledApp>): List<HomeAppEntry> {
        return LauncherConfig.CURATED_APPS.map { spec ->
            val exact = spec.packages.firstNotNullOfOrNull { pkg ->
                installed.firstOrNull { it.packageName == pkg }
            }
            val matched = exact ?: installed.firstOrNull {
                spec.matchRegex.containsMatchIn("${it.label} ${it.packageName}")
            }
            HomeAppEntry(spec = spec, packageName = matched?.packageName)
        }
    }

    fun launchApp(context: Context, packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
