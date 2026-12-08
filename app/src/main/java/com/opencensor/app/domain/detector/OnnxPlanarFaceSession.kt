package com.opencensor.app.domain.detector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.scale
import com.opencensor.app.domain.media.BitmapDecoderUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared thread-safe ONNX Runtime NCHW planar `[1, 3, H, W]` image session for 32-aligned
 * neural face detectors ([CenterFaceDetector], [YuNetDetector]), reusing pixel and native tensor
 * buffers across video frames to prevent GC churn.
 */
internal class OnnxPlanarFaceSession(
    context: Context,
    private val logTag: String,
    assetPath: String,
    private val inputName: String,
    private val bgrOrder: Boolean
) : AutoCloseable {

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val ortSession: OrtSession
    private val closed = AtomicBoolean(false)
    private val bufferLock = Any()

    private var cachedPixels: IntArray = IntArray(0)
    private var cachedFloatBuffer: FloatBuffer = FloatBuffer.allocate(0)

    init {
        val modelBytes = context.applicationContext.assets.open(assetPath).use { it.readBytes() }
        ortSession = OrtSession.SessionOptions().use { sessionOptions ->
            sessionOptions.setIntraOpNumThreads(4)
            sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Dynamic [1, 3, H, W] shapes are unstable across vendor NNAPI drivers on real
            // devices (causing silent failures or native driver aborts), so keep CPU execution.
            ortEnv.createSession(modelBytes, sessionOptions)
        }
    }

    inline fun <T> runOnBitmap(
        bitmap: Bitmap,
        maxInferenceDimension: Int,
        requestedOutputs: Set<String>? = null,
        decode: (result: OrtSession.Result, targetW: Int, targetH: Int) -> T,
        fallback: () -> T
    ): T {
        if (closed.get() || bitmap.isRecycled) return fallback()
        val origW = bitmap.width
        val origH = bitmap.height
        if (origW <= 0 || origH <= 0) return fallback()

        val (targetW, targetH) = BitmapDecoderUtils.alignDimensions32(
            width = origW,
            height = origH,
            maxDimension = maxInferenceDimension
        )
        val scaledBitmap = if (targetW == origW && targetH == origH) {
            bitmap
        } else {
            bitmap.scale(targetW, targetH, true)
        }

        val numPixels = targetW * targetH
        try {
            synchronized(bufferLock) {
                if (closed.get()) {
                    return fallback()
                }
                if (cachedPixels.size < numPixels) {
                    cachedPixels = IntArray(numPixels)
                }
                val pixels = cachedPixels
                scaledBitmap.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
                if (scaledBitmap !== bitmap && !scaledBitmap.isRecycled) {
                    scaledBitmap.recycle()
                }

                val requiredFloats = 3 * numPixels
                if (cachedFloatBuffer.capacity() < requiredFloats) {
                    cachedFloatBuffer = ByteBuffer
                        .allocateDirect(requiredFloats * 4)
                        .order(ByteOrder.nativeOrder())
                        .asFloatBuffer()
                }
                val floatBuffer = cachedFloatBuffer
                floatBuffer.clear()
                floatBuffer.limit(requiredFloats)
                packPlanar(pixels = pixels, numPixels = numPixels, outBuffer = floatBuffer)
                floatBuffer.rewind()

                val inputShape = longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong())
                OnnxTensor.createTensor(ortEnv, floatBuffer, inputShape).use { inputTensor ->
                    val result = if (requestedOutputs != null) {
                        ortSession.run(mapOf(inputName to inputTensor), requestedOutputs)
                    } else {
                        ortSession.run(mapOf(inputName to inputTensor))
                    }
                    result.use { res ->
                        return decode(res, targetW, targetH)
                    }
                }
            }
        } finally {
            if (scaledBitmap !== bitmap && !scaledBitmap.isRecycled) {
                scaledBitmap.recycle()
            }
        }
    }

    private fun packPlanar(pixels: IntArray, numPixels: Int, outBuffer: FloatBuffer) {
        val plane2Offset = 2 * numPixels
        if (bgrOrder) {
            for (i in 0 until numPixels) {
                val c = pixels[i]
                outBuffer.put(i, (c and 0xFF).toFloat())
                outBuffer.put(numPixels + i, ((c shr 8) and 0xFF).toFloat())
                outBuffer.put(plane2Offset + i, ((c shr 16) and 0xFF).toFloat())
            }
        } else {
            for (i in 0 until numPixels) {
                val c = pixels[i]
                outBuffer.put(i, ((c shr 16) and 0xFF).toFloat())
                outBuffer.put(numPixels + i, ((c shr 8) and 0xFF).toFloat())
                outBuffer.put(plane2Offset + i, (c and 0xFF).toFloat())
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(bufferLock) {
            runCatching { ortSession.close() }
                .onFailure { Log.w(logTag, "Failed to close OrtSession", it) }
        }
    }
}
