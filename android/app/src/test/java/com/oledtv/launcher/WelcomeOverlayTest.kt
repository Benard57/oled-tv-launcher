package com.oledtv.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WelcomeOverlayTest {

    @Test
    fun `cold boot welcome animation durations stay in 2_5s to 3_5s Cinetic target window`() {
        assertEquals(3200L, WelcomeOverlayView.FULL_DURATION_MS)
        assertEquals(2500L, WelcomeOverlayView.FALLBACK_DURATION_MS)
        assertTrue(WelcomeOverlayView.FULL_DURATION_MS in 2500L..3500L)
        assertTrue(WelcomeOverlayView.FALLBACK_DURATION_MS in 2500L..3500L)
        assertEquals(3.20f, WelcomeTimelineMath.FULL_DURATION_SEC, 0.001f)
        assertEquals(2.50f, WelcomeTimelineMath.FALLBACK_DURATION_SEC, 0.001f)
    }

    @Test
    fun `WelcomeTimelineMath curves stay bounded, smooth and physically coherent`() {
        assertEquals(0f, WelcomeTimelineMath.defaultEnterCurve(0f), 1e-4f)
        assertEquals(1f, WelcomeTimelineMath.defaultEnterCurve(1f), 1e-4f)
        assertEquals(0f, WelcomeTimelineMath.defaultExitCurve(0f), 1e-4f)
        assertEquals(1f, WelcomeTimelineMath.defaultExitCurve(1f), 1e-4f)

        // Courbe d'entrée Cinetic : rapide au départ (> 0.65 dès u = 0.25) et strictement monotone
        var prevEnter = 0f
        for (i in 1..20) {
            val u = i / 20f
            val v = WelcomeTimelineMath.defaultEnterCurve(u)
            assertTrue("Enter curve should be non-decreasing at $u", v >= prevEnter - 1e-5f)
            assertTrue("Enter curve out of [0,1] at $u", v in 0f..1f)
            prevEnter = v
        }
        assertTrue(WelcomeTimelineMath.defaultEnterCurve(0.25f) > 0.65f)

        // Ressort amorti : démarre à 0, finit exactement à 1, micro-overshoot maîtrisé (< 1.04)
        assertEquals(0f, WelcomeTimelineMath.springSettle(0f), 1e-4f)
        assertEquals(1f, WelcomeTimelineMath.springSettle(1f), 1e-4f)
        var maxSpring = 0f
        for (i in 1..100) {
            val v = WelcomeTimelineMath.springSettle(i / 100f)
            assertTrue("Spring value negative at $i", v >= 0f)
            if (v > maxSpring) maxSpring = v
        }
        assertTrue("Spring peak $maxSpring should remain subtle", maxSpring in 0.99f..1.04f)
    }

    @Test
    fun `FULL mode choreography draws prism, reveals lead and strong, holds cleanly, then fades to black and launcher`() {
        val state = WelcomeFrameState()

        // t = 0.0s : écran noir pur prêt, overlay opaque
        WelcomeTimelineMath.evaluate(0f, fallback = false, hasLead = true, out = state)
        assertEquals(1f, state.overlayAlpha, 1e-4f)
        assertEquals(0f, state.topProgress, 1e-4f)
        assertEquals(0f, state.leadAlpha, 1e-4f)
        assertEquals(0f, state.strongAlpha, 1e-4f)

        // t = 0.35s : prisme en cours de tracé dynamique, phrase pas encore entrée
        WelcomeTimelineMath.evaluate(0.35f, fallback = false, hasLead = true, out = state)
        assertTrue(state.topProgress in 0.5f..1f)
        assertTrue(state.bottomProgress > 0.3f)
        assertTrue(state.logoScale in 0.90f..1.02f)
        assertEquals(0f, state.leadAlpha, 1e-4f)

        // t = 0.68s : lead visible avant strong (décalage Cinetic)
        WelcomeTimelineMath.evaluate(0.68f, fallback = false, hasLead = true, out = state)
        assertTrue(state.leadAlpha > state.strongAlpha)
        assertTrue(state.leadAlpha > 0.4f)

        // Phase de maintien immobile (t = 1.40s et t = 2.20s) : 100 % net et stationnaire
        val holdA = WelcomeTimelineMath.evaluate(1.40f, fallback = false, hasLead = true, out = WelcomeFrameState())
        val holdB = WelcomeTimelineMath.evaluate(2.20f, fallback = false, hasLead = true, out = WelcomeFrameState())
        assertEquals(1f, holdA.contentAlpha, 1e-4f)
        assertEquals(1f, holdA.overlayAlpha, 1e-4f)
        assertEquals(1f, holdA.leadAlpha, 1e-4f)
        assertEquals(1f, holdA.strongAlpha, 1e-4f)
        assertEquals(1f, holdA.subAlpha, 1e-4f)
        assertEquals(0f, holdA.leadRiseNorm, 1e-4f)
        assertEquals(0f, holdA.strongRiseNorm, 1e-4f)
        assertEquals(1f, holdA.logoScale, 1e-4f)
        assertEquals(holdA.logoScale, holdB.logoScale, 1e-4f)
        assertEquals(holdA.leadAlpha, holdB.leadAlpha, 1e-4f)
        assertEquals(holdA.strongAlpha, holdB.strongAlpha, 1e-4f)

        // t = 2.65s : contenu en cours d'extinction vers #000000 pur, overlay encore opaque
        WelcomeTimelineMath.evaluate(2.65f, fallback = false, hasLead = true, out = state)
        assertTrue(state.contentAlpha in 0.05f..0.90f)
        assertEquals(1f, state.overlayAlpha, 1e-4f)
        assertTrue(state.exitShiftNorm > 0f)

        // t = 2.84s : noir pur atteint (contentAlpha == 0) avant le fondu vers le launcher
        WelcomeTimelineMath.evaluate(WelcomeTimelineMath.FULL_PURE_BLACK_SEC, fallback = false, hasLead = true, out = state)
        assertEquals(0f, state.contentAlpha, 1e-4f)
        assertEquals(1f, state.overlayAlpha, 1e-4f)

        // t = 3.02s : fondu doux vers le launcher (contentAlpha reste 0, overlayAlpha diminue)
        WelcomeTimelineMath.evaluate(3.02f, fallback = false, hasLead = true, out = state)
        assertEquals(0f, state.contentAlpha, 1e-4f)
        assertTrue(state.overlayAlpha in 0.05f..0.90f)

        // t = 3.20s : complètement révélé (overlayAlpha == 0)
        WelcomeTimelineMath.evaluate(WelcomeTimelineMath.FULL_DURATION_SEC, fallback = false, hasLead = true, out = state)
        assertEquals(0f, state.contentAlpha, 1e-4f)
        assertEquals(0f, state.overlayAlpha, 1e-4f)
    }

    @Test
    fun `FULL mode starts strong immediately when phrase has empty lead like Bon visionnage`() {
        val singlePart = WelcomePhraseRotator.PHRASES.first { it.lead.isEmpty() }
        assertEquals("Bon visionnage.", singlePart.fullText)

        val state = WelcomeTimelineMath.evaluate(0.60f, fallback = false, hasLead = false, out = WelcomeFrameState())
        assertEquals(0f, state.leadAlpha, 1e-4f)
        assertTrue("Strong should already be appearing at 0.60s when lead is empty", state.strongAlpha > 0.4f)
    }

    @Test
    fun `FALLBACK mode uses static complete geometry and clean fade to black then launcher`() {
        val mid = WelcomeTimelineMath.evaluate(1.20f, fallback = true, hasLead = true, out = WelcomeFrameState())
        assertEquals(1f, mid.topProgress, 1e-4f)
        assertEquals(1f, mid.bottomProgress, 1e-4f)
        assertEquals(1f, mid.diagProgress, 1e-4f)
        assertEquals(1f, mid.standProgress, 1e-4f)
        assertEquals(1f, mid.logoAlpha, 1e-4f)
        assertEquals(1f, mid.leadAlpha, 1e-4f)
        assertEquals(1f, mid.strongAlpha, 1e-4f)
        assertEquals(1f, mid.overlayAlpha, 1e-4f)

        val pureBlack = WelcomeTimelineMath.evaluate(
            WelcomeTimelineMath.FALLBACK_PURE_BLACK_SEC,
            fallback = true,
            hasLead = true,
            out = WelcomeFrameState()
        )
        assertEquals(0f, pureBlack.contentAlpha, 1e-4f)
        assertEquals(1f, pureBlack.overlayAlpha, 1e-4f)

        val end = WelcomeTimelineMath.evaluate(
            WelcomeTimelineMath.FALLBACK_DURATION_SEC,
            fallback = true,
            hasLead = true,
            out = WelcomeFrameState()
        )
        assertEquals(0f, end.contentAlpha, 1e-4f)
        assertEquals(0f, end.overlayAlpha, 1e-4f)
    }

    @Test
    fun `WelcomePhraseRotator exposes key slogans and handles invalid indices safely`() {
        val allTexts = WelcomePhraseRotator.PHRASES.map { it.fullText }
        assertEquals(20, allTexts.size)
        assertTrue(allTexts.contains("Votre Smart TV, repensée pour la fluidité."))
        assertTrue(allTexts.contains("Allumé. Prêt. Fluide."))
        assertTrue(allTexts.contains("Le luxe d'une interface légère."))

        assertEquals(WelcomePhraseRotator.DEFAULT_PHRASE, WelcomePhraseRotator.phraseAt(-1))
        assertEquals(WelcomePhraseRotator.DEFAULT_PHRASE, WelcomePhraseRotator.phraseAt(99))

        val rng = Random(42)
        val firstFromInvalid = WelcomePhraseRotator.nextIndex(-1, rng)
        assertTrue(firstFromInvalid in 0 until 20)
        val firstFromOverflow = WelcomePhraseRotator.nextIndex(999, rng)
        assertTrue(firstFromOverflow in 0 until 20)

        var last = firstFromInvalid
        repeat(100) {
            val (idx, _) = WelcomePhraseRotator.nextPhrase(last, rng)
            assertNotEquals(last, idx)
            last = idx
        }
    }
}
