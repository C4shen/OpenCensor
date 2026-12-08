package com.opencensor.app.domain.detector

import java.nio.FloatBuffer
import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YuNetDecoderTest {

    private fun makeStride(
        stride: Int,
        targetW: Int,
        targetH: Int,
        populate: (
            cols: Int,
            rows: Int,
            cls: FloatArray,
            obj: FloatArray,
            bbox: FloatArray
        ) -> Unit = { _, _, _, _, _ -> }
    ): YuNetDecoder.StrideTensors {
        val cols = targetW / stride
        val rows = targetH / stride
        val anchors = cols * rows
        val cls = FloatArray(anchors)
        val obj = FloatArray(anchors)
        val bbox = FloatArray(anchors * 4)
        populate(cols, rows, cls, obj, bbox)
        return YuNetDecoder.StrideTensors(
            stride = stride,
            clsBuf = FloatBuffer.wrap(cls),
            objBuf = FloatBuffer.wrap(obj),
            bboxBuf = FloatBuffer.wrap(bbox)
        )
    }

    @Test
    fun decode_extractsCorrectBoxAndSqrtScoreAcrossStrides() {
        val w = 160
        val h = 160
        val stride8 = makeStride(8, w, h) { cols, _, cls, obj, bbox ->
            // Anchor (row=2, col=4) -> center base (36..?) = (c+0.5)*8 = 36, (r+0.5)*8 = 20
            // w = exp(ln(4)) * 8 = 32 -> x1=20, x2=52 (0.125 .. 0.325)
            // h = exp(ln(5)) * 8 = 40 -> y1=0, y2=40 (0.0 .. 0.25)
            val idx = 2 * cols + 4
            cls[idx] = 0.81f
            obj[idx] = 1.0f // sqrt(0.81 * 1.0) = 0.90
            bbox[idx * 4] = 0.5f
            bbox[idx * 4 + 1] = 0.5f
            bbox[idx * 4 + 2] = ln(4f)
            bbox[idx * 4 + 3] = ln(5f)
        }
        val stride16 = makeStride(16, w, h) { cols, _, cls, obj, bbox ->
            // Anchor (row=5, col=5) -> c=5, r=5 -> cx = (5+0)*16 = 80, cy = (5+0)*16 = 80
            // w = exp(0)*16 = 16 -> 72..88 (0.45..0.55)
            // h = exp(0)*16 = 16 -> 72..88 (0.45..0.55)
            val idx = 5 * cols + 5
            cls[idx] = 0.64f
            obj[idx] = 0.25f // sqrt(0.64 * 0.25) = 0.40
            bbox[idx * 4] = 0f
            bbox[idx * 4 + 1] = 0f
            bbox[idx * 4 + 2] = 0f
            bbox[idx * 4 + 3] = 0f
        }
        val stride32 = makeStride(32, w, h) { cols, _, cls, obj, _ ->
            // Below threshold: sqrt(0.2 * 0.2) = 0.20 < 0.30
            val idx = 1 * cols + 1
            cls[idx] = 0.2f
            obj[idx] = 0.2f
        }

        val detections = YuNetDecoder.decode(
            strideTensors = listOf(stride8, stride16, stride32),
            targetW = w,
            targetH = h,
            threshold = 0.30f
        )

        assertEquals(2, detections.size)
        val first = detections[0]
        assertEquals(0.90f, first.score, 1e-4f)
        assertEquals(0.125f, first.box.left, 1e-4f)
        assertEquals(0.0f, first.box.top, 1e-4f)
        assertEquals(0.325f, first.box.right, 1e-4f)
        assertEquals(0.25f, first.box.bottom, 1e-4f)

        val second = detections[1]
        assertEquals(0.40f, second.score, 1e-4f)
        assertEquals(0.45f, second.box.left, 1e-4f)
        assertEquals(0.45f, second.box.top, 1e-4f)
        assertEquals(0.55f, second.box.right, 1e-4f)
        assertEquals(0.55f, second.box.bottom, 1e-4f)
    }

    @Test
    fun decode_appliesNmsToOverlappingDetections() {
        val w = 64
        val h = 64
        val stride8 = makeStride(8, w, h) { cols, _, cls, obj, bbox ->
            val idxA = 3 * cols + 3
            cls[idxA] = 0.9f
            obj[idxA] = 0.9f
            bbox[idxA * 4 + 2] = ln(3f)
            bbox[idxA * 4 + 3] = ln(3f)

            // Same box slightly weaker at adjacent anchor
            val idxB = 3 * cols + 4
            cls[idxB] = 0.6f
            obj[idxB] = 0.6f
            bbox[idxB * 4] = -1f // shift back onto (3,3) center
            bbox[idxB * 4 + 2] = ln(3f)
            bbox[idxB * 4 + 3] = ln(3f)
        }

        val detections = YuNetDecoder.decode(
            strideTensors = listOf(stride8),
            targetW = w,
            targetH = h,
            threshold = 0.25f,
            nmsThreshold = 0.30f
        )

        assertEquals(1, detections.size)
        assertTrue(detections.single().score > 0.85f)
    }
}
