package com.opencensor.app.domain.detector

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.scale
import com.opencensor.app.data.model.BrushPoint
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.RegionBrushMask
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import org.tensorflow.lite.Interpreter

/**
 * Lightweight single-frame interactive object segmenter powered directly by Google's
 * `magic_touch.tflite` (`~6.2 MB`, `point2mask_objects_512x512`) running on TFLite CPU XNNPACK
 * inside a tight KLT-predicted ROI crop.
 *
 * Running the `.tflite` graph directly on CPU avoids MediaPipe's Drishti OpenGL/EGL graph setup,
 * preventing native `SIGSEGV` crashes in emulators and headless background worker threads.
 */
internal class MediaPipeInteractiveSegmenterTracker(context: Context) : AutoCloseable {

    private val appContext = context.applicationContext
    private val interpreter: Interpreter
    private val closed = AtomicBoolean(false)
    private val interpreterLock = Any()

    private val argbPixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE * 4 * FLOAT_BYTES)
        .order(ByteOrder.nativeOrder())
    private val inputFloatBuffer = inputBuffer.asFloatBuffer()
    private val outputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE * FLOAT_BYTES)
        .order(ByteOrder.nativeOrder())
    private val outputFloatBuffer = outputBuffer.asFloatBuffer()
    private val promptScratch = FloatArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
    private val confidenceScratch = FloatArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)

    init {
        val modelBuffer = loadMappedModel(appContext, MODEL_ASSET_PATH)
        val options = Interpreter.Options().apply {
            setNumThreads(CPU_THREADS)
        }
        interpreter = Interpreter(modelBuffer, options)
    }

    /**
     * Crops a padded ROI around [expectedBox] from [frameBitmap], rasterizes either advected
     * [promptPolylines] or the deepest interior point from [previousMask] as channel 4, runs
     * `magic_touch.tflite`, and maps the resulting foreground mask back into a full-frame
     * [NormalizedRect] and [RegionBrushMask].
     *
     * Returns `null` if segmentation yields no valid mask or violates drift/area bounds.
     */
    fun segmentInRoi(
        frameBitmap: Bitmap,
        expectedBox: NormalizedRect,
        previousMask: RegionBrushMask?,
        frameAspectRatio: Float,
        revisionId: Long,
        promptPolylines: List<List<BrushPoint>>? = null,
        anchorForegroundArea: Float? = null
    ): Pair<NormalizedRect, RegionBrushMask>? {
        if (closed.get() || frameBitmap.isRecycled) return null
        val imgW = frameBitmap.width
        val imgH = frameBitmap.height
        if (imgW <= 8 || imgH <= 8) return null

        val roi = RegionFollowMath.computePaddedRoi(expectedBox, frameAspectRatio = frameAspectRatio)
        val cropL = (roi.left * imgW).toInt().coerceIn(0, imgW - 2)
        val cropT = (roi.top * imgH).toInt().coerceIn(0, imgH - 2)
        val cropR = (roi.right * imgW).roundToInt().coerceIn(cropL + 2, imgW)
        val cropB = (roi.bottom * imgH).roundToInt().coerceIn(cropT + 2, imgH)
        val cropW = cropR - cropL
        val cropH = cropB - cropT
        if (cropW < 8 || cropH < 8) return null

        val exactRoi = RegionFollowMath.NormalizedCropRoi(
            left = cropL.toFloat() / imgW.toFloat(),
            top = cropT.toFloat() / imgH.toFloat(),
            right = cropR.toFloat() / imgW.toFloat(),
            bottom = cropB.toFloat() / imgH.toFloat()
        )
        val fallbackPromptInRoi = RegionFollowMath.selectBestInteriorPromptInRoi(
            anchorBox = expectedBox,
            mask = previousMask,
            roi = exactRoi,
            frameAspectRatio = frameAspectRatio
        )
        if (!promptPolylines.isNullOrEmpty()) {
            RegionFollowMath.rasterizeScribblePromptInRoi(
                polylines = promptPolylines,
                fallbackCenterInRoi = fallbackPromptInRoi,
                roi = exactRoi,
                width = MODEL_INPUT_SIZE,
                height = MODEL_INPUT_SIZE,
                outPrompt = promptScratch,
                sigmaPx = SCRIBBLE_PROMPT_SIGMA_PX,
                fallbackSigmaPx = PROMPT_SIGMA_PX
            )
        } else {
            RegionFollowMath.rasterizeSinglePointPrompt(
                normX = fallbackPromptInRoi.first,
                normY = fallbackPromptInRoi.second,
                width = MODEL_INPUT_SIZE,
                height = MODEL_INPUT_SIZE,
                outPrompt = promptScratch,
                sigmaPx = PROMPT_SIGMA_PX
            )
        }

        var cropBitmap: Bitmap? = null
        var scaledBitmap: Bitmap? = null
        return try {
            cropBitmap = Bitmap.createBitmap(frameBitmap, cropL, cropT, cropW, cropH)
            val inputBitmap = if (cropW != MODEL_INPUT_SIZE || cropH != MODEL_INPUT_SIZE) {
                cropBitmap.scale(MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true).also { scaledBitmap = it }
            } else {
                cropBitmap
            }

            synchronized(interpreterLock) {
                if (closed.get()) return null
                fillInputTensor(inputBitmap, promptScratch)
                inputBuffer.rewind()
                outputBuffer.rewind()
                interpreter.run(inputBuffer, outputBuffer)

                outputFloatBuffer.rewind()
                outputFloatBuffer.get(confidenceScratch)
            }

            RegionFollowMath.maskConfidenceCropToRegionBrush(
                confidences = confidenceScratch,
                maskWidth = MODEL_INPUT_SIZE,
                maskHeight = MODEL_INPUT_SIZE,
                roi = exactRoi,
                expectedBox = expectedBox,
                frameAspectRatio = frameAspectRatio,
                revisionId = revisionId,
                threshold = SUBJECT_CONFIDENCE_THRESHOLD,
                anchorForegroundArea = anchorForegroundArea
            )
        } catch (t: Exception) {
            Log.w(TAG, "TFLite MagicTouch segmentation failed on ROI", t)
            null
        } finally {
            scaledBitmap?.let { if (it !== cropBitmap && it !== frameBitmap && !it.isRecycled) it.recycle() }
            cropBitmap?.let { if (it !== frameBitmap && !it.isRecycled) it.recycle() }
        }
    }

    private fun fillInputTensor(
        bitmap: Bitmap,
        promptMap: FloatArray
    ) {
        bitmap.getPixels(argbPixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
        inputFloatBuffer.rewind()
        val total = MODEL_INPUT_SIZE * MODEL_INPUT_SIZE
        for (pixelIdx in 0 until total) {
            val argb = argbPixels[pixelIdx]
            val r = ((argb ushr 16) and 0xFF) * INV_255
            val g = ((argb ushr 8) and 0xFF) * INV_255
            val b = (argb and 0xFF) * INV_255
            inputFloatBuffer.put(r)
            inputFloatBuffer.put(g)
            inputFloatBuffer.put(b)
            inputFloatBuffer.put(promptMap[pixelIdx])
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(interpreterLock) {
            runCatching { interpreter.close() }
                .onFailure { Log.w(TAG, "Failed to close TFLite Interpreter", it) }
        }
    }

    private companion object {
        const val TAG = "MpInteractiveSeg"
        const val MODEL_ASSET_PATH = "magic_touch.tflite"
        const val MODEL_INPUT_SIZE = 512
        const val FLOAT_BYTES = 4
        const val INV_255 = 1f / 255f
        const val PROMPT_SIGMA_PX = 10f
        const val SCRIBBLE_PROMPT_SIGMA_PX = 7.5f
        const val CPU_THREADS = 4
        const val SUBJECT_CONFIDENCE_THRESHOLD = 0.50f

        fun loadMappedModel(context: Context, assetPath: String): MappedByteBuffer {
            context.assets.openFd(assetPath).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    return fis.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        afd.startOffset,
                        afd.declaredLength
                    )
                }
            }
        }
    }
}
