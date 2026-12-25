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
