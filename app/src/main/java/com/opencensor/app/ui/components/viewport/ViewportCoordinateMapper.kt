package com.opencensor.app.ui.components.viewport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.geometry.ViewportHitTester

/**
 * Fits a video frame of aspect ratio [videoAspect] cleanly inside `(containerW, containerH)` without
 * overflowing either dimension for both portrait and landscape ratios.
 */
internal fun fitVideoDimensions(
    containerW: Dp,
    containerH: Dp,
    videoAspect: Float
): Pair<Dp, Dp> {
    val safeAspect = videoAspect.coerceAtLeast(0.05f)
    return if (containerW / safeAspect <= containerH) {
        containerW to (containerW / safeAspect)
    } else {
        (containerH * safeAspect) to containerH
    }
}

/**
 * Resolves both the interpolated [PersonFrameDetection] (including any [RegionBrushMask]) and
 * canonical overlay/hit-test box for [this] track at [timestampMs].
 */
internal fun PersonTrack.resolveViewportDetectionAndBoxAt(
    timestampMs: Long,
    applyCensorEffects: Boolean
): Pair<PersonFrameDetection, NormalizedRect>? =
    ViewportHitTester.resolveTrackDetectionAndBox(this, timestampMs, applyCensorEffects)

internal class ViewportCoordinateMapper(
    private val viewportWidthPx: Float,
    private val viewportHeightPx: Float,
    private val frameWidthPx: Float,
    private val frameHeightPx: Float
) {
    fun toNormalizedFramePos(
        pos: Offset,
        zoomScale: Float,
        panOffset: Offset
    ): Offset {
        val cx = viewportWidthPx * 0.5f
        val cy = viewportHeightPx * 0.5f
        val localFromCenter = pos - Offset(cx, cy) - panOffset
        val unzoomedFromCenter = localFromCenter / zoomScale
        val localX = unzoomedFromCenter.x + frameWidthPx * 0.5f
        val localY = unzoomedFromCenter.y + frameHeightPx * 0.5f
        return Offset(localX / frameWidthPx, localY / frameHeightPx)
    }
}

internal fun findHitPersonTrack(
    personTracks: List<PersonTrack>,
    normX: Float,
    normY: Float,
    currentPositionMs: Long,
    applyCensorEffects: Boolean,
    hitPaddingNormX: Float = 0f,
    hitPaddingNormY: Float = 0f,
    frameAspect: Float = 1f
): PersonTrack? = ViewportHitTester.findHitTrack(
    personTracks = personTracks,
    normX = normX,
    normY = normY,
    currentPositionMs = currentPositionMs,
    applyCensorEffects = applyCensorEffects,
    hitPaddingNormX = hitPaddingNormX,
    hitPaddingNormY = hitPaddingNormY,
    frameAspect = frameAspect
)
