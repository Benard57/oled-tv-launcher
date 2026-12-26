package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler

/**
 * Règles pures et testables de priorité entre libellé personnalisé TV (`loadCustomLabel`)
 * et libellé système HDMI-CEC (`loadLabel`).
 * Sur chaque entrée, `customLabel` est toujours vérifié en priorité avant `systemLabel` ;
 * un enfant CEC actif spécifique (ex. PlayStation 5) garde la priorité sur le port parent,
 * tandis qu'un label générique (ex. `Playback 1`) cède face à un libellé custom explicite.
 */
object HdmiLabelPriorityResolver {

    data class InputLabels(
        val systemLabel: String?,
        val customLabel: String?,
        val state: Int,
        val inputId: String? = null
    )

    private val genericHdmiRegex = Regex(
        "^HDMI\\s*\\d+(\\s*([/-]|\\()\\s*(e?ARC|MHL|DVI)\\)?)?$",
        RegexOption.IGNORE_CASE
    )

    private val genericPlaybackRegex = Regex(
        "^(playback|player)[\\s_-]*\\d*$",
        RegexOption.IGNORE_CASE
    )

    private val inputIdPlaybackRegex = Regex(
        "\\bplayback[\\s_-]*\\d*\\b",
        RegexOption.IGNORE_CASE
    )

    fun isGenericHdmiLabel(text: String): Boolean = genericHdmiRegex.matches(text.trim())

    fun isGenericPlaybackLabel(text: String): Boolean {
        val normalized = text
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return genericPlaybackRegex.matches(normalized)
    }

    private fun extractPlaybackTokenFromId(inputId: String?): String? {
        if (inputId.isNullOrBlank()) return null
        val normalized = inputId
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return inputIdPlaybackRegex.find(normalized)?.value
    }

    /**
     * Retourne le libellé prioritaire d'une entrée unique :
     * `loadCustomLabel` avant `loadLabel` (en ignorant les libellés génériques `HDMI x`).
     */
    fun extractPreferredLabel(labels: InputLabels): String? {
        val custom = labels.customLabel?.trim()
        if (!custom.isNullOrBlank() && !isGenericHdmiLabel(custom)) return custom
        val sys = labels.systemLabel?.trim()
        if (!sys.isNullOrBlank() && !isGenericHdmiLabel(sys)) return sys
        return null
    }

    fun resolve(primary: InputLabels, cecChildren: List<InputLabels>): String? {
        val orderedChildren = cecChildren.sortedBy { stateRank(it.state) }
        var genericChildFallback: String? = null

        // 1. Enfants CEC actifs : `customLabel` en priorité, puis `systemLabel` spécifique
        for (child in orderedChildren) {
            val childCustom = child.customLabel?.trim()
            if (!childCustom.isNullOrBlank() && !isGenericHdmiLabel(childCustom)) {
                return childCustom
            }
            val childSys = child.systemLabel?.trim()
            if (!childSys.isNullOrBlank() && !isGenericHdmiLabel(childSys)) {
                if (!isGenericPlaybackLabel(childSys)) {
                    return childSys
                }
                if (genericChildFallback == null) {
                    genericChildFallback = childSys
                }
            }
        }

        // 2. Port matériel principal : `loadCustomLabel` en priorité avant `loadLabel`
        val primaryCustom = primary.customLabel?.trim()
        if (!primaryCustom.isNullOrBlank() && !isGenericHdmiLabel(primaryCustom)) {
            return primaryCustom
        }

        // 3. Repli sur un enfant CEC générique (ex. "Playback 1" -> mappé en "Lecteur Blu-ray")
        if (genericChildFallback != null) {
            return genericChildFallback
        }

        // 4. Repli sur `loadLabel` du port matériel principal
        val primarySys = primary.systemLabel?.trim()
        if (!primarySys.isNullOrBlank() && !isGenericHdmiLabel(primarySys)) {
            return primarySys
        }

        // 5. Dernier repli : jeton `playback_1` / `playback` présent dans `input.id`
        for (child in orderedChildren) {
            extractPlaybackTokenFromId(child.inputId)?.let { return it }
        }
        extractPlaybackTokenFromId(primary.inputId)?.let { return it }

        return null
    }

    private fun stateRank(state: Int): Int = when (state) {
        TvInputManager.INPUT_STATE_CONNECTED -> 0
        TvInputManager.INPUT_STATE_CONNECTED_STANDBY -> 1
        else -> 2
    }
}

class HdmiController(private val context: Context) {

    data class HdmiPortState(
        val port: Int,
        val connected: Boolean,
        val standby: Boolean = false,
        val cecDeviceName: String? = null
    )

    private val tvInputManager: TvInputManager? =
        context.getSystemService(TvInputManager::class.java)

    private var activeCallback: TvInputManager.TvInputCallback? = null

