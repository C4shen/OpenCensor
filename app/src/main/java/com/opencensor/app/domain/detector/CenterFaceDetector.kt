package com.opencensor.app.domain.detector

import ai.onnxruntime.OnnxTensor
import android.content.Context
import android.graphics.Bitmap
import com.opencensor.app.data.model.NormalizedRect

/**
 * Native Kotlin + ONNX Runtime port of `CenterFace` from `centerface.py`.
 *
 * Uses the bundled `assets/centerface.onnx` model to detect faces across scales
 * (including small background/crowd faces) and outputs normalized bounding boxes.
 */
class CenterFaceDetector(context: Context) : AutoCloseable {

    data class FaceDetection(
        val box: NormalizedRect,
        val score: Float
    )

    private val session = OnnxPlanarFaceSession(
        context = context,
        logTag = TAG,
        assetPath = ASSET_PATH,
        inputName = INPUT_NAME,
        bgrOrder = false
    )

    /**
     * Runs CenterFace inference on [bitmap].
     */
    fun detect(
        bitmap: Bitmap,
        threshold: Float = 0.20f,
        maxInferenceDimension: Int = 640
    ): List<FaceDetection> = session.runOnBitmap(
        bitmap = bitmap,
        maxInferenceDimension = maxInferenceDimension,
        requestedOutputs = OUTPUT_NAMES,
        decode = { result, targetW, targetH ->
            val heatmapTensor = result.get(OUTPUT_HEATMAP).get() as OnnxTensor
            val scaleTensor = result.get(OUTPUT_SCALE).get() as OnnxTensor
            val offsetTensor = result.get(OUTPUT_OFFSET).get() as OnnxTensor

            CenterFaceDecoder.decode(
                heatmapBuf = heatmapTensor.floatBuffer,
                scaleBuf = scaleTensor.floatBuffer,
                offsetBuf = offsetTensor.floatBuffer,
                featH = targetH / 4,
                featW = targetW / 4,
                targetW = targetW.toFloat(),
                targetH = targetH.toFloat(),
                threshold = threshold
            )
        },
        fallback = { emptyList() }
    )

    override fun close() = session.close()

    companion object {
        private const val TAG = "CenterFaceDetector"
        private const val ASSET_PATH = "centerface.onnx"
        private const val INPUT_NAME = "input.1"
        private const val OUTPUT_HEATMAP = "537"
        private const val OUTPUT_SCALE = "538"
        private const val OUTPUT_OFFSET = "539"
        private val OUTPUT_NAMES = setOf(OUTPUT_HEATMAP, OUTPUT_SCALE, OUTPUT_OFFSET)
    }
}
