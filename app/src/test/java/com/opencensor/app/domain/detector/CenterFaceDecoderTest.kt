package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.NormalizedRect
import java.nio.FloatBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class CenterFaceDecoderTest {

    @Test
    fun decode_extractsSinglePeakWithScaleAndOffset() {
        val featH = 4
        val featW = 4
        val planeSize = featH * featW
        val targetW = 160f
        val targetH = 160f

        val heatmap = FloatBuffer.allocate(planeSize).apply {
            put(1 * featW + 2, 0.95f) // r=1, c=2
        }
        val desiredSizePx = 32f
        val logScale = ln(desiredSizePx / 4f)
        val scale = FloatBuffer.allocate(planeSize * 2).apply {
            put(1 * featW + 2, logScale)
            put(planeSize + 1 * featW + 2, logScale)
        }
        val offset = FloatBuffer.allocate(planeSize * 2)

        val decoded = CenterFaceDecoder.decode(
            heatmapBuf = heatmap,
            scaleBuf = scale,
            offsetBuf = offset,
            featH = featH,
            featW = featW,
            targetW = targetW,
            targetH = targetH,
            threshold = 0.5f
        )

        assertEquals(1, decoded.size)
        val det = decoded.first()
        assertEquals(0.95f, det.score, 1e-4f)
        // center: (2.5 * 4 = 10, 1.5 * 4 = 6), size 32 -> x1=max(0, 10-16)=0, y1=max(0, 6-16)=0, x2=32, y2=32
        assertEquals(0f, det.box.left, 1e-4f)
        assertEquals(32f / targetW, det.box.right, 1e-4f)
    }

    @Test
    fun nms_suppressesOverlappingLowerScoringBoxesWhileKeepingSeparateFaces() {
        val highFace = CenterFaceDetector.FaceDetection(NormalizedRect(0.10f, 0.10f, 0.30f, 0.30f), 0.95f)
        val dupFace = CenterFaceDetector.FaceDetection(NormalizedRect(0.11f, 0.11f, 0.31f, 0.31f), 0.80f)
        val otherFace = CenterFaceDetector.FaceDetection(NormalizedRect(0.60f, 0.60f, 0.80f, 0.80f), 0.70f)

        val kept = CenterFaceDecoder.nms(listOf(dupFace, otherFace, highFace), nmsThreshold = 0.30f)
        assertEquals(2, kept.size)
        assertTrue(kept.any { it.score == 0.95f })
        assertTrue(kept.any { it.score == 0.70f })
    }
}