    fun registerChangeListener(handler: Handler, onChanged: () -> Unit) {
        val mgr = tvInputManager ?: return
        unregisterChangeListener()
        val cb = object : TvInputManager.TvInputCallback() {
            override fun onInputStateChanged(inputId: String, state: Int) = onChanged()
            override fun onInputAdded(inputId: String) = onChanged()
            override fun onInputRemoved(inputId: String) = onChanged()
            override fun onInputUpdated(inputId: String) = onChanged()
            override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) = onChanged()
        }
        runCatching {
            mgr.registerCallback(cb, handler)
            activeCallback = cb
        }
    }

    fun unregisterChangeListener() {
        val mgr = tvInputManager ?: return
        val cb = activeCallback ?: return
        runCatching { mgr.unregisterCallback(cb) }
        activeCallback = null
    }

    fun getHdmiPortStates(maxPorts: Int = LauncherConfig.MAX_HDMI_PORTS): Map<Int, HdmiPortState> {
        val mgr = tvInputManager ?: return emptyMap()
        val states = HashMap<Int, HdmiPortState>()
        val allHdmi = runCatching {
            mgr.tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
        }.getOrDefault(emptyList())
        if (allHdmi.isEmpty()) return states

        for (port in 1..maxPorts) {
            val primary = findInputForPort(port, allHdmi) ?: continue
            val cecChildren = findCecChildrenForPort(port, primary, allHdmi)

            val primaryState = runCatching { mgr.getInputState(primary.id) }
                .getOrDefault(TvInputManager.INPUT_STATE_DISCONNECTED)
            val childEntries = cecChildren.map { child ->
                val st = runCatching { mgr.getInputState(child.id) }
                    .getOrDefault(TvInputManager.INPUT_STATE_DISCONNECTED)
                readInputLabels(child, st)
            }

            val isConnected = primaryState == TvInputManager.INPUT_STATE_CONNECTED ||
                childEntries.any { it.state == TvInputManager.INPUT_STATE_CONNECTED }
            val isStandby = !isConnected && (
                primaryState == TvInputManager.INPUT_STATE_CONNECTED_STANDBY ||
                    childEntries.any { it.state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY } ||
                    cecChildren.isNotEmpty()
                )

            val cecName = HdmiLabelPriorityResolver.resolve(
                primary = readInputLabels(primary, primaryState),
                cecChildren = childEntries
            )
            states[port] = HdmiPortState(
                port = port,
                connected = isConnected,
                standby = isStandby,
                cecDeviceName = cecName
            )
        }
        return states
    }

    fun switchToHdmi(port: Int): Boolean {
        val mgr = tvInputManager ?: return false
        val allHdmi = runCatching {
            mgr.tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
        }.getOrDefault(emptyList())
        val primary = findInputForPort(port, allHdmi) ?: return false
        val cecChildren = findCecChildrenForPort(port, primary, allHdmi)
        val target = cecChildren.firstOrNull { child ->
            runCatching {
                mgr.getInputState(child.id) == TvInputManager.INPUT_STATE_CONNECTED
            }.getOrDefault(false)
        } ?: cecChildren.firstOrNull() ?: primary

        val uri = TvContract.buildChannelUriForPassthroughInput(target.id)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun readInputLabels(info: TvInputInfo, state: Int): HdmiLabelPriorityResolver.InputLabels {
        val custom = runCatching { info.loadCustomLabel(context)?.toString()?.trim() }.getOrNull()
        val sys = runCatching { info.loadLabel(context)?.toString()?.trim() }.getOrNull()
        return HdmiLabelPriorityResolver.InputLabels(
            systemLabel = sys,
            customLabel = custom,
            state = state,
            inputId = info.id
        )
    }

    private fun isVirtualCecInput(info: TvInputInfo): Boolean =
        info.parentId != null || Regex("/HDMI[1-9][0-9A-Fa-f]{3,}$", RegexOption.IGNORE_CASE).containsMatchIn(info.id)

    private fun findCecChildrenForPort(
        port: Int,
        primary: TvInputInfo,
        allHdmi: List<TvInputInfo>
    ): List<TvInputInfo> {
        val physRegex = Regex("/HDMI${port}[0-9A-Fa-f]{3,}$", RegexOption.IGNORE_CASE)
        return allHdmi.filter { candidate ->
            candidate.id != primary.id && (
                candidate.parentId == primary.id ||
                    physRegex.containsMatchIn(candidate.id)
                )
        }
    }

    private fun findInputForPort(port: Int, allHdmi: List<TvInputInfo>): TvInputInfo? {
        if (allHdmi.isEmpty()) return null
        val hardwarePorts = allHdmi.filter { !isVirtualCecInput(it) }.ifEmpty {
            allHdmi.filter { it.parentId == null }.ifEmpty { allHdmi }
        }
        val labelRegex = Regex("\\bHDMI\\s*$port\\b", RegexOption.IGNORE_CASE)
        val idRegex = Regex("HDMI[_-]?$port\\b", RegexOption.IGNORE_CASE)

        return hardwarePorts.firstOrNull { info ->
            val label = runCatching { info.loadLabel(context)?.toString() }.getOrNull().orEmpty()
            val custom = runCatching { info.loadCustomLabel(context)?.toString() }.getOrNull().orEmpty()
            labelRegex.containsMatchIn(label) || labelRegex.containsMatchIn(custom)
        } ?: hardwarePorts.firstOrNull { info ->
            idRegex.containsMatchIn(info.id)
        } ?: hardwarePorts.sortedBy { it.id }.getOrNull(port - 1)
            ?: allHdmi.firstOrNull { idRegex.containsMatchIn(it.id) }
            ?: allHdmi.sortedBy { it.id }.getOrNull(port - 1)
    }
}
