package com.opencensor.app.domain.media

import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubTimelinePlannerTest {

    @Test
    fun buildUncachedSyncTargets_ordersAnchorThenForwardThenEarlier() {
        val targets = ScrubTimelinePlanner.buildUncachedSyncTargets(
            durationMs = 30_000L,
            anchorMs = 12_000L,
            intervalMs = 10_000L,
            toleranceMs = 1_000L,
            hasNear = { target, _ -> target == 0L }
        )
        assertEquals(12_000L, targets.first())
        assertTrue(20_000L in targets)
        assertTrue(10_000L in targets)
        assertTrue(0L !in targets)
    }

    @Test
    fun stepComputations_stayWithinConfiguredBounds() {
        // 15_000 / 500 = 30 -> 15_000 / (30 - 1) = 517ms
        assertEquals(517L, computeThumbnailStepMs(15_000L))
        assertTrue(computeCoarseStepMs(120_000L) >= 10_000L)
        assertTrue(computeMediumStepMs(120_000L) >= 5_000L)
        assertEquals(0, bucketIndexForTimestamp(-100L, 1_000L, 10))
        assertEquals(10, bucketIndexForTimestamp(50_000L, 1_000L, 10))
        assertEquals(3, bucketIndexForTimestamp(3_400L, 1_000L, 10))
    }

    @Test
    fun emptyMissingRuns_whenStartGreaterThanEnd() {
        val runs = ScrubTimelinePlanner.findMissingFineBucketRuns(
            bucketMap = TreeMap(),
            startBucket = 5,
            endBucket = 3,
            lastValidBucket = 10
        )
        assertTrue(runs.isEmpty())
    }
}
