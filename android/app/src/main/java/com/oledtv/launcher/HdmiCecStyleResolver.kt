package com.oledtv.launcher

import java.text.Normalizer
import java.util.Locale

/**
 * Résout le thème visuel (dégradé + logo vectoriel + texte adapté) d'une tuile HDMI
 * à partir du nom renvoyé par HDMI-CEC, du libellé TV ou d'un choix manuel dans les réglages.
 */
object HdmiCecStyleResolver {

    enum class DeviceCategory {
        PLAYSTATION,
        NINTENDO_SWITCH,
        XBOX,
        ORANGE_DECODER,
        BOUYGUES_BBOX,
        FREE_FREEBOX,
        CANAL_DECODER,
        BLURAY_PLAYER,
        SOUNDBAR
    }

    data class DeviceVisualStyle(
        val category: DeviceCategory,
        val bg: LauncherConfig.TileBackground,
        val iconRes: Int,
        val wideIcon: Boolean = false,
        val defaultDisplayName: String? = null
    )

    data class ManualPreset(
        val key: String,
        val label: String,
        val style: DeviceVisualStyle?,
        val displayName: String? = style?.defaultDisplayName
    )

    const val OVERRIDE_AUTO = "auto"
    const val OVERRIDE_GENERIC = "generic"

    val PLAYSTATION_STYLE = DeviceVisualStyle(
        category = DeviceCategory.PLAYSTATION,
        bg = LauncherConfig.TileBackground.Gradient(0xFF001C52.toInt(), 0xFF005CC8.toInt()),
        iconRes = R.drawable.ic_brand_playstation,
        defaultDisplayName = "PlayStation"
    )

    val SWITCH_STYLE = DeviceVisualStyle(
        category = DeviceCategory.NINTENDO_SWITCH,
        bg = LauncherConfig.TileBackground.Gradient(0xFF9E000C.toInt(), 0xFFE61E2A.toInt()),
        iconRes = R.drawable.ic_brand_switch,
        defaultDisplayName = "Nintendo Switch"
    )

    val XBOX_STYLE = DeviceVisualStyle(
        category = DeviceCategory.XBOX,
        bg = LauncherConfig.TileBackground.Gradient(0xFF093B15.toInt(), 0xFF107C10.toInt()),
        iconRes = R.drawable.ic_brand_xbox,
        defaultDisplayName = "Xbox"
    )

