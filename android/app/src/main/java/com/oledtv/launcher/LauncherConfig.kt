package com.oledtv.launcher

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

object LauncherConfig {

    sealed class TileBackground {
        data class Solid(val color: Int) : TileBackground()
        data class Gradient(val startColor: Int, val endColor: Int) : TileBackground()

        fun toDrawable(cornerRadiusPx: Float): Drawable = when (this) {
            is Solid -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(color)
            }
            is Gradient -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(startColor, endColor)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
            }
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
        val wideIcon: Boolean = false
    )

    data class ConsoleSpec(
        val id: String,
        val label: String,
        val defaultHdmi: Int,
        val bg: TileBackground,
        val iconRes: Int
    )

    data class InstalledApp(
        val label: String,
        val packageName: String,
        val matchedSpec: AppSpec?,
        val bannerOrIcon: Drawable?
    )

    val CURATED_APPS = listOf(
        AppSpec(
            key = "youtube",
            label = "YouTube",
            packages = listOf(
                "com.google.android.youtube.tv",
                "com.google.android.youtube",
                "com.liskovsoft.smarttubetv.beta",
                "com.teamsmart.videomanager.tv"
            ),
            matchRegex = Regex("youtube|smarttube", RegexOption.IGNORE_CASE),
            bg = TileBackground.Solid(0xFFE62117.toInt()),
            iconRes = R.drawable.ic_brand_youtube
        ),
        AppSpec(
            key = "spotify",
            label = "Spotify",
            packages = listOf("com.spotify.tv.android", "com.spotify.music"),
            matchRegex = Regex("spotify", RegexOption.IGNORE_CASE),
            bg = TileBackground.Solid(0xFF181818.toInt()),
            iconRes = R.drawable.ic_brand_spotify
        ),
        AppSpec(
            key = "twitch",
            label = "Twitch",
            packages = listOf("tv.twitch.android.app", "com.fgl27.twitch"),
            matchRegex = Regex("twitch", RegexOption.IGNORE_CASE),
            bg = TileBackground.Solid(0xFF9146FF.toInt()),
            iconRes = R.drawable.ic_brand_twitch
        ),
        AppSpec(
            key = "tf1",
            label = "TF1+",
            packages = listOf("fr.tf1.mytf1", "fr.tf1.mytf1.tv"),
            matchRegex = Regex("tf1", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF071A4D.toInt(), 0xFF1D4ED8.toInt()),
            wordmark = "TF1+"
        ),
        AppSpec(
            key = "netflix",
            label = "Netflix",
            packages = listOf("com.netflix.ninja", "com.netflix.mediaclient"),
            matchRegex = Regex("netflix", RegexOption.IGNORE_CASE),
            bg = TileBackground.Solid(0xFF181818.toInt()),
            iconRes = R.drawable.ic_brand_netflix
        ),
        AppSpec(
            key = "primevideo",
            label = "Prime Video",
            packages = listOf(
                "com.amazon.amazonvideo.livingroom",
                "com.amazon.avod.thirdpartyclient"
            ),
            matchRegex = Regex("prime\\s?video|amazonvideo|avod", RegexOption.IGNORE_CASE),
            bg = TileBackground.Gradient(0xFF0B4F7A.toInt(), 0xFF1AA0E0.toInt()),
            iconRes = R.drawable.ic_brand_primevideo,
            wideIcon = true
        )
    )

    val DEFAULT_CONSOLES = listOf(
        ConsoleSpec(
            id = "ps5",
            label = "PlayStation 5",
            defaultHdmi = 1,
            bg = TileBackground.Gradient(0xFF00205C.toInt(), 0xFF0070D1.toInt()),
            iconRes = R.drawable.ic_brand_playstation
        ),
        ConsoleSpec(
            id = "switch2",
            label = "Nintendo Switch 2",
            defaultHdmi = 2,
            bg = TileBackground.Gradient(0xFFB3000E.toInt(), 0xFFFF2A2A.toInt()),
            iconRes = R.drawable.ic_brand_switch
        ),
        ConsoleSpec(
            id = "bluray",
            label = "Blu-ray Panasonic DP-UB9000",
            defaultHdmi = 3,
            bg = TileBackground.Gradient(0xFF12263A.toInt(), 0xFF2C5364.toInt()),
            iconRes = R.drawable.ic_brand_bluray
        ),
        ConsoleSpec(
            id = "orange",
            label = "Décodeur TV Orange",
            defaultHdmi = 4,
            bg = TileBackground.Gradient(0xFF993D00.toInt(), 0xFFFF7900.toInt()),
            iconRes = R.drawable.ic_brand_orange
        )
    )
}
