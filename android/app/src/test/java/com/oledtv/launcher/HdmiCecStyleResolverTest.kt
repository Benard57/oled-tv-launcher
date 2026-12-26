package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HdmiCecStyleResolverTest {

    @Test
    fun resolvesOrangeDecoderIncludingReceptNumerique() {
        for (name in listOf("Orange TV", "Livebox 6", "Décodeur UHD", "Decodeur TV", "UHD 4K", "Récept. numérique", "Récepteur numérique")) {
            val style = HdmiCecStyleResolver.resolve(name)
            assertEquals("Expected ORANGE for '$name'", HdmiCecStyleResolver.DeviceCategory.ORANGE_DECODER, style?.category)
            assertEquals(R.drawable.ic_brand_orange, style?.iconRes)
        }
        val (style, adaptedName) = HdmiCecStyleResolver.resolveWithOverride("Récept. numérique", HdmiCecStyleResolver.OVERRIDE_AUTO)
        assertEquals(HdmiCecStyleResolver.DeviceCategory.ORANGE_DECODER, style?.category)
        assertEquals("Orange TV", adaptedName)
    }

    @Test
    fun resolvesFrenchIspBoxesBouyguesFreeCanal() {
        for (name in listOf("Bouygues Telecom", "Bbox 4K", "Bbox Ultym", "B-Box")) {
            val style = HdmiCecStyleResolver.resolve(name)
            assertEquals("Expected BOUYGUES for '$name'", HdmiCecStyleResolver.DeviceCategory.BOUYGUES_BBOX, style?.category)
            assertEquals(R.drawable.ic_brand_bouygues, style?.iconRes)
        }
        for (name in listOf("Free", "Freebox", "Freebox Pop", "Pop", "Delta", "Freebox Ultra", "Ultra", "Freebox Devialet")) {
            val style = HdmiCecStyleResolver.resolve(name)
            assertEquals("Expected FREE for '$name'", HdmiCecStyleResolver.DeviceCategory.FREE_FREEBOX, style?.category)
            assertEquals(R.drawable.ic_brand_free, style?.iconRes)
        }
        for (name in listOf("Canal+", "CANAL", "Le Décodeur", "Le Decodeur Canal+")) {
            val style = HdmiCecStyleResolver.resolve(name)
            assertEquals("Expected CANAL for '$name'", HdmiCecStyleResolver.DeviceCategory.CANAL_DECODER, style?.category)
            assertEquals(R.drawable.ic_canalplus, style?.iconRes)
            assertTrue("Expected wide official Canal+ logo", style?.wideIcon == true)
        }
    }

    @Test
    fun resolvesBlurayPlayerWithOfficialLogoAndMapsGenericLabels() {
        val blurayInputs = listOf(
            "playback_1",
            "Playback_1",
            "playback_2",
            "playback1",
            "playback-1",
            "Playback 1",
            "Playback 2",
            "Playback",
            "Player",
            "player_1",
            "Disc",
            "DVD",
            "DVD Recorder",
            "BD",
            "BD Player",
            "BD_Player",
            "Blu-ray",
            "Bluray",
            "Lecteur Blu-ray",
            "Blu-ray Ultra HD",
            "Panasonic",
            "Panasonic DP-UB9000",
            "UB9000"
        )
        for (name in blurayInputs) {
            val (style, adaptedName) = HdmiCecStyleResolver.resolveWithOverride(name, HdmiCecStyleResolver.OVERRIDE_AUTO)
            assertEquals("Expected BLURAY for '$name'", HdmiCecStyleResolver.DeviceCategory.BLURAY_PLAYER, style?.category)
            assertEquals("Expected ic_bluray for '$name'", R.drawable.ic_bluray, style?.iconRes)
            assertTrue("Expected wide official Blu-ray logo for '$name'", style?.wideIcon == true)
            assertEquals("Expected 'Lecteur Blu-ray' for '$name'", "Lecteur Blu-ray", adaptedName)
        }
    }

    @Test
    fun resolvesRawPlaybackUnderscoreOneToLecteurBlurayWithBlurayIcon() {
        for (raw in listOf("playback_1", "Playback_1")) {
            val (style, displayName) = HdmiCecStyleResolver.resolveWithOverride(raw, HdmiCecStyleResolver.OVERRIDE_AUTO)
            assertEquals(HdmiCecStyleResolver.DeviceCategory.BLURAY_PLAYER, style?.category)
            assertEquals(R.drawable.ic_bluray, style?.iconRes)
            assertEquals("Lecteur Blu-ray", displayName)
        }
    }

    @Test
    fun resolvesSamsungAndGenericSoundbars() {
        for (name in listOf("HW-Q810F", "Samsung Q850", "HW-Q850D", "Barre de son Samsung", "Q990D")) {
            val style = HdmiCecStyleResolver.resolve(name)
            assertEquals("Expected SOUNDBAR for '$name'", HdmiCecStyleResolver.DeviceCategory.SOUNDBAR, style?.category)
            assertEquals(R.drawable.ic_brand_samsung, style?.iconRes)
            assertTrue(style?.wideIcon == true)
        }
        for (name in listOf("Soundbar", "Audio System", "HDMI eARC", "Barre de son", "Sonos Arc")) {
            val style = HdmiCecStyleResolver.resolve(name)
            assertEquals("Expected SOUNDBAR for '$name'", HdmiCecStyleResolver.DeviceCategory.SOUNDBAR, style?.category)
            assertEquals(R.drawable.ic_brand_soundbar, style?.iconRes)
        }
    }

    @Test
    fun manualOverrideTakesPrecedenceOverAutoCec() {
        val (freeStyle, freeName) = HdmiCecStyleResolver.resolveWithOverride("HDMI 3", "free")
        assertEquals(HdmiCecStyleResolver.DeviceCategory.FREE_FREEBOX, freeStyle?.category)
        assertEquals("Freebox", freeName)

        val (genericStyle, genericName) = HdmiCecStyleResolver.resolveWithOverride("PlayStation 5", HdmiCecStyleResolver.OVERRIDE_GENERIC)
        assertNull(genericStyle)
        assertEquals("PlayStation 5", genericName)
    }

    @Test
    fun resolvesConsolesAndUncorroboratedFallback() {
        assertEquals(HdmiCecStyleResolver.DeviceCategory.PLAYSTATION, HdmiCecStyleResolver.resolve("PlayStation 5")?.category)
        assertEquals(HdmiCecStyleResolver.DeviceCategory.NINTENDO_SWITCH, HdmiCecStyleResolver.resolve("Nintendo Switch 2")?.category)
        assertEquals(HdmiCecStyleResolver.DeviceCategory.XBOX, HdmiCecStyleResolver.resolve("Xbox Series X")?.category)
        assertNull(HdmiCecStyleResolver.resolve("Apple TV 4K"))
        assertNull(HdmiCecStyleResolver.resolve("HDMI 1"))
        assertNull(HdmiCecStyleResolver.resolve(null))
    }
}
