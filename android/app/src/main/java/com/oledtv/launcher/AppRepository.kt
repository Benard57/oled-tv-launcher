package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * Règles pures (testables hors Android) pour la gestion des applications épinglées
 * sur l'écran principal : sérialisation, masquage/affichage et réordonnancement.
 */
object PinnedAppsMath {
    private const val SEP = "\n"

    fun serialize(packages: List<String>): String =
        packages.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(SEP)

    fun deserialize(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(SEP)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /** Active ou masque une application dans la liste ordonnée. */
    fun toggle(current: List<String>, packageName: String): List<String> {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return current
        val mutable = current.toMutableList()
        if (!mutable.remove(pkg)) {
            mutable.add(pkg)
        }
        return mutable
    }

    /** Déplace une application épinglée vers la gauche (-1) ou la droite (+1). */
    fun move(current: List<String>, packageName: String, delta: Int): List<String> {
        val idx = current.indexOf(packageName)
        if (idx < 0 || delta == 0) return current
        val target = (idx + delta).coerceIn(0, current.lastIndex)
        if (target == idx) return current
        val mutable = current.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(target, item)
        return mutable
    }

    /**
     * Retourne la liste ordonnée des paquets effectivement affichables parmi les applis installées.
     */
    fun resolveOrderedPackages(
        installedPackages: Set<String>,
        savedPinned: List<String>,
        defaultCuratedPackages: List<String>,
        customized: Boolean
    ): List<String> {
        val base = if (customized) savedPinned else defaultCuratedPackages
        return base.filter { it in installedPackages }.distinct()
    }
}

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
            val spec = LauncherConfig.ALL_KNOWN_APPS.firstOrNull { spec ->
                pkg in spec.packages || spec.matchRegex.containsMatchIn("$label $pkg")
            }
            val banner = runCatching {
                ri.activityInfo.loadBanner(pm) ?: pm.getApplicationBanner(pkg)
            }.getOrNull()
            val icon = banner ?: runCatching { ri.loadIcon(pm) }.getOrNull()
            val isBanner = banner != null || (
                icon != null &&
                    icon.intrinsicWidth > 0 &&
                    icon.intrinsicHeight > 0 &&
                    icon.intrinsicWidth >= (icon.intrinsicHeight * 1.35f)
                )
            val dominantColor = if (spec == null && !isBanner && icon != null) {
                extractDominantColor(icon)
            } else {
                null
            }
            byPackage[pkg] = LauncherConfig.InstalledApp(
                label = label,
                packageName = pkg,
                matchedSpec = spec,
                bannerOrIcon = icon,
                isBanner = isBanner,
                dominantColor = dominantColor
            )
        }

        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    private fun extractDominantColor(drawable: Drawable): Int? = runCatching {
        val size = 32
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            val prevBounds = drawable.copyBounds()
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            drawable.bounds = prevBounds
            WallpaperReadability.extractDominantIconColor(bmp)
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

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

    /** Retourne les paquets par défaut correspondant aux tuiles recommandées installées. */
    fun defaultCuratedPackages(installed: List<LauncherConfig.InstalledApp>): List<String> =
        resolveHomeApps(installed).mapNotNull { it.packageName }.distinct()

    /**
     * Retourne la liste exacte des applis à afficher sur l'accueil selon les choix épinglés de l'utilisateur.
     */
    fun resolveDisplayedApps(
        installed: List<LauncherConfig.InstalledApp>,
        savedPinned: List<String>,
        customized: Boolean
    ): List<LauncherConfig.InstalledApp> {
        val byPkg = installed.associateBy { it.packageName }
        val defaults = defaultCuratedPackages(installed)
        val ordered = PinnedAppsMath.resolveOrderedPackages(
            installedPackages = byPkg.keys,
            savedPinned = savedPinned,
            defaultCuratedPackages = defaults,
            customized = customized
        )
        return ordered.mapNotNull { byPkg[it] }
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