    /** Orange TV / Livebox / Récept. numérique : dégradé riche #FF7900 + logo Orange. */
    val ORANGE_STYLE = DeviceVisualStyle(
        category = DeviceCategory.ORANGE_DECODER,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFFB84500.toInt(),
            0xFFFF7900.toInt(),
            0xFFFF9636.toInt()
        ),
        iconRes = R.drawable.ic_brand_orange,
        defaultDisplayName = "Orange TV"
    )

    /** Bouygues Telecom / Bbox : dégradé bleu profond vers cyan + logo Bbox. */
    val BOUYGUES_STYLE = DeviceVisualStyle(
        category = DeviceCategory.BOUYGUES_BBOX,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFF002855.toInt(),
            0xFF006BA6.toInt(),
            0xFF00A8D6.toInt()
        ),
        iconRes = R.drawable.ic_brand_bouygues,
        wideIcon = true,
        defaultDisplayName = "Bbox"
    )

    /** Free / Freebox : dégradé rouge sombre & noir élégant + wordmark Free. */
    val FREE_STYLE = DeviceVisualStyle(
        category = DeviceCategory.FREE_FREEBOX,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFF160408.toInt(),
            0xFF6B0F1A.toInt(),
            0xFFAD1427.toInt()
        ),
        iconRes = R.drawable.ic_brand_free,
        wideIcon = true,
        defaultDisplayName = "Freebox"
    )

    /** Canal+ / Le Décodeur : noir & blanc minimaliste + logo officiel Canal+. */
    val CANAL_STYLE = DeviceVisualStyle(
        category = DeviceCategory.CANAL_DECODER,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFF07080B.toInt(),
            0xFF161922.toInt(),
            0xFF262B38.toInt()
        ),
        iconRes = R.drawable.ic_canalplus,
        wideIcon = true,
        defaultDisplayName = "Canal+"
    )

    /** Bleu nuit profond + reflet argenté métallique avec le vrai logo officiel Blu-ray Disc. */
    val BLURAY_STYLE = DeviceVisualStyle(
        category = DeviceCategory.BLURAY_PLAYER,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFF061126.toInt(),
            0xFF13335E.toInt(),
            0xFF5D7FA3.toInt()
        ),
        iconRes = R.drawable.ic_bluray,
        wideIcon = true,
        defaultDisplayName = "Lecteur Blu-ray"
    )

    /** Noir / anthracite / bleu profond avec le vrai logo officiel Samsung. */
    val SAMSUNG_SOUNDBAR_STYLE = DeviceVisualStyle(
        category = DeviceCategory.SOUNDBAR,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFF090B12.toInt(),
            0xFF141C2E.toInt(),
            0xFF203259.toInt()
        ),
        iconRes = R.drawable.ic_brand_samsung,
        wideIcon = true,
        defaultDisplayName = "Barre de son Samsung"
    )

    /** Fallback générique pour barres de son / amplis audio non-Samsung. */
    val SOUNDBAR_STYLE = DeviceVisualStyle(
        category = DeviceCategory.SOUNDBAR,
        bg = LauncherConfig.TileBackground.Gradient(
            0xFF111318.toInt(),
            0xFF222732.toInt(),
            0xFF353D4B.toInt()
        ),
        iconRes = R.drawable.ic_brand_soundbar,
        defaultDisplayName = "Barre de son"
    )

    val MANUAL_PRESETS: List<ManualPreset> = listOf(
        ManualPreset(OVERRIDE_AUTO, "Auto (CEC)", null, null),
        ManualPreset("orange", "Orange TV", ORANGE_STYLE),
        ManualPreset("bouygues", "Bouygues · Bbox", BOUYGUES_STYLE),
        ManualPreset("free", "Free · Freebox", FREE_STYLE),
        ManualPreset("canalplus", "Canal+", CANAL_STYLE),
        ManualPreset("playstation", "PlayStation", PLAYSTATION_STYLE),
        ManualPreset("switch", "Nintendo Switch", SWITCH_STYLE),
        ManualPreset("xbox", "Xbox", XBOX_STYLE),
        ManualPreset("bluray", "Lecteur Blu-ray", BLURAY_STYLE),
        ManualPreset("soundbar", "Barre de son", SOUNDBAR_STYLE),
        ManualPreset(OVERRIDE_GENERIC, "HDMI générique", null, null)
    )

    private val canalRegex = Regex("(canal\\s*\\+|\\bcanal\\b|\\ble\\s+decodeur\\b|\\bmycanal\\b)")
    private val bouyguesRegex = Regex("(\\bbouygues\\b|\\bbbox\\b|\\bb[-\\s]?box\\b)")
    private val orangeRegex = Regex(
        "(\\borange\\b|\\blivebox\\b|\\buhd\\b|\\bdecodeur\\b|\\bsagemcom\\b|\\brecept\\.?\\s*numerique\\b|\\brecepteur\\s*numerique\\b)"
    )
    private val blurayRegex = Regex(
        "(blu[-\\s]?ray|\\bbd\\b|\\bbd[-\\s]?player\\b|\\bplayback[\\s_-]*\\d*\\b|\\bplayer[\\s_-]*\\d*\\b|\\bdisc(\\s*player)?\\b|\\bdvd\\b|\\bpanasonic\\b|\\bub\\s?9000\\b|\\bub\\s?820\\b|\\bub\\s?450\\b|\\bub\\s?420\\b|\\bub\\s?150\\b|\\bdp[-\\s]?ub\\d+\\b)",
        RegexOption.IGNORE_CASE
    )
    private val freeRegex = Regex(
        "(\\bfreebox\\b|\\bfree\\b|\\bfree\\s*tv\\b|\\bpop\\b|\\bdelta\\b|\\bultra\\b|\\bdevialet\\b|\\brevolution\\b)"
    )
    private val samsungSoundbarRegex = Regex("(samsung|hw[-\\s]?q\\w*|\\bq\\s?(810|850|990|930|900|800|700|600)\\w*)")
    private val genericSoundbarRegex = Regex("(soundbar|barre\\s+de\\s+son|\\baudio\\b|\\be?arc\\b|sonos|bose|\\bavr\\b)")
    private val playstationRegex = Regex("(playstation|\\bps[345]\\b)")
    private val switchRegex = Regex("(nintendo|\\bswitch\\b)")
    private val xboxRegex = Regex("\\bxbox\\b")
    private val genericReceptRegex = Regex("^recept(eur)?\\.?\\s*numerique$")

    /**
     * Retourne un style dédié si le nom HDMI-CEC ou libellé TV correspond à un appareil reconnu,
     * ou null pour utiliser le fallback HDMI générique.
     */
    fun resolve(cecDeviceName: String?): DeviceVisualStyle? {
        if (cecDeviceName.isNullOrBlank()) return null
        val normalized = normalize(cecDeviceName)
        return when {
            playstationRegex.containsMatchIn(normalized) -> PLAYSTATION_STYLE
            switchRegex.containsMatchIn(normalized) -> SWITCH_STYLE
            xboxRegex.containsMatchIn(normalized) -> XBOX_STYLE
            canalRegex.containsMatchIn(normalized) -> CANAL_STYLE
            bouyguesRegex.containsMatchIn(normalized) -> BOUYGUES_STYLE
            blurayRegex.containsMatchIn(normalized) -> BLURAY_STYLE
            orangeRegex.containsMatchIn(normalized) -> ORANGE_STYLE
            freeRegex.containsMatchIn(normalized) -> FREE_STYLE
            samsungSoundbarRegex.containsMatchIn(normalized) -> SAMSUNG_SOUNDBAR_STYLE
            genericSoundbarRegex.containsMatchIn(normalized) -> SOUNDBAR_STYLE
            else -> null
        }
    }

    /**
     * Résout le style final et le libellé affiché en tenant compte d'un éventuel choix manuel dans les réglages.
     */
    fun resolveWithOverride(
        cecDeviceName: String?,
        manualOverrideKey: String?
    ): Pair<DeviceVisualStyle?, String?> {
        val key = manualOverrideKey?.takeIf { it.isNotBlank() } ?: OVERRIDE_AUTO
        if (key == OVERRIDE_GENERIC) {
            return null to cecDeviceName?.takeIf { it.isNotBlank() }
        }
        if (key != OVERRIDE_AUTO) {
            val preset = presetByKey(key)
            if (preset != null) {
                val effectiveName = preset.displayName ?: cecDeviceName?.takeIf { it.isNotBlank() }
                return preset.style to effectiveName
            }
        }
        val autoStyle = resolve(cecDeviceName)
        val adaptedName = adaptDisplayName(cecDeviceName, autoStyle)
        return autoStyle to adaptedName
    }

    fun presetByKey(key: String?): ManualPreset? =
        MANUAL_PRESETS.firstOrNull { it.key == key }

    fun presetLabel(key: String?): String =
        presetByKey(key)?.label ?: "Auto (CEC)"

    fun cyclePresetKey(currentKey: String?, delta: Int): String {
        val idx = MANUAL_PRESETS.indexOfFirst { it.key == currentKey }.let { if (it < 0) 0 else it }
        val next = ((idx + delta) % MANUAL_PRESETS.size + MANUAL_PRESETS.size) % MANUAL_PRESETS.size
        return MANUAL_PRESETS[next].key
    }

    fun isSoundbarDevice(cecDeviceName: String?, manualOverrideKey: String? = OVERRIDE_AUTO): Boolean {
        val (style, _) = resolveWithOverride(cecDeviceName, manualOverrideKey)
        if (style?.category == DeviceCategory.SOUNDBAR) return true
        if (cecDeviceName.isNullOrBlank()) return false
        val normalized = normalize(cecDeviceName)
        return normalized.contains("audio system") ||
            samsungSoundbarRegex.containsMatchIn(normalized) ||
            genericSoundbarRegex.containsMatchIn(normalized)
    }

    private fun adaptDisplayName(rawName: String?, style: DeviceVisualStyle?): String? {
        if (rawName.isNullOrBlank()) return null
        if (style?.category == DeviceCategory.ORANGE_DECODER && genericReceptRegex.matches(normalize(rawName))) {
            return "Orange TV"
        }
        if (style?.category == DeviceCategory.BLURAY_PLAYER) {
            return BLURAY_STYLE.defaultDisplayName ?: "Lecteur Blu-ray"
        }
        return rawName
    }

    private fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale.ROOT)
            .trim()
    }
}
