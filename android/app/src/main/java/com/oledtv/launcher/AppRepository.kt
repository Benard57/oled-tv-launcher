package com.oledtv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import java.util.Locale

/**
 * Règles pures (testables hors Android) pour la recherche instantanée d'applications en mémoire.
 */
object AppSearchMath {

    fun filterApps(
        apps: List<LauncherConfig.InstalledApp>,
        rawQuery: String,
        maxResults: Int = 20
    ): List<LauncherConfig.InstalledApp> {
        val q = rawQuery.trim().lowercase(Locale.getDefault())
        if (q.isEmpty()) {
            return apps
                .sortedWith(
                    compareByDescending<LauncherConfig.InstalledApp> { it.matchedSpec != null }
                        .thenBy { it.label.lowercase(Locale.getDefault()) }
                )
                .take(maxResults)
        }
        return apps.mapNotNull { app ->
            val labelLower = app.label.lowercase(Locale.getDefault())
            val specLower = app.matchedSpec?.label?.lowercase(Locale.getDefault())
            val pkgLower = app.packageName.lowercase(Locale.getDefault())
            val score = when {
                labelLower == q || specLower == q -> 0
                labelLower.startsWith(q) || (specLower?.startsWith(q) == true) -> 1
                labelLower.contains(q) || (specLower?.contains(q) == true) -> 2
                pkgLower.contains(q) -> 3
                else -> return@mapNotNull null
            }
            score to app
        }
            .sortedWith(
                compareBy<Pair<Int, LauncherConfig.InstalledApp>> { it.first }
                    .thenBy { it.second.label.lowercase(Locale.getDefault()) }
            )
            .take(maxResults)
            .map { it.second }
    }
}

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

    data class AppVisual(
        val drawable: Drawable?,
        val isBanner: Boolean,
        val dominantColor: Int?
    )

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(intent, 0)
        }
    }

    /**
     * Charge uniquement les métadonnées légères (label, paquet, activité) sans décoder aucune bannière/icône
     * afin de maintenir le Native Heap minimal au démarrage.
     */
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
            byPackage[pkg] = LauncherConfig.InstalledApp(
                label = label,
                packageName = pkg,
                matchedSpec = spec,
                bannerOrIcon = null,
                isBanner = false,
                dominantColor = null,
                activityName = ri.activityInfo?.name
            )
        }

        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    /**
     * Décode paresseusement la bannière ou l'icône d'une app tierce/système (hors thread UI).
     */
    fun loadAppVisual(
        context: Context,
        packageName: String,
        activityName: String? = null,
        computeDominantColor: Boolean = false
    ): AppVisual {
        val pm = context.packageManager
        val component = activityName?.takeIf { it.isNotBlank() }?.let { ComponentName(packageName, it) }
            ?: (pm.getLeanbackLaunchIntentForPackage(packageName) ?: pm.getLaunchIntentForPackage(packageName))?.component
        val banner = runCatching {
            (if (component != null) pm.getActivityBanner(component) else null)
                ?: pm.getApplicationBanner(packageName)
        }.getOrNull()
        val icon = banner ?: runCatching {
            (if (component != null) pm.getActivityIcon(component) else null)
                ?: pm.getApplicationIcon(packageName)
        }.getOrNull()
        val isBanner = banner != null || (
            icon != null &&
                icon.intrinsicWidth > 0 &&
                icon.intrinsicHeight > 0 &&
                icon.intrinsicWidth >= (icon.intrinsicHeight * 1.35f)
            )
        val maxW = if (isBanner) 320 else 192
        val maxH = if (isBanner) 180 else 192
        val dominantColor = if (computeDominantColor && !isBanner && icon != null) {
            extractDominantColor(icon)
        } else {
            null
        }
        val boundedDrawable = icon?.let { capDrawableToBounds(context, it, maxW, maxH) }
        return AppVisual(
            drawable = boundedDrawable,
            isBanner = isBanner,
            dominantColor = dominantColor
        )
    }

    /**
     * Borne les bannières/icônes tierces surdimensionnées (xxhdpi/xxxhdpi) à la taille réelle d'une tuile
     * pour limiter la consommation Native Heap / GPU sans dégrader la netteté à l'affichage.
     */
    private fun capDrawableToBounds(context: Context, drawable: Drawable, maxW: Int, maxH: Int): Drawable {
        if (drawable is BitmapDrawable) {
            val bmp = drawable.bitmap
            if (bmp == null || bmp.isRecycled) return drawable
            if (bmp.width <= maxW && bmp.height <= maxH) return drawable
            val (tw, th) = SlideshowMath.computeCappedDimensions(bmp.width, bmp.height, maxW, maxH)
            return runCatching {
                val scaled = Bitmap.createScaledBitmap(bmp, tw, th, true)
                BitmapDrawable(context.resources, scaled)
            }.getOrDefault(drawable)
        }
        return drawable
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
