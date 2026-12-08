package com.opencensor.app.domain.detector

import android.content.Context
import android.graphics.Bitmap
import com.opencensor.app.core.DefaultDispatcherProvider
import com.opencensor.app.core.DispatcherProvider
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.data.model.PersonFrameDetection
import kotlinx.coroutines.withContext

/**
 * Contract for per-frame face detection, allowing deterministic fakes in tests.
 */
interface FramePersonDetector : AutoCloseable {
    suspend fun detectFrame(
        bitmap: Bitmap,
        timestampMs: Long,
        threshold: Float = OnnxPersonDetector.MIN_ANALYSIS_THRESHOLD,
        faceModel: FaceDetectionModel = FaceDetectionModel.CENTER_FACE
    ): List<PersonFrameDetection>
}

/**
 * Dispatches on-device face detection using ONNX Runtime ([CenterFaceDetector] or [YuNetDetector]).
 */
class OnnxPersonDetector(
    context: Context,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider
) : FramePersonDetector {

    private val appContext = context.applicationContext
    private val centerFaceLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) { CenterFaceDetector(appContext) }
    private val yuNetLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) { YuNetDetector(appContext) }

    override suspend fun detectFrame(
        bitmap: Bitmap,
        timestampMs: Long,
        threshold: Float,
        faceModel: FaceDetectionModel
    ): List<PersonFrameDetection> {
        if (bitmap.width <= 0 || bitmap.height <= 0) return emptyList()

        val faces = withContext(dispatchers.default) {
            when (faceModel) {
                FaceDetectionModel.CENTER_FACE -> centerFaceLazy.value.detect(bitmap, threshold = threshold)
                FaceDetectionModel.YUNET -> yuNetLazy.value.detect(bitmap, threshold = threshold)
            }
        }
        return faces.map { face ->
            PersonFrameDetection(
                timestampMs = timestampMs,
                bounds = face.box,
                confidence = face.score
            )
        }
    }

    override fun close() {
        if (centerFaceLazy.isInitialized()) centerFaceLazy.value.close()
        if (yuNetLazy.isInitialized()) yuNetLazy.value.close()
    }

    companion object {
        const val MIN_ANALYSIS_THRESHOLD = 0.17f
    }
}
