package com.oledtv.launcher

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager

class HdmiController(private val context: Context) {

    private val tvInputManager: TvInputManager? =
        context.getSystemService(TvInputManager::class.java)

    fun getHdmiPortStates(): Map<Int, Boolean> {
        val mgr = tvInputManager ?: return emptyMap()
        val states = HashMap<Int, Boolean>()
        val allHdmi = runCatching {
            mgr.tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
        }.getOrDefault(emptyList())
        if (allHdmi.isEmpty()) return states

        for (port in 1..4) {
            val info = findInputForPort(port, allHdmi) ?: continue
            val connected = runCatching {
                mgr.getInputState(info.id) == TvInputManager.INPUT_STATE_CONNECTED
            }.getOrDefault(false)
            states[port] = connected
        }
        return states
    }

    fun switchToHdmi(port: Int): Boolean {
        val mgr = tvInputManager ?: return false
        val allHdmi = runCatching {
            mgr.tvInputList.filter { it.type == TvInputInfo.TYPE_HDMI }
        }.getOrDefault(emptyList())
        val info = findInputForPort(port, allHdmi) ?: return false

        val uri = TvContract.buildChannelUriForPassthroughInput(info.id)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun findInputForPort(port: Int, allHdmi: List<TvInputInfo>): TvInputInfo? {
        if (allHdmi.isEmpty()) return null
        val primary = allHdmi.filter { it.parentId == null }.ifEmpty { allHdmi }
        val labelRegex = Regex("\\bHDMI\\s*$port\\b", RegexOption.IGNORE_CASE)
        val idRegex = Regex("HDMI[_-]?$port\\b", RegexOption.IGNORE_CASE)

        return primary.firstOrNull { info ->
            val label = runCatching { info.loadLabel(context)?.toString() }.getOrNull().orEmpty()
            val custom = runCatching { info.loadCustomLabel(context)?.toString() }.getOrNull().orEmpty()
            labelRegex.containsMatchIn(label) || labelRegex.containsMatchIn(custom)
        } ?: primary.firstOrNull { info ->
            idRegex.containsMatchIn(info.id)
        } ?: primary.sortedBy { it.id }.getOrNull(port - 1)
            ?: allHdmi.firstOrNull { idRegex.containsMatchIn(it.id) }
            ?: allHdmi.sortedBy { it.id }.getOrNull(port - 1)
    }
}
