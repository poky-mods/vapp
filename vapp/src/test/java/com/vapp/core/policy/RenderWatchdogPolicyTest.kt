package com.vapp.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderWatchdogPolicyTest {

    @Test
    fun aSizedChildCountsAsRendered() {
        assertEquals(RenderState.RENDERED, RenderWatchdogPolicy.classify(1, 1080, 1920, stage = 1))
        // Width or height alone is enough: a child mid-layout still proves it drew.
        assertEquals(RenderState.RENDERED, RenderWatchdogPolicy.classify(1, 1080, 0, stage = 1))
        assertEquals(RenderState.RENDERED, RenderWatchdogPolicy.classify(1, 0, 1920, stage = 1))
    }

    @Test
    fun anEmptyContentAtTheFirstProbeIsOnlyASplash() {
        // The old single-probe watchdog called this "blank" and sent readers after
        // a rendering bug that did not exist.
        assertEquals(RenderState.SPLASH, RenderWatchdogPolicy.classify(0, 0, 0, stage = 1))
    }

    @Test
    fun anEmptyContentAtTheSecondProbeIsAStall() {
        assertEquals(RenderState.STALLED, RenderWatchdogPolicy.classify(0, 0, 0, stage = 2))
    }

    @Test
    fun aZeroSizedChildIsNotTreatedAsRendered() {
        // Laid out but not sized: nothing visible yet.
        assertEquals(RenderState.SPLASH, RenderWatchdogPolicy.classify(2, 0, 0, stage = 1))
        assertEquals(RenderState.STALLED, RenderWatchdogPolicy.classify(2, 0, 0, stage = 2))
    }

    @Test
    fun splashMarkersBuyTimeButDoNotSuppressTheVerdict() {
        assertTrue(RenderWatchdogPolicy.looksLikeSplash("com.game.SplashActivity"))
        assertTrue(RenderWatchdogPolicy.looksLikeSplash("com.game.UnityPlayerActivity"))
        assertTrue(RenderWatchdogPolicy.looksLikeSplash("com.licensing.KeyImportActivity"))
        assertFalse(RenderWatchdogPolicy.looksLikeSplash("com.game.MainMenuActivity"))

        // The marker changes naming, never the classification: an empty splash
        // past stage 1 is still a stall.
        assertEquals(RenderState.STALLED, RenderWatchdogPolicy.classify(0, 0, 0, stage = 2))
    }

    @Test
    fun aContendedDeviceDefersTheStallVerdict() {
        assertTrue(RenderWatchdogPolicy.shouldDeferVerdict(stage = 2, cpuContended = true))
        // The first probe is only ever a splash, so contention cannot affect it.
        assertFalse(RenderWatchdogPolicy.shouldDeferVerdict(stage = 1, cpuContended = true))
        assertFalse(RenderWatchdogPolicy.shouldDeferVerdict(stage = 2, cpuContended = false))
    }

    @Test
    fun theSecondProbeIsLaterThanTheFirst() {
        assertTrue(RenderWatchdogPolicy.SECOND_PROBE_MS > RenderWatchdogPolicy.FIRST_PROBE_MS)
    }
}
