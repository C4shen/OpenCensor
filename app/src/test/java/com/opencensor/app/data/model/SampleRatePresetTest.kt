package com.opencensor.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SampleRatePresetTest {

    @Test
    fun resolveFrameStep_resolvesExactStridesAcrossFrameRates() {
        assertEquals(1, SampleRatePreset.MAX.resolveFrameStep(30f, customFrameStep = 3))
        assertEquals(4, SampleRatePreset.MEDIUM.resolveFrameStep(30f, customFrameStep = 3))
        assertEquals(10, SampleRatePreset.LOW.resolveFrameStep(30f, customFrameStep = 3))

        assertEquals(1, SampleRatePreset.MAX.resolveFrameStep(60f, customFrameStep = 5))
        assertEquals(4, SampleRatePreset.MEDIUM.resolveFrameStep(60f, customFrameStep = 5))
        assertEquals(10, SampleRatePreset.LOW.resolveFrameStep(60f, customFrameStep = 5))

        // Low framerate clips clamp gracefully to valid frame steps within 1..maxStep
        assertEquals(4, SampleRatePreset.MEDIUM.resolveFrameStep(8f, customFrameStep = 3))
        assertEquals(8, SampleRatePreset.LOW.resolveFrameStep(8f, customFrameStep = 3))
        assertEquals(3, SampleRatePreset.CUSTOM.resolveFrameStep(30f, customFrameStep = 3))
    }

    @Test
    fun presetForFrameStep_matchesExactPresetsAndCustomOtherwise() {
        assertEquals(SampleRatePreset.MAX, SampleRatePreset.presetForFrameStep(1, 30f))
        assertEquals(SampleRatePreset.MEDIUM, SampleRatePreset.presetForFrameStep(4, 30f))
        assertEquals(SampleRatePreset.LOW, SampleRatePreset.presetForFrameStep(10, 30f))
        assertEquals(SampleRatePreset.CUSTOM, SampleRatePreset.presetForFrameStep(3, 30f))
    }

    @Test
    fun intervalMsForFrameStep_producesEvenFrameAlignedSpacing() {
        assertEquals(33L, SampleRatePreset.intervalMsForFrameStep(frameStep = 1, videoFrameRate = 30f))
        assertEquals(100L, SampleRatePreset.intervalMsForFrameStep(frameStep = 3, videoFrameRate = 30f))
        assertEquals(133L, SampleRatePreset.intervalMsForFrameStep(frameStep = 4, videoFrameRate = 30f))
        assertEquals(333L, SampleRatePreset.intervalMsForFrameStep(frameStep = 10, videoFrameRate = 30f))
        assertEquals(50L, SampleRatePreset.intervalMsForFrameStep(frameStep = 3, videoFrameRate = 60f))
    }
}
