package com.oledtv.launcher

/**
 * Thème visuel adaptatif de l'écran Paramètres :
 * - LIQUID_GLASS : GPU >= 5/9 (verre dépoli, blocs translucides, toggles verts macOS)
 * - MINIMALIST_OLED : GPU <= 4/9 (noir pur #0B0B0D, cartes plates opaques, 0 blur, 0 ombre, 0 FBO)
 */
enum class SettingsVisualStyle {
    LIQUID_GLASS,
    MINIMALIST_OLED
}

/**
 * Les 5 catégories unifiées de la page Paramètres (colonne de gauche).
 */
enum class SettingsCategory(
    val key: String,
    val title: String,
    val tvTitle: String,
    val badgeColor: Int
) {
    APPEARANCE("cat_appearance", "Apparence & OLED", "Apparence", 0xFF0A84FF.toInt()),
    SLIDESHOW("cat_slideshow", "Diaporama & Photos", "Diaporama & Photos", 0xFFFF375F.toInt()),
    SOURCES("cat_sources", "Sources & Tuiles", "Sources & Tuiles", 0xFF30D158.toInt()),
    AUDIO("cat_audio", "Audio & Ambiance", "Audio & Ambiance", 0xFFBF5AF2.toInt()),
    SYSTEM("cat_system", "Général & Système", "Général & Système", 0xFF64748B.toInt());

    fun displayTitle(oledFeaturesEnabled: Boolean): String =
        if (oledFeaturesEnabled) title else tvTitle
}

enum class SettingsSubpage {
    NONE,
    HDMI_OVERRIDES,
    HOME_APPS,
    WEATHER_SEARCH,
    AUDIO_PICKER,
    TV_HEALTH
}

enum class SettingsFocusZone {
    SIDEBAR,
    CONTENT
}

enum class SettingsBackOutcome {
    POP_SUBPAGE,
    FOCUS_SIDEBAR,
    CLOSE_SETTINGS
}

enum class DpadLeftOutcome {
    PASS_TO_VIEW,
    NO_OP,
    POP_SUBPAGE,
    FOCUS_SIDEBAR
}

/**
 * Sélection pure (testable hors Android) du style visuel des Paramètres selon le score GPU
 * et l'éventuel choix manuel de l'utilisateur.
 */
object SettingsStyleResolver {
    const val LIQUID_GLASS_MIN_GPU_SCORE = 5

    fun normalizeOverride(raw: String?): String = when (raw?.trim()?.lowercase()) {
        LauncherPrefs.SETTINGS_STYLE_LIQUID_GLASS -> LauncherPrefs.SETTINGS_STYLE_LIQUID_GLASS
        LauncherPrefs.SETTINGS_STYLE_MINIMALIST -> LauncherPrefs.SETTINGS_STYLE_MINIMALIST
        else -> LauncherPrefs.SETTINGS_STYLE_AUTO
    }

    fun resolve(
        gpuScore: Int,
        userOverride: String = LauncherPrefs.SETTINGS_STYLE_AUTO,
        performanceMode: Boolean = false
    ): SettingsVisualStyle = when (normalizeOverride(userOverride)) {
        LauncherPrefs.SETTINGS_STYLE_LIQUID_GLASS -> SettingsVisualStyle.LIQUID_GLASS
        LauncherPrefs.SETTINGS_STYLE_MINIMALIST -> SettingsVisualStyle.MINIMALIST_OLED
        else -> {
            if (!performanceMode && gpuScore >= LIQUID_GLASS_MIN_GPU_SCORE) {
                SettingsVisualStyle.LIQUID_GLASS
            } else {
                SettingsVisualStyle.MINIMALIST_OLED
            }
        }
    }

    fun cycleOverride(current: String?, delta: Int): String {
        val opts = LauncherPrefs.SETTINGS_STYLES
        val norm = normalizeOverride(current)
        val idx = opts.indexOf(norm).coerceAtLeast(0)
        val next = ((idx + delta) % opts.size + opts.size) % opts.size
        return opts[next]
    }

    fun overrideLabel(overrideKey: String?): String = when (normalizeOverride(overrideKey)) {
        LauncherPrefs.SETTINGS_STYLE_LIQUID_GLASS -> "Liquid Glass"
        LauncherPrefs.SETTINGS_STYLE_MINIMALIST -> "Minimaliste OLED"
        else -> "Auto"
    }

    fun styleLabel(style: SettingsVisualStyle): String = when (style) {
        SettingsVisualStyle.LIQUID_GLASS -> "Liquid Glass"
        SettingsVisualStyle.MINIMALIST_OLED -> "Minimaliste OLED"
    }
}

/**
 * Politique pure (testable hors Android) du voile de lisibilité sur le fond d'écran.
 */
object ReadabilityVeilPolicy {
    const val MODE_AUTO = "auto"
    const val MODE_LIGHT = "light"
    const val MODE_STRONG = "strong"
    const val MODE_OFF = "off"

    val MODES = listOf(MODE_AUTO, MODE_LIGHT, MODE_STRONG, MODE_OFF)

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase()) {
        MODE_LIGHT -> MODE_LIGHT
        MODE_STRONG -> MODE_STRONG
        MODE_OFF -> MODE_OFF
        else -> MODE_AUTO
    }

    fun cycle(current: String?, delta: Int): String {
        val norm = normalize(current)
        val idx = MODES.indexOf(norm).coerceAtLeast(0)
        val next = ((idx + delta) % MODES.size + MODES.size) % MODES.size
        return MODES[next]
    }

    fun label(mode: String?): String = when (normalize(mode)) {
        MODE_LIGHT -> "Léger"
        MODE_STRONG -> "Fort"
        MODE_OFF -> "Désactivé"
        else -> "Auto"
    }

    fun alphaMultiplier(mode: String?): Float = when (normalize(mode)) {
        MODE_LIGHT -> 0.55f
        MODE_STRONG -> 1.35f
        MODE_OFF -> 0f
        else -> 1.0f
    }
}

/**
 * Règles pures de navigation D-pad dans les Paramètres 2 colonnes :
 * DPAD_LEFT et BACK ramènent proprement à la colonne de gauche (ou ferment la sous-page)
 * sans jamais modifier la valeur d'un toggle.
 */
object SettingsNavigationMath {

    fun resolveBackAction(
        zone: SettingsFocusZone,
        hasSubpage: Boolean
    ): SettingsBackOutcome = when {
        zone == SettingsFocusZone.CONTENT && hasSubpage -> SettingsBackOutcome.POP_SUBPAGE
        zone == SettingsFocusZone.CONTENT -> SettingsBackOutcome.FOCUS_SIDEBAR
        else -> SettingsBackOutcome.CLOSE_SETTINGS
    }

    fun resolveDpadLeftAction(
        zone: SettingsFocusZone,
        hasSubpage: Boolean,
        @Suppress("UNUSED_PARAMETER") focusedRowTag: String?,
        isEditingText: Boolean = false
    ): DpadLeftOutcome = when {
        isEditingText -> DpadLeftOutcome.PASS_TO_VIEW
        zone == SettingsFocusZone.SIDEBAR -> DpadLeftOutcome.NO_OP
        hasSubpage -> DpadLeftOutcome.POP_SUBPAGE
        else -> DpadLeftOutcome.FOCUS_SIDEBAR
    }
}
