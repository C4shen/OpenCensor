package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.NormalizedRect
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin decoder and Non-Maximum Suppression implementation for CenterFace heatmap, scale,
 * and offset tensors. Isolated from ONNX Runtime / Android APIs so decoding and NMS are JVM-testable.
 */
internal object CenterFaceDecoder {

    private const val STRIDE = 4f
    private const val MIN_BOX_SPAN = 0.005f
    private const val DEFAULT_NMS_THRESHOLD = 0.30f

    fun decode(
        heatmapBuf: FloatBuffer,
        scaleBuf: FloatBuffer,
        offsetBuf: FloatBuffer,
        featH: Int,
        featW: Int,
        targetW: Float,
        targetH: Float,
        threshold: Float,
        nmsThreshold: Float = DEFAULT_NMS_THRESHOLD
    ): List<CenterFaceDetector.FaceDetection> {
        if (featH <= 0 || featW <= 0 || targetW <= 0f || targetH <= 0f) return emptyList()
        val planeSize = featH * featW
        val rawDetections = ArrayList<CenterFaceDetector.FaceDetection>()

        for (r in 0 until featH) {
            val rowOffset = r * featW
            for (c in 0 until featW) {
                val idx = rowOffset + c
                val score = heatmapBuf.get(idx)
                if (score <= threshold) continue

                val s0 = exp(scaleBuf.get(idx)) * STRIDE
                val s1 = exp(scaleBuf.get(planeSize + idx)) * STRIDE
                val o0 = offsetBuf.get(idx)
                val o1 = offsetBuf.get(planeSize + idx)

                var x1 = max(0f, (c + o1 + 0.5f) * STRIDE - s1 * 0.5f)
                var y1 = max(0f, (r + o0 + 0.5f) * STRIDE - s0 * 0.5f)
                x1 = min(x1, targetW)
                y1 = min(y1, targetH)
                val x2 = min(x1 + s1, targetW)
                val y2 = min(y1 + s0, targetH)

                val normBox = NormalizedRect(
                    left = (x1 / targetW).coerceIn(0f, 1f),
                    top = (y1 / targetH).coerceIn(0f, 1f),
                    right = (x2 / targetW).coerceIn(0f, 1f),
                    bottom = (y2 / targetH).coerceIn(0f, 1f)
                )
                if (normBox.width > MIN_BOX_SPAN && normBox.height > MIN_BOX_SPAN) {
                    rawDetections.add(CenterFaceDetector.FaceDetection(normBox, score))
                }
            }
        }

        if (rawDetections.isEmpty()) return emptyList()
        return nms(rawDetections, nmsThreshold)
    }

    fun nms(
        detections: List<CenterFaceDetector.FaceDetection>,
        nmsThreshold: Float = DEFAULT_NMS_THRESHOLD
    ): List<CenterFaceDetector.FaceDetection> {
        val sorted = detections.sortedByDescending { it.score }
        val suppressed = BooleanArray(sorted.size)
        val kept = ArrayList<CenterFaceDetector.FaceDetection>()

        for (i in sorted.indices) {
            if (suppressed[i]) continue
            val current = sorted[i]
            kept.add(current)

            for (j in (i + 1) until sorted.size) {
                if (!suppressed[j] && current.box.iou(sorted[j].box) >= nmsThreshold) {
                    suppressed[j] = true
                }
            }
        }
        return kept
    }
}
