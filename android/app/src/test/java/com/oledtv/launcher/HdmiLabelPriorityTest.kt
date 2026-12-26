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
    fun customLabelTakesPriorityOverSystemLabelOnSameInput() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "Playback 1",
            customLabel = "Canal+",
            state = TvInputManager.INPUT_STATE_CONNECTED
        )

        assertEquals("Canal+", HdmiLabelPriorityResolver.extractPreferredLabel(primary))
        val resolved = HdmiLabelPriorityResolver.resolve(primary, emptyList())
        assertEquals("Canal+", resolved)
        val (style, displayName) = HdmiCecStyleResolver.resolveWithOverride(resolved, HdmiCecStyleResolver.OVERRIDE_AUTO)
        assertEquals(HdmiCecStyleResolver.DeviceCategory.CANAL_DECODER, style?.category)
        assertEquals(R.drawable.ic_canalplus, style?.iconRes)
        assertEquals("Canal+", displayName)
    }

    @Test
    fun customLabelOnPrimaryTakesPriorityOverGenericPlaybackCecChild() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "HDMI 2",
            customLabel = "Canal+",
            state = TvInputManager.INPUT_STATE_CONNECTED
        )
        val genericChild = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "Playback 1",
            customLabel = null,
            state = TvInputManager.INPUT_STATE_CONNECTED
        )

        val resolved = HdmiLabelPriorityResolver.resolve(primary, listOf(genericChild))
        assertEquals("Canal+", resolved)
    }

    @Test
    fun genericPlayback1MapsToLecteurBlurayWhenNoCustomLabel() {
        val primary = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "HDMI 3",
            customLabel = null,
            state = TvInputManager.INPUT_STATE_CONNECTED
        )
        val playbackChild = HdmiLabelPriorityResolver.InputLabels(
            systemLabel = "Playback 1",
            customLabel = null,
            state = TvInputManager.INPUT_STATE_CONNECTED
        )

        val resolved = HdmiLabelPriorityResolver.resolve(primary, listOf(playbackChild))
        assertEquals("Playback 1", resolved)
        val (style, displayName) = HdmiCecStyleResolver.resolveWithOverride(resolved, HdmiCecStyleResolver.OVERRIDE_AUTO)
        assertEquals(HdmiCecStyleResolver.DeviceCategory.BLURAY_PLAYER, style?.category)
        assertEquals(R.drawable.ic_bluray, style?.iconRes)
        assertEquals("Lecteur Blu-ray", displayName)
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
