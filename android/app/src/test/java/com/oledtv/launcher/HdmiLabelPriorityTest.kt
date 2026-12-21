package com.oledtv.launcher

import android.media.tv.TvInputManager
import org.junit.Assert.assertEquals
import org.junit.Test

class HdmiLabelPriorityTest {

    @Test
    fun activePs5CecChildOverridesStaticBlurayLabelOnHdmi1() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "HDMI 1",
            customLabel = "Lecteur Blu-ray",
            state = TvInputManager.INPUT_STATE_CONNECTED
        )
        val ps5Child = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "PlayStation 5",
            customLabel = null,
            state = TvInputManager.INPUT_STATE_CONNECTED
        )

        val resolved = HdmiLabelPriorityResolver.resolve(primary, listOf(ps5Child))
        assertEquals("PlayStation 5", resolved)
        assertEquals(
            HdmiCecStyleResolver.DeviceCategory.PLAYSTATION,
            HdmiCecStyleResolver.resolve(resolved)?.category
        )
    }

    @Test
    fun activeCecChildBeatsStandbyCecChild() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "HDMI 1",
            customLabel = "Lecteur Blu-ray",
            state = TvInputManager.INPUT_STATE_CONNECTED
        )
        val standbyBluray = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "Panasonic DP-UB9000",
            customLabel = null,
            state = TvInputManager.INPUT_STATE_CONNECTED_STANDBY
        )
        val activePs5 = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "PlayStation 5",
            customLabel = null,
            state = TvInputManager.INPUT_STATE_CONNECTED
        )

        val resolved = HdmiLabelPriorityResolver.resolve(primary, listOf(standbyBluray, activePs5))
        assertEquals("PlayStation 5", resolved)
    }

    @Test
    fun dynamicSystemLabelOnPrimaryOverridesStaticCustomLabel() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "PlayStation 5",
            customLabel = "Lecteur Blu-ray",
            state = TvInputManager.INPUT_STATE_CONNECTED
        )

        val resolved = HdmiLabelPriorityResolver.resolve(primary, emptyList())
        assertEquals("PlayStation 5", resolved)
        assertEquals(
            HdmiCecStyleResolver.DeviceCategory.PLAYSTATION,
            HdmiCecStyleResolver.resolve(resolved)?.category
        )
    }

    @Test
    fun fallsBackToStaticTvCustomLabelWhenNoActiveCec() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "HDMI 1",
            customLabel = "Lecteur Blu-ray",
            state = TvInputManager.INPUT_STATE_CONNECTED_STANDBY
        )

        val resolved = HdmiLabelPriorityResolver.resolve(primary, emptyList())
        assertEquals("Lecteur Blu-ray", resolved)
        assertEquals(
            HdmiCecStyleResolver.DeviceCategory.BLURAY_PLAYER,
            HdmiCecStyleResolver.resolve(resolved)?.category
        )
    }
}
