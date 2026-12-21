package com.oledtv.launcher

object FlavorConfig {

    const val FLAVOR_ID = "noa"
    const val MAX_HDMI_PORTS = 3
    const val DYNAMIC_CEC_LABELS = true
    const val IS_HOME_LAUNCHER = true
    const val ENABLE_ONBOARDING_BY_DEFAULT = false
    const val OLED_PROTECTION_DEFAULT = false

    val WEATHER_LAT: Double? = 48.9044
    val WEATHER_LON: Double? = 6.0542
    val WEATHER_CITY: String? = "Pont-à-Mousson"

    val CURATED_APPS: List<LauncherConfig.AppSpec> = listOf(
        LauncherConfig.Apps.NETFLIX,
        LauncherConfig.Apps.CANAL_PLUS,
        LauncherConfig.Apps.YOUTUBE,
        LauncherConfig.Apps.SPOTIFY
    )

    val DEFAULT_CONSOLES: List<LauncherConfig.ConsoleSpec> = listOf(
        LauncherConfig.ConsoleSpec(
            id = "hdmi1",
            label = "HDMI 1",
            defaultHdmi = 1,
            bg = LauncherConfig.TileBackground.Glass(0xFF38BDF8.toInt()),
            iconRes = R.drawable.ic_hdmi
        ),
        LauncherConfig.ConsoleSpec(
            id = "hdmi2",
            label = "HDMI 2",
            defaultHdmi = 2,
            bg = LauncherConfig.TileBackground.Glass(0xFF6366F1.toInt()),
            iconRes = R.drawable.ic_hdmi
        ),
        LauncherConfig.ConsoleSpec(
            id = "hdmi3",
            label = "HDMI 3",
            defaultHdmi = 3,
            bg = LauncherConfig.TileBackground.Glass(0xFF64748B.toInt()),
            iconRes = R.drawable.ic_hdmi
        )
    )
}
