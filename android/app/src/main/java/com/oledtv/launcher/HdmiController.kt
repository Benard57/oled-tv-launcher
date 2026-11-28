package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler

class HdmiController(private val context: Context) {

    enum class HdmiState { CONNECTED, STANDBY, DISCONNECTED }

    data class HdmiSource(
        val inputId: String,
        val fallbackInputId: String?,
        val portNumber: Int,
        val displayName: String,
        val portSubtitle: String,
        val state: HdmiState,
        val iconRes: Int,
        val bg: LauncherConfig.TileBackground
    )

    companion object {
        private val PORT_LABEL_REGEX = Regex("\\bHDMI\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)
        private val PORT_ID_REGEX = Regex("HDMI[_-]?(\\d+)\\b", RegexOption.IGNORE_CASE)
        private val GENERIC_HDMI_NAME_REGEX = Regex("^HDMI\\s*\\d*(?:\\s*\\([^)]*\\))?$", RegexOption.IGNORE_CASE)
        private val EARC_AUDIO_REGEX = Regex("eARC|\\bARC\\b|soundbar|barre\\s+de\\s+son|audio\\s*system|sonos|bose|devialet|sennheiser|samsung\\s*q|jbl\\s*bar", RegexOption.IGNORE_CASE)

        private val PS5_REGEX = Regex("playstation|\\bps[45]\\b|sony\\s*interactive", RegexOption.IGNORE_CASE)
        private val BLURAY_REGEX = Regex("blu-?ray|panasonic|ub9000|dp-?ub|bd-?player|\\buhd\\b|\\bdvd\\b", RegexOption.IGNORE_CASE)
        private val SWITCH_REGEX = Regex("nintendo|switch", RegexOption.IGNORE_CASE)
        private val ORANGE_REGEX = Regex("orange|d[ée]codeur|livebox|tv\\s*uhd|sagem|arcadyan|tv\\s*box", RegexOption.IGNORE_CASE)

        private val BG_PS5 = LauncherConfig.TileBackground.Gradient(0xFF00205C.toInt(), 0xFF0070D1.toInt())
        private val BG_BLURAY = LauncherConfig.TileBackground.Gradient(0xFF12263A.toInt(), 0xFF2C5364.toInt())
        private val BG_SWITCH = LauncherConfig.TileBackground.Gradient(0xFFB3000E.toInt(), 0xFFFF2A2A.toInt())
        private val BG_ORANGE = LauncherConfig.TileBackground.Gradient(0xFF993D00.toInt(), 0xFFFF7900.toInt())
        private val BG_GENERIC = LauncherConfig.TileBackground.Gradient(0xFF181C29.toInt(), 0xFF282F45.toInt())
    }

    private val tvInputManager: TvInputManager? =
        context.getSystemService(TvInputManager::class.java)

    private var activeCallback: TvInputManager.TvInputCallback? = null

    fun startListening(handler: Handler, onChanged: () -> Unit) {
        val mgr = tvInputManager ?: return
        stopListening()
        val cb = object : TvInputManager.TvInputCallback() {
            override fun onInputStateChanged(inputId: String, state: Int) {
                onChanged()
            }

            override fun onInputAdded(inputId: String) {
                onChanged()
            }

            override fun onInputRemoved(inputId: String) {
                onChanged()
            }

            override fun onInputUpdated(inputId: String) {
                onChanged()
            }

            override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) {
                if (inputInfo.type == TvInputInfo.TYPE_HDMI) {
                    onChanged()
                }
            }
        }
        activeCallback = cb
        runCatching { mgr.registerCallback(cb, handler) }
    }

    fun stopListening() {
        val cb = activeCallback ?: return
        activeCallback = null
        runCatching { tvInputManager?.unregisterCallback(cb) }
    }

