package com.opencensor.app.domain.detector

import com.opencensor.app.data.model.NormalizedRect
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Pure Kotlin decoder for YuNet multi-stride outputs (`cls_{8,16,32}`, `obj_{8,16,32}`,
 * `bbox_{8,16,32}`), matching OpenCV `FaceDetectorYNImpl::postProcess` math and sharing
 * [CenterFaceDecoder.nms] for Non-Maximum Suppression.
 */
internal object YuNetDecoder {

    val STRIDES = intArrayOf(8, 16, 32)
    private const val MIN_BOX_SPAN = 0.005f
    private const val DEFAULT_NMS_THRESHOLD = 0.30f
    private const val DEFAULT_TOP_K = 5000

    data class StrideTensors(
        val stride: Int,
        val clsBuf: FloatBuffer,
        val objBuf: FloatBuffer,
        val bboxBuf: FloatBuffer
    )

    fun decode(
        strideTensors: List<StrideTensors>,
        targetW: Int,
        targetH: Int,
        threshold: Float,
        nmsThreshold: Float = DEFAULT_NMS_THRESHOLD,
        topK: Int = DEFAULT_TOP_K
    ): List<CenterFaceDetector.FaceDetection> {
        if (targetW <= 0 || targetH <= 0) return emptyList()
        val wf = targetW.toFloat()
        val hf = targetH.toFloat()
        val rawDetections = ArrayList<CenterFaceDetector.FaceDetection>()

        for (level in strideTensors) {
            val stride = level.stride
            if (stride <= 0) continue
            val cols = targetW / stride
            val rows = targetH / stride
            val anchors = rows * cols
            if (anchors <= 0) continue
            if (level.clsBuf.capacity() < anchors ||
                level.objBuf.capacity() < anchors ||
                level.bboxBuf.capacity() < anchors * 4
            ) {
                continue
            }

            val strideF = stride.toFloat()
            for (r in 0 until rows) {
                val rowBase = r * cols
                for (c in 0 until cols) {
                    val idx = rowBase + c
                    val clsScore = level.clsBuf.get(idx).coerceIn(0f, 1f)
                    val objScore = level.objBuf.get(idx).coerceIn(0f, 1f)
                    val score = sqrt(clsScore * objScore)
                    if (score < threshold) continue

                    val boxOffset = idx * 4
                    val cx = (c + level.bboxBuf.get(boxOffset)) * strideF
                    val cy = (r + level.bboxBuf.get(boxOffset + 1)) * strideF
                    val bw = exp(level.bboxBuf.get(boxOffset + 2)) * strideF
                    val bh = exp(level.bboxBuf.get(boxOffset + 3)) * strideF

                    val x1 = (cx - bw * 0.5f).coerceIn(0f, wf)
                    val y1 = (cy - bh * 0.5f).coerceIn(0f, hf)
                    val x2 = (cx + bw * 0.5f).coerceIn(0f, wf)
                    val y2 = (cy + bh * 0.5f).coerceIn(0f, hf)

                    val normBox = NormalizedRect(
                        left = (x1 / wf).coerceIn(0f, 1f),
                        top = (y1 / hf).coerceIn(0f, 1f),
                        right = (x2 / wf).coerceIn(0f, 1f),
                        bottom = (y2 / hf).coerceIn(0f, 1f)
                    )
                    if (normBox.width > MIN_BOX_SPAN && normBox.height > MIN_BOX_SPAN) {
                        rawDetections.add(CenterFaceDetector.FaceDetection(normBox, score))
                    }
                }
            }
        }

        if (rawDetections.isEmpty()) return emptyList()
        val kept = CenterFaceDecoder.nms(rawDetections, nmsThreshold)
        return if (kept.size > topK) kept.take(topK) else kept
    }
}
