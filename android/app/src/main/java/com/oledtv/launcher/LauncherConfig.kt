package com.oledtv.launcher

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

object LauncherConfig {

    sealed class TileBackground {
        data class Solid(val color: Int) : TileBackground()
        class Gradient(vararg val colors: Int) : TileBackground()
        data class Glass(val tintColor: Int) : TileBackground()

        fun toDrawable(
            cornerRadiusPx: Float,
            strokeWidthPx: Int = 2,
            opaqueLowGpu: Boolean = false
        ): Drawable = when (this) {
            is Solid -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(color)
                setStroke(strokeWidthPx, if (opaqueLowGpu) Color.rgb(48, 56, 70) else Color.argb(44, 255, 255, 255))
            }
            is Gradient -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                colors
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setStroke(strokeWidthPx, if (opaqueLowGpu) Color.rgb(52, 60, 74) else Color.argb(46, 255, 255, 255))
            }
            is Glass -> {
                if (opaqueLowGpu) {
                    // Fond opaque uni sans transparence ni dégradé pour éviter l'overdraw sur GPU <= 4/9
                    val solidFill = blendWithBase(0x11, 0x16, 0x22, tintColor, 0.18f, 255)
                    val solidBorder = blendWithBase(0x2E, 0x36, 0x46, tintColor, 0.20f, 255)
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = cornerRadiusPx
                        setColor(solidFill)
                        setStroke(strokeWidthPx, solidBorder)
                    }
                } else {
                    val topLeft = blendWithBase(0x14, 0x19, 0x26, tintColor, 0.20f, 222)
                    val bottomRight = blendWithBase(0x0B, 0x0F, 0x18, tintColor, 0.07f, 214)
                    val border = blendWithBase(0xFF, 0xFF, 0xFF, tintColor, 0.22f, 54)
                    GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(topLeft, bottomRight)
                    ).apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = cornerRadiusPx
                        setStroke(strokeWidthPx, border)
                    }
                }
            }
        }

        private fun blendWithBase(
            baseR: Int,
            baseG: Int,
            baseB: Int,
            tint: Int,
            ratio: Float,
            alpha: Int
        ): Int {
            val tr = Color.red(tint)
            val tg = Color.green(tint)
            val tb = Color.blue(tint)
            val inv = 1f - ratio
            val r = (baseR * inv + tr * ratio).toInt().coerceIn(0, 255)
            val g = (baseG * inv + tg * ratio).toInt().coerceIn(0, 255)
            val b = (baseB * inv + tb * ratio).toInt().coerceIn(0, 255)
            return Color.argb(alpha, r, g, b)
        }
    }

    data class AppSpec(
        val key: String,
        val label: String,
        val packages: List<String>,
        val matchRegex: Regex,
        val bg: TileBackground,
        val iconRes: Int = 0,
        val wordmark: String? = null,
        val wordmarkAccentColor: Int? = null,
        val wideIcon: Boolean = false
    )

    data class ConsoleSpec(
        val id: String,
        val label: String,
        val defaultHdmi: Int,
        val bg: TileBackground,
        val iconRes: Int,
        val wideIcon: Boolean = false
    )

    data class InstalledApp(
        val label: String,
        val packageName: String,
        val matchedSpec: AppSpec?,
        val bannerOrIcon: Drawable? = null,
        val isBanner: Boolean = false,
        val dominantColor: Int? = null,
        val activityName: String? = null
    )

    object Apps {
        val YOUTUBE = AppSpec(
            key = "youtube",
            label = "YouTube",
            packages = listOf(
                "com.google.android.youtube.tv",
                "com.google.android.youtube",
                "com.liskovsoft.smarttubetv.beta",
                "com.teamsmart.videomanager.tv"
            ),
            matchRegex = Regex("youtube|smarttube", RegexOption.IGNORE_CASE),
            bg = TileBackground.Glass(0xFFFF0033.toInt()),
            iconRes = R.drawable.ic_brand_youtube
        )

        val SPOTIFY = AppSpec(
            key = "spotify",
            label = "Spotify",
            packages = listOf("com.spotify.tv.android", "com.spotify.music"),
            matchRegex = Regex("spotify", RegexOption.IGNORE_CASE),
            bg = TileBackground.Glass(0xFF1ED760.toInt()),
            iconRes = R.drawable.ic_brand_spotify
        )

        val TWITCH = AppSpec(
            key = "twitch",
            label = "Twitch",
            packages = listOf("tv.twitch.android.app", "com.fgl27.twitch"),
            matchRegex = Regex("twitch", RegexOption.IGNORE_CASE),
            bg = TileBackground.Glass(0xFF9146FF.toInt()),
            iconRes = R.drawable.ic_brand_twitch
        )

        val TF1 = AppSpec(
            key = "tf1",
            label = "TF1+",
            packages = listOf("fr.tf1.mytf1", "fr.tf1.mytf1.tv"),
            matchRegex = Regex("tf1", RegexOption.IGNORE_CASE),
            bg = TileBackground.Glass(0xFF2563EB.toInt()),
            wordmark = "TF1+",
            wordmarkAccentColor = 0xFF60A5FA.toInt()
        )

        val NETFLIX = AppSpec(
            key = "netflix",
            label = "Netflix",
            packages = listOf("com.netflix.ninja", "com.netflix.mediaclient"),
            matchRegex = Regex("netflix", RegexOption.IGNORE_CASE),
            bg = TileBackground.Glass(0xFFE50914.toInt()),
            iconRes = R.drawable.ic_brand_netflix
        )

        val CANAL_PLUS = AppSpec(
            key = "canalplus",
            label = "Canal+",
            packages = listOf("com.canal.android.canal", "com.canal.android.canal.tv"),
            matchRegex = Regex("canal\\+|mycanal|canalplus|com\\.canal\\.", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF18181D.toInt(), 0xFF070709.toInt()),
            iconRes = R.drawable.ic_brand_canalplus_tile,
            wideIcon = true
        )

        val DISNEY_PLUS = AppSpec(
            key = "disneyplus",
            label = "Disney+",
            packages = listOf("com.disney.disneyplus", "in.startv.hotstar"),
            matchRegex = Regex("disney\\+|disneyplus|com\\.disney\\.", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF1A3370.toInt(), 0xFF0A1434.toInt()),
            iconRes = R.drawable.ic_brand_disneyplus,
            wideIcon = true
        )

        val PRIME_VIDEO = AppSpec(
            key = "primevideo",
            label = "Prime Video",
            packages = listOf(
                "com.amazon.amazonvideo.livingroom",
                "com.amazon.avod.thirdpartyclient"
            ),
            matchRegex = Regex("prime\\s?video|amazonvideo|avod", RegexOption.IGNORE_CASE),
            bg = TileBackground.Glass(0xFF00A8E1.toInt()),
            iconRes = R.drawable.ic_brand_primevideo,
            wideIcon = true
        )

        val APPLE_TV = AppSpec(
            key = "appletv",
            label = "Apple TV",
            packages = listOf("com.apple.atve.androidtv.appletv", "com.apple.atve.sony.appletv"),
            matchRegex = Regex("apple\\s?tv|com\\.apple\\.atve", RegexOption.IGNORE_CASE),
            bg = TileBackground.Solid(0xFF111216.toInt()),
            wordmark = "tv+",
            wordmarkAccentColor = 0xFFE2E8F0.toInt()
        )

        val MAX = AppSpec(
            key = "max",
            label = "Max",
            packages = listOf("com.wbd.stream", "com.hbo.hbonow"),
            matchRegex = Regex("\\bmax\\b|hbo\\s?max|com\\.wbd\\.stream", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF002BE7.toInt(), 0xFF091248.toInt()),
            wordmark = "max"
        )

        val PARAMOUNT_PLUS = AppSpec(
            key = "paramountplus",
            label = "Paramount+",
            packages = listOf("com.cbs.ott", "com.cbs.ca"),
            matchRegex = Regex("paramount\\+|paramountplus|com\\.cbs\\.ott", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF0064FF.toInt(), 0xFF002B7A.toInt()),
            wordmark = "Paramount+",
            wordmarkAccentColor = 0xFF93C5FD.toInt()
        )

        val MOLOTOV = AppSpec(
            key = "molotov",
            label = "Molotov",
            packages = listOf("tv.molotov.app"),
            matchRegex = Regex("molotov", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF102A43.toInt(), 0xFF081726.toInt()),
            wordmark = "Molotov"
        )

        val FRANCE_TV = AppSpec(
            key = "francetv",
            label = "france.tv",
            packages = listOf("fr.francetv.pluzz", "fr.francetv.pluzz.tv"),
            matchRegex = Regex("france\\.tv|francetv|pluzz", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF0F213E.toInt(), 0xFF071122.toInt()),
            wordmark = "france·tv"
        )

        val ARTE = AppSpec(
            key = "arte",
            label = "arte",
            packages = listOf("tv.arte.plus7"),
            matchRegex = Regex("\\barte\\b|tv\\.arte\\.", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFFFA481C.toInt(), 0xFFC2320E.toInt()),
            wordmark = "arte"
        )

        val PLEX = AppSpec(
            key = "plex",
            label = "Plex",
            packages = listOf("com.plexapp.android"),
            matchRegex = Regex("\\bplex\\b|com\\.plexapp", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF23252D.toInt(), 0xFF121318.toInt()),
            wordmark = "plex"
        )

        val CRUNCHYROLL = AppSpec(
            key = "crunchyroll",
            label = "Crunchyroll",
            packages = listOf("com.crunchyroll.crunchyroid"),
            matchRegex = Regex("crunchyroll", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFFF47521.toInt(), 0xFFC2520A.toInt()),
            wordmark = "Crunchyroll"
        )

        val ALL_KNOWN: List<AppSpec> = listOf(
            YOUTUBE,
            SPOTIFY,
            TWITCH,
            TF1,
            NETFLIX,
            CANAL_PLUS,
            DISNEY_PLUS,
            PRIME_VIDEO,
            APPLE_TV,
            MAX,
            PARAMOUNT_PLUS,
            MOLOTOV,
            FRANCE_TV,
            ARTE,
            PLEX,
            CRUNCHYROLL
        )
    }

    val ALL_KNOWN_APPS: List<AppSpec> get() = Apps.ALL_KNOWN
    val CURATED_APPS: List<AppSpec> get() = FlavorConfig.CURATED_APPS
    val DEFAULT_CONSOLES: List<ConsoleSpec> get() = FlavorConfig.DEFAULT_CONSOLES
    val FLAVOR_ID: String get() = FlavorConfig.FLAVOR_ID
    val MAX_HDMI_PORTS: Int get() = FlavorConfig.MAX_HDMI_PORTS
    val DYNAMIC_CEC_LABELS: Boolean get() = FlavorConfig.DYNAMIC_CEC_LABELS
    val IS_HOME_LAUNCHER: Boolean get() = FlavorConfig.IS_HOME_LAUNCHER
    val ENABLE_ONBOARDING_BY_DEFAULT: Boolean get() = FlavorConfig.ENABLE_ONBOARDING_BY_DEFAULT
    val ENABLE_OLED_FEATURES: Boolean get() = FlavorConfig.ENABLE_OLED_FEATURES
    val OLED_PROTECTION_DEFAULT: Boolean get() = FlavorConfig.OLED_PROTECTION_DEFAULT
    val WEATHER_LAT: Double? get() = FlavorConfig.WEATHER_LAT
    val WEATHER_LON: Double? get() = FlavorConfig.WEATHER_LON
    val WEATHER_CITY: String? get() = FlavorConfig.WEATHER_CITY
}