    fun getHdmiSources(hideHdmi2Earc: Boolean = true): List<HdmiSource> {
        val mgr = tvInputManager ?: return emptyList()
        val allHdmi = runCatching {
            mgr.tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
        }.getOrDefault(emptyList())
        if (allHdmi.isEmpty()) return emptyList()

        val physicalInputs = allHdmi.filter { it.parentId == null }.ifEmpty { allHdmi }
        val childrenByParent = allHdmi
            .filter { it.parentId != null }
            .groupBy { it.parentId!! }

        val sortedPhysical = physicalInputs.sortedWith(
            compareBy<TvInputInfo> { extractPortNumber(it) ?: Int.MAX_VALUE }.thenBy { it.id }
        )

        val result = ArrayList<HdmiSource>(sortedPhysical.size)
        sortedPhysical.forEachIndexed { idx, parent ->
            val children = childrenByParent[parent.id].orEmpty()
            val portNum = extractPortNumber(parent) ?: (idx + 1)

            val parentCustom = readCustomLabel(parent)
            val parentLabel = readLabel(parent)
            val combinedParentText = listOfNotNull(parentCustom, parentLabel).joinToString(" ")

            // Masque automatiquement le port HDMI 2 (barre de son eARC)
            if (hideHdmi2Earc && (portNum == 2 || EARC_AUDIO_REGEX.containsMatchIn(combinedParentText))) {
                return@forEachIndexed
            }

            // Résolution du nom CEC réel (enfant HDMI-CEC prioritaire, sinon customLabel / label du port)
            val activeChild = selectBestChild(mgr, children)
            val childName = activeChild?.let { pickBestLabel(it) }
            val parentName = pickBestLabel(parent)

            val displayName = when {
                !childName.isNullOrBlank() && !GENERIC_HDMI_NAME_REGEX.matches(childName) -> childName
                !parentName.isNullOrBlank() && !GENERIC_HDMI_NAME_REGEX.matches(parentName) -> parentName
                !childName.isNullOrBlank() -> childName
                !parentName.isNullOrBlank() -> parentName
                else -> "HDMI $portNum"
            }

            // Masque aussi si le périphérique CEC enfant est une barre de son / système audio eARC
            if (hideHdmi2Earc && EARC_AUDIO_REGEX.containsMatchIn(displayName)) {
                return@forEachIndexed
            }

            val state = resolveBestState(mgr, parent, children)
            val stateLabel = when (state) {
                HdmiState.CONNECTED -> "Connecté"
                HdmiState.STANDBY -> "Veille"
                HdmiState.DISCONNECTED -> "Déconnecté"
            }
            val portSubtitle = "HDMI $portNum · $stateLabel"

            val (iconRes, bg) = resolveBranding(displayName)
            val targetInputId = activeChild?.id ?: parent.id
            val fallbackId = if (activeChild != null) parent.id else null

            result.add(
                HdmiSource(
                    inputId = targetInputId,
                    fallbackInputId = fallbackId,
                    portNumber = portNum,
                    displayName = displayName,
                    portSubtitle = portSubtitle,
                    state = state,
                    iconRes = iconRes,
                    bg = bg
                )
            )
        }

        return result.sortedBy { it.portNumber }
    }

    fun switchToHdmi(source: HdmiSource): Boolean {
        if (launchInputId(source.inputId)) return true
        val fallback = source.fallbackInputId ?: return false
        return launchInputId(fallback)
    }

    private fun launchInputId(inputId: String): Boolean {
        val uri = TvContract.buildChannelUriForPassthroughInput(inputId)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun extractPortNumber(info: TvInputInfo): Int? {
        val texts = listOfNotNull(readLabel(info), readCustomLabel(info))
        for (t in texts) {
            PORT_LABEL_REGEX.find(t)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        PORT_ID_REGEX.find(info.id)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return null
    }

    private fun readLabel(info: TvInputInfo): String? =
        runCatching { info.loadLabel(context)?.toString()?.trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }

    private fun readCustomLabel(info: TvInputInfo): String? =
        runCatching { info.loadCustomLabel(context)?.toString()?.trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }

    private fun pickBestLabel(info: TvInputInfo): String? {
        val custom = readCustomLabel(info)
        val label = readLabel(info)
        return when {
            !custom.isNullOrBlank() && !GENERIC_HDMI_NAME_REGEX.matches(custom) -> custom
            !label.isNullOrBlank() && !GENERIC_HDMI_NAME_REGEX.matches(label) -> label
            !custom.isNullOrBlank() -> custom
            else -> label
        }
    }

    private fun selectBestChild(mgr: TvInputManager, children: List<TvInputInfo>): TvInputInfo? {
        if (children.isEmpty()) return null
        return children.maxByOrNull { child ->
            val stateScore = when (readInputState(mgr, child.id)) {
                HdmiState.CONNECTED -> 20
                HdmiState.STANDBY -> 10
                HdmiState.DISCONNECTED -> 0
            }
            val labelScore = if (!pickBestLabel(child).isNullOrBlank()) 5 else 0
            stateScore + labelScore
        }
    }

    private fun resolveBestState(
        mgr: TvInputManager,
        parent: TvInputInfo,
        children: List<TvInputInfo>
    ): HdmiState {
        val allStates = (listOf(parent) + children).map { readInputState(mgr, it.id) }
        return when {
            HdmiState.CONNECTED in allStates -> HdmiState.CONNECTED
            HdmiState.STANDBY in allStates -> HdmiState.STANDBY
            else -> HdmiState.DISCONNECTED
        }
    }

    private fun readInputState(mgr: TvInputManager, inputId: String): HdmiState {
        return when (runCatching { mgr.getInputState(inputId) }.getOrDefault(TvInputManager.INPUT_STATE_DISCONNECTED)) {
            TvInputManager.INPUT_STATE_CONNECTED -> HdmiState.CONNECTED
            TvInputManager.INPUT_STATE_CONNECTED_STANDBY -> HdmiState.STANDBY
            else -> HdmiState.DISCONNECTED
        }
    }

    private fun resolveBranding(name: String): Pair<Int, LauncherConfig.TileBackground> {
        return when {
            PS5_REGEX.containsMatchIn(name) -> R.drawable.ic_brand_playstation to BG_PS5
            BLURAY_REGEX.containsMatchIn(name) -> R.drawable.ic_brand_bluray to BG_BLURAY
            SWITCH_REGEX.containsMatchIn(name) -> R.drawable.ic_brand_switch to BG_SWITCH
            ORANGE_REGEX.containsMatchIn(name) -> R.drawable.ic_brand_orange to BG_ORANGE
            else -> R.drawable.ic_hdmi_generic to BG_GENERIC
        }
    }
}
