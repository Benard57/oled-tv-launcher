package com.oledtv.launcher

/**
 * Logique pure de résolution du focus D-pad sur l'écran d'accueil
 * (navigation Flèche du bas depuis le header vers la rangée d'applications).
 */
object HomeFocusMath {

    data class TileFocusState(
        val attached: Boolean,
        val inAppsRow: Boolean,
        val visible: Boolean,
        val focusable: Boolean
    )

    /**
     * Sélectionne l'index de la meilleure tuile candidate dans [candidates] :
     * 1. Préfère la première candidate attachée à la fenêtre, enfant de la rangée, visible et focusable.
     * 2. Repli (avant attachement initial dans onCreate) : première candidate enfant de la rangée, visible et focusable.
     * Retourne -1 si aucune tuile n'est éligible.
     */
    fun selectBestAppTileIndex(candidates: List<TileFocusState>): Int {
        val attachedIdx = candidates.indexOfFirst {
            it.attached && it.inAppsRow && it.visible && it.focusable
        }
        if (attachedIdx >= 0) return attachedIdx
        return candidates.indexOfFirst {
            it.inAppsRow && it.visible && it.focusable
        }
    }

    /**
     * Indique si un appui sur Flèche du bas depuis le header doit explicitement
     * ramener le focus vers la rangée d'applications.
     */
    fun shouldRouteHeaderDownToApps(
        isHomeScreen: Boolean,
        focusInHeader: Boolean,
        appsCount: Int
    ): Boolean = isHomeScreen && focusInHeader && appsCount > 0
}

/**
 * Règles pures de navigation D-pad dans l'écran Paramètres (testables hors Android).
 */
object SettingsKeyMath {

    /**
     * Indique si une ligne de paramètres consomme les flèches ◀/▶ pour ajuster une valeur
     * (slider, sélecteur multi-choix, réordonnancement).
     * Les options de type toggle / interrupteur (ex. Protection OLED / Pixel Shift)
     * ne consomment JAMAIS DPAD_LEFT : seuls DPAD_CENTER / ENTER les activent,
     * et DPAD_LEFT revient au menu précédent (comportement équivalent à BACK).
     */
    fun consumesDpadLeft(rowTag: String?): Boolean {
        if (rowTag.isNullOrBlank()) return false
        return rowTag.startsWith("console_") ||
            rowTag.startsWith("hdmi_style_") ||
            rowTag.startsWith("fav_app_") ||
            rowTag == "bg_mode_cycle" ||
            rowTag == "slideshow_interval" ||
            rowTag == "photo_denoise_level" ||
            rowTag == "seasonal_effect_mode" ||
            rowTag == "ambient_audio_source" ||
            rowTag == "ambient_music_track" ||
            rowTag == "ambient_music_mode" ||
            rowTag == "ambient_music_volume" ||
            rowTag == "oled_pure_delay" ||
            rowTag == "welcome_anim_trigger" ||
            rowTag == "welcome_anim_mode"
    }
}
