package com.opencensor.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackGlEffectBridgeTest {

    @Test
    fun resolveTrackTimestampMs_wrapsAndCalibratesAcrossMultipleLoopsAndPauseResume() {
        val bridge = PlaybackGlEffectBridge().apply {
            mediaDurationMs = 5_000L
        }

        // Loop 1: 0..5000ms
        assertEquals(0L, bridge.resolveTrackTimestampMs(0L))
        assertEquals(2_400L, bridge.resolveTrackTimestampMs(2_400_000L))
        bridge.recalibrateOffsetIfNeeded(2_400L)
        assertEquals(0L, bridge.periodOffsetMs)

        // End of Loop 1 -> auto transition to Loop 2 (MediaCodec PTS continues monotonically at 5000..10000ms)
        bridge.periodOffsetMs += bridge.mediaDurationMs
        assertEquals(20L, bridge.resolveTrackTimestampMs(5_020_000L))
        assertEquals(3_100L, bridge.resolveTrackTimestampMs(8_100_000L))
        bridge.recalibrateOffsetIfNeeded(3_100L)
        assertEquals(5_000L, bridge.periodOffsetMs)

        // Pause at 3100ms, then seek to 1200ms where underlying Media3 PTS resets OR stays in Loop 2
        bridge.recalibrateOffsetIfNeeded(1_200L) // simulated seek if PTS stayed at 6200ms -> offset 5000ms
        bridge.resolveTrackTimestampMs(1_200_000L) // if Media3 actually reset decoder PTS to 1200ms
        // Before polling recalibration, out-of-range shifted (< -50) falls back via modulo to 1200ms!
        assertEquals(1_200L, bridge.resolveTrackTimestampMs(1_200_000L))
        bridge.recalibrateOffsetIfNeeded(1_200L)
        assertEquals(0L, bridge.periodOffsetMs)
        assertEquals(1_250L, bridge.resolveTrackTimestampMs(1_250_000L))
    }
}
