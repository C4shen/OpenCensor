package com.opencensor.app.domain.detector

import ai.onnxruntime.OnnxTensor
import android.content.Context
import android.graphics.Bitmap

/**
 * Lightweight ONNX Runtime runner for OpenCV Zoo's dynamic-shape YuNet model
 * (`assets/face_detection_yunet_2026may.onnx`, ~230 KB). Expects planar BGR `[0..255]` float
 * inputs and decodes multi-stride `[8, 16, 32]` outputs via [YuNetDecoder].
 */
class YuNetDetector(context: Context) : AutoCloseable {

    private val session = OnnxPlanarFaceSession(
        context = context,
        logTag = TAG,
        assetPath = ASSET_PATH,
        inputName = INPUT_NAME,
        bgrOrder = true
    )

    fun detect(
        bitmap: Bitmap,
        threshold: Float = 0.20f,
        maxInferenceDimension: Int = 640
    ): List<CenterFaceDetector.FaceDetection> = session.runOnBitmap(
        bitmap = bitmap,
        maxInferenceDimension = maxInferenceDimension,
        requestedOutputs = OUTPUT_NAMES,
        decode = { result, targetW, targetH ->
            val levels = YuNetDecoder.STRIDES.map { stride ->
                val clsTensor = result.get("cls_$stride").get() as OnnxTensor
                val objTensor = result.get("obj_$stride").get() as OnnxTensor
                val bboxTensor = result.get("bbox_$stride").get() as OnnxTensor
                YuNetDecoder.StrideTensors(
                    stride = stride,
                    clsBuf = clsTensor.floatBuffer,
                    objBuf = objTensor.floatBuffer,
                    bboxBuf = bboxTensor.floatBuffer
                )
            }
            YuNetDecoder.decode(
                strideTensors = levels,
                targetW = targetW,
                targetH = targetH,
                threshold = threshold
            )
        },
        fallback = { emptyList() }
    )

    override fun close() = session.close()

    companion object {
        private const val TAG = "YuNetDetector"
        private const val ASSET_PATH = "face_detection_yunet_2026may.onnx"
        private const val INPUT_NAME = "input"
        private val OUTPUT_NAMES = setOf(
            "cls_8", "cls_16", "cls_32",
            "obj_8", "obj_16", "obj_32",
            "bbox_8", "bbox_16", "bbox_32"
        )
    }
}
