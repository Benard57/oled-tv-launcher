package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsUiPolicyTest {

    @Test
    fun `SettingsStyleResolver selects Minimalist OLED when gpuScore is 4 or less and Liquid Glass when 5 or more`() {
        for (score in 0..4) {
            assertEquals(
                "Score $score should select MINIMALIST_OLED",
                SettingsVisualStyle.MINIMALIST_OLED,
                SettingsStyleResolver.resolve(gpuScore = score)
            )
        }
        for (score in 5..9) {
            assertEquals(
                "Score $score should select LIQUID_GLASS",
                SettingsVisualStyle.LIQUID_GLASS,
                SettingsStyleResolver.resolve(gpuScore = score)
            )
        }
    }

    @Test
    fun `SettingsStyleResolver respects manual overrides and performanceMode`() {
        // Mode Auto + Performance => Minimaliste OLED même sur GPU fort
        assertEquals(
            SettingsVisualStyle.MINIMALIST_OLED,
            SettingsStyleResolver.resolve(
                gpuScore = 9,
                userOverride = LauncherPrefs.SETTINGS_STYLE_AUTO,
                performanceMode = true
            )
        )

        // Override manuel Liquid Glass force le rendu même sur GPU faible
        assertEquals(
            SettingsVisualStyle.LIQUID_GLASS,
            SettingsStyleResolver.resolve(
                gpuScore = 2,
                userOverride = LauncherPrefs.SETTINGS_STYLE_LIQUID_GLASS,
                performanceMode = false
            )
        )

        // Override manuel Minimaliste OLED force le rendu même sur GPU fort
        assertEquals(
            SettingsVisualStyle.MINIMALIST_OLED,
            SettingsStyleResolver.resolve(
                gpuScore = 9,
                userOverride = LauncherPrefs.SETTINGS_STYLE_MINIMALIST,
                performanceMode = false
            )
        )

        // Cycle complet des overrides
        var cur = LauncherPrefs.SETTINGS_STYLE_AUTO
        cur = SettingsStyleResolver.cycleOverride(cur, 1)
        assertEquals(LauncherPrefs.SETTINGS_STYLE_LIQUID_GLASS, cur)
        cur = SettingsStyleResolver.cycleOverride(cur, 1)
        assertEquals(LauncherPrefs.SETTINGS_STYLE_MINIMALIST, cur)
        cur = SettingsStyleResolver.cycleOverride(cur, 1)
        assertEquals(LauncherPrefs.SETTINGS_STYLE_AUTO, cur)
    }

    @Test
    fun `SettingsNavigationMath DPAD_LEFT and BACK never toggle switches and return cleanly`() {
        val rowTags = listOf(
            "oled_protection_toggle",
            "snow_enabled_toggle",
            "performance_mode_toggle",
            "slideshow_shuffle_toggle",
            "ambient_music_toggle",
            "ambient_music_volume",
            "bg_mode_cycle",
            "settings_ui_style"
        )
        for (tag in rowTags) {
            assertFalse(SettingsKeyMath.consumesDpadLeft(tag))
            assertEquals(
                DpadLeftOutcome.FOCUS_SIDEBAR,
                SettingsNavigationMath.resolveDpadLeftAction(
                    zone = SettingsFocusZone.CONTENT,
                    hasSubpage = false,
                    focusedRowTag = tag,
                    isEditingText = false
                )
            )
        }

        // Sous-page : DPAD_LEFT et BACK ferment la sous-page sans modifier aucun toggle
        assertEquals(
            DpadLeftOutcome.POP_SUBPAGE,
            SettingsNavigationMath.resolveDpadLeftAction(
                zone = SettingsFocusZone.CONTENT,
                hasSubpage = true,
                focusedRowTag = "fav_app_com.netflix.ninja",
                isEditingText = false
            )
        )
        assertEquals(
            SettingsBackOutcome.POP_SUBPAGE,
            SettingsNavigationMath.resolveBackAction(
                zone = SettingsFocusZone.CONTENT,
                hasSubpage = true
            )
        )

        // EditText : DPAD_LEFT déplace le curseur dans le champ texte
        assertEquals(
            DpadLeftOutcome.PASS_TO_VIEW,
            SettingsNavigationMath.resolveDpadLeftAction(
                zone = SettingsFocusZone.CONTENT,
                hasSubpage = true,
                focusedRowTag = "weather_search_input",
                isEditingText = true
            )
        )

        // Sidebar : DPAD_LEFT est un no-op, BACK ferme les Paramètres
        assertEquals(
            DpadLeftOutcome.NO_OP,
            SettingsNavigationMath.resolveDpadLeftAction(
                zone = SettingsFocusZone.SIDEBAR,
                hasSubpage = false,
                focusedRowTag = "cat_appearance"
            )
        )
        assertEquals(
            SettingsBackOutcome.FOCUS_SIDEBAR,
            SettingsNavigationMath.resolveBackAction(SettingsFocusZone.CONTENT, hasSubpage = false)
        )
        assertEquals(
            SettingsBackOutcome.CLOSE_SETTINGS,
            SettingsNavigationMath.resolveBackAction(SettingsFocusZone.SIDEBAR, hasSubpage = false)
        )
    }

    @Test
    fun `SettingsCategory defines all 5 unified categories and adapts OLED title by flavor`() {
        assertEquals(5, SettingsCategory.entries.size)
        assertEquals("Apparence & OLED", SettingsCategory.APPEARANCE.displayTitle(oledFeaturesEnabled = true))
        assertEquals("Apparence", SettingsCategory.APPEARANCE.displayTitle(oledFeaturesEnabled = false))
        assertEquals("Diaporama & Photos", SettingsCategory.SLIDESHOW.displayTitle(oledFeaturesEnabled = true))
        assertEquals("Sources & Tuiles", SettingsCategory.SOURCES.displayTitle(oledFeaturesEnabled = true))
        assertEquals("Audio & Ambiance", SettingsCategory.AUDIO.displayTitle(oledFeaturesEnabled = true))
        assertEquals("Général & Système", SettingsCategory.SYSTEM.displayTitle(oledFeaturesEnabled = true))
    }

    @Test
    fun `ReadabilityVeilPolicy and ConfigBackupSerializer preserve new v1_2 fields`() {
        assertEquals("Auto", ReadabilityVeilPolicy.label(ReadabilityVeilPolicy.MODE_AUTO))
        assertEquals("Léger", ReadabilityVeilPolicy.label(ReadabilityVeilPolicy.MODE_LIGHT))
        assertEquals("Fort", ReadabilityVeilPolicy.label(ReadabilityVeilPolicy.MODE_STRONG))
        assertEquals("Désactivé", ReadabilityVeilPolicy.label(ReadabilityVeilPolicy.MODE_OFF))
        assertEquals(0f, ReadabilityVeilPolicy.alphaMultiplier(ReadabilityVeilPolicy.MODE_OFF), 0.0001f)
        assertTrue(
            ReadabilityVeilPolicy.alphaMultiplier(ReadabilityVeilPolicy.MODE_STRONG) >
                ReadabilityVeilPolicy.alphaMultiplier(ReadabilityVeilPolicy.MODE_LIGHT)
        )

        val snap = LauncherConfigSnapshot(
            readabilityVeilMode = ReadabilityVeilPolicy.MODE_LIGHT,
            settingsUiStyle = LauncherPrefs.SETTINGS_STYLE_MINIMALIST
        )
        val json = ConfigBackupSerializer.toJson(snap, appVersion = "1.2.3", exportedAtMs = 1700000000000L)
        val restored = ConfigBackupSerializer.fromJson(json).getOrThrow()
        assertEquals(ReadabilityVeilPolicy.MODE_LIGHT, restored.readabilityVeilMode)
        assertEquals(LauncherPrefs.SETTINGS_STYLE_MINIMALIST, restored.settingsUiStyle)
    }

    @Test
    fun `opening and closing submenus from non-first categories never falls back to Appearance`() {
        val subpageCases = listOf(
            Triple(SettingsCategory.SOURCES, SettingsSubpage.HDMI_OVERRIDES, "hdmi_overrides_menu" to "hdmi_override_back"),
            Triple(SettingsCategory.SOURCES, SettingsSubpage.HOME_APPS, "home_apps_menu" to "home_apps_back"),
            Triple(SettingsCategory.SOURCES, SettingsSubpage.WEATHER_SEARCH, "weather_city" to "weather_search_input"),
            Triple(SettingsCategory.AUDIO, SettingsSubpage.AUDIO_PICKER, "ambient_music_custom" to "audio_pick_back"),
            Triple(SettingsCategory.SYSTEM, SettingsSubpage.TV_HEALTH, "tv_health_menu" to "health_back")
        )

        for ((cat, subpage, keys) in subpageCases) {
            val (parentRowKey, initialSubFocusKey) = keys
            val inCategory = SettingsNavState(
                category = cat,
                subpage = SettingsSubpage.NONE,
                focusZone = SettingsFocusZone.CONTENT
            )

            val opened = SettingsNavigationMath.openSubpage(
                state = inCategory,
                subpage = subpage,
                returnRowKey = parentRowKey,
                initialFocusKey = initialSubFocusKey
            )
            assertEquals(cat, opened.category)
            assertEquals(subpage, opened.subpage)
            assertEquals(SettingsFocusZone.CONTENT, opened.focusZone)
            assertEquals(parentRowKey, opened.returnRowKey)
            assertEquals(initialSubFocusKey, opened.focusKey)

            // Focus parasite sur APPEARANCE (index 0) pendant removeAllViews() : doit être ignoré
            val suppressed = SettingsNavigationMath.onSidebarFocus(
                state = opened,
                focusedCategory = SettingsCategory.APPEARANCE,
                suppressSidebarFocus = true
            )
            assertFalse(suppressed.accepted)
            assertFalse(suppressed.shouldRebuildContent)
            assertEquals(opened, suppressed.state)

            // Retour via DPAD_LEFT depuis la sous-page -> revient sur la ligne parente de la MÊME catégorie
            val (afterLeftPop, leftOutcome) = SettingsNavigationMath.applyDpadLeft(
                state = opened,
                focusedRowTag = initialSubFocusKey,
                isEditingText = false
            )
            assertEquals(DpadLeftOutcome.POP_SUBPAGE, leftOutcome)
            assertEquals(cat, afterLeftPop.category)
            assertEquals(SettingsSubpage.NONE, afterLeftPop.subpage)
            assertEquals(SettingsFocusZone.CONTENT, afterLeftPop.focusZone)
            assertEquals(parentRowKey, afterLeftPop.focusKey)

            // Retour via BACK depuis la sous-page -> même comportement
            val (afterBackPop, backOutcome) = SettingsNavigationMath.applyBack(opened)
            assertEquals(SettingsBackOutcome.POP_SUBPAGE, backOutcome)
            assertEquals(cat, afterBackPop.category)
            assertEquals(SettingsSubpage.NONE, afterBackPop.subpage)
            assertEquals(parentRowKey, afterBackPop.focusKey)

            // Retour ensuite vers la barre latérale -> reste sur la MÊME catégorie (jamais APPEARANCE)
            val (backToSidebar, sidebarOutcome) = SettingsNavigationMath.applyDpadLeft(
                state = afterLeftPop,
                focusedRowTag = parentRowKey,
                isEditingText = false
            )
            assertEquals(DpadLeftOutcome.FOCUS_SIDEBAR, sidebarOutcome)
            assertEquals(cat, backToSidebar.category)
            assertEquals(SettingsFocusZone.SIDEBAR, backToSidebar.focusZone)
        }
    }

    @Test
    fun `onSidebarClick enters content preserving clicked category and onSidebarFocus updates only when unsuppressed`() {
        val initial = SettingsNavState(category = SettingsCategory.APPEARANCE)
        val clickedSlideshow = SettingsNavigationMath.onSidebarClick(initial, SettingsCategory.SLIDESHOW)
        assertEquals(SettingsCategory.SLIDESHOW, clickedSlideshow.category)
        assertEquals(SettingsFocusZone.CONTENT, clickedSlideshow.focusZone)
        assertEquals(SettingsSubpage.NONE, clickedSlideshow.subpage)

        val unsuppressed = SettingsNavigationMath.onSidebarFocus(
            state = clickedSlideshow,
            focusedCategory = SettingsCategory.SYSTEM,
            suppressSidebarFocus = false
        )
        assertTrue(unsuppressed.accepted)
        assertTrue(unsuppressed.shouldRebuildContent)
        assertEquals(SettingsCategory.SYSTEM, unsuppressed.state.category)
        assertEquals(SettingsFocusZone.SIDEBAR, unsuppressed.state.focusZone)
    }

    @Test
    fun `shouldApplyBackdropBlur enables RenderEffect only in Liquid Glass on Settings API 31+`() {
        assertTrue(
            SettingsStyleResolver.shouldApplyBackdropBlur(
                screenIsSettings = true,
                style = SettingsVisualStyle.LIQUID_GLASS,
                performanceMode = false,
                sdkInt = 31
            )
        )
        assertFalse(
            SettingsStyleResolver.shouldApplyBackdropBlur(
                screenIsSettings = true,
                style = SettingsVisualStyle.MINIMALIST_OLED,
                performanceMode = false,
                sdkInt = 34
            )
        )
        assertFalse(
            SettingsStyleResolver.shouldApplyBackdropBlur(
                screenIsSettings = true,
                style = SettingsVisualStyle.LIQUID_GLASS,
                performanceMode = true,
                sdkInt = 34
            )
        )
        assertFalse(
            SettingsStyleResolver.shouldApplyBackdropBlur(
                screenIsSettings = false,
                style = SettingsVisualStyle.LIQUID_GLASS,
                performanceMode = false,
                sdkInt = 34
            )
        )
        assertFalse(
            SettingsStyleResolver.shouldApplyBackdropBlur(
                screenIsSettings = true,
                style = SettingsVisualStyle.LIQUID_GLASS,
                performanceMode = false,
                sdkInt = 30
            )
        )
    }

    @Test
    fun `SettingsToggleVisualMath resolves Liquid Glass animation and Minimalist OLED instant render`() {
        val liquidOn = SettingsToggleVisualMath.resolve(
            style = SettingsVisualStyle.LIQUID_GLASS,
            checked = true,
            focused = true,
            animateRequested = true,
            reducedMotion = false
        )
        assertTrue(liquidOn.showPillSwitch)
        assertTrue(liquidOn.shouldAnimate)
        assertEquals(150L, liquidOn.durationMs)
        assertEquals(1f, liquidOn.thumbTravelRatio, 0.0001f)
        assertEquals(SettingsToggleVisualMath.TRACK_COLOR_ON, liquidOn.trackColor)

        val liquidOffFocused = SettingsToggleVisualMath.resolve(
            style = SettingsVisualStyle.LIQUID_GLASS,
            checked = false,
            focused = true,
            animateRequested = true,
            reducedMotion = false
        )
        assertTrue(liquidOffFocused.showPillSwitch)
        assertTrue(liquidOffFocused.shouldAnimate)
        assertEquals(150L, liquidOffFocused.durationMs)
        assertEquals(0f, liquidOffFocused.thumbTravelRatio, 0.0001f)
        assertEquals(SettingsToggleVisualMath.TRACK_COLOR_OFF_FOCUSED, liquidOffFocused.trackColor)

        val liquidOffUnfocused = SettingsToggleVisualMath.resolve(
            style = SettingsVisualStyle.LIQUID_GLASS,
            checked = false,
            focused = false,
            animateRequested = false,
            reducedMotion = false
        )
        assertFalse(liquidOffUnfocused.shouldAnimate)
        assertEquals(0L, liquidOffUnfocused.durationMs)
        assertEquals(SettingsToggleVisualMath.TRACK_COLOR_OFF_UNFOCUSED, liquidOffUnfocused.trackColor)

        val liquidReducedMotion = SettingsToggleVisualMath.resolve(
            style = SettingsVisualStyle.LIQUID_GLASS,
            checked = true,
            focused = true,
            animateRequested = true,
            reducedMotion = true
        )
        assertFalse(liquidReducedMotion.shouldAnimate)
        assertEquals(0L, liquidReducedMotion.durationMs)

        val oledOn = SettingsToggleVisualMath.resolve(
            style = SettingsVisualStyle.MINIMALIST_OLED,
            checked = true,
            focused = true,
            animateRequested = true,
            reducedMotion = false
        )
        assertFalse(oledOn.showPillSwitch)
        assertFalse(oledOn.shouldAnimate)
        assertEquals(0L, oledOn.durationMs)
        assertEquals("Activé", oledOn.labelText)

        val oledOff = SettingsToggleVisualMath.resolve(
            style = SettingsVisualStyle.MINIMALIST_OLED,
            checked = false,
            focused = true,
            animateRequested = true,
            reducedMotion = false
        )
        assertFalse(oledOff.showPillSwitch)
        assertFalse(oledOff.shouldAnimate)
        assertEquals("Désactivé", oledOff.labelText)
    }

    @Test
    fun `in-place toggle preserves active category focus and DPAD_LEFT or BACK returns to sidebar on same category`() {
        val cases = listOf(
            SettingsCategory.APPEARANCE to "oled_protection_toggle",
            SettingsCategory.SLIDESHOW to "slideshow_shuffle_toggle",
            SettingsCategory.SOURCES to "show_soundbar_toggle",
            SettingsCategory.AUDIO to "ambient_music_toggle"
        )
        for ((cat, rowKey) in cases) {
            val before = SettingsNavState(
                category = cat,
                subpage = SettingsSubpage.NONE,
                focusZone = SettingsFocusZone.CONTENT,
                focusKey = rowKey
            )
            val afterToggle = SettingsToggleVisualMath.stateAfterInPlaceToggle(before, rowKey)
            assertEquals(cat, afterToggle.category)
            assertEquals(SettingsSubpage.NONE, afterToggle.subpage)
            assertEquals(SettingsFocusZone.CONTENT, afterToggle.focusZone)
            assertEquals(rowKey, afterToggle.focusKey)

            val (afterLeft, leftOutcome) = SettingsNavigationMath.applyDpadLeft(
                state = afterToggle,
                focusedRowTag = rowKey,
                isEditingText = false
            )
            assertEquals(DpadLeftOutcome.FOCUS_SIDEBAR, leftOutcome)
            assertEquals(cat, afterLeft.category)
            assertEquals(SettingsFocusZone.SIDEBAR, afterLeft.focusZone)

            val (afterBack, backOutcome) = SettingsNavigationMath.applyBack(afterToggle)
            assertEquals(SettingsBackOutcome.FOCUS_SIDEBAR, backOutcome)
            assertEquals(cat, afterBack.category)
            assertEquals(SettingsFocusZone.SIDEBAR, afterBack.focusZone)
        }
    }
}
