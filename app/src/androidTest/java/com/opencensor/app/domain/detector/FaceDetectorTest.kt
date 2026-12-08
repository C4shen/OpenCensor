package com.opencensor.app.domain.detector

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.data.model.FaceDetectionModel
import com.opencensor.app.testing.TestMediaFixtures
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FaceDetectorTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun centerFaceDetector_runsAcrossVariousAspectRatiosAndOddSizesWithoutJniCrash() {
        val detector = CenterFaceDetector(context)
        try {
            val sizes = listOf(
                320 to 240,
                480 to 640,
                333 to 222,
                640 to 360
            )
            for ((w, h) in sizes) {
                val bmp = TestMediaFixtures.createSyntheticBitmap(w, h)
                try {
                    val faces = detector.detect(bmp, threshold = 0.20f)
                    for (face in faces) {
                        assertTrue(face.box.left in 0f..1f)
                        assertTrue(face.box.top in 0f..1f)
                        assertTrue(face.box.right in 0f..1f)
                        assertTrue(face.box.bottom in 0f..1f)
                        assertTrue(face.score in 0f..1f)
                    }
                } finally {
                    bmp.recycle()
                }
            }
        } finally {
            detector.close()
        }
    }

    @Test
    fun yunetDetector_runsAcrossVariousAspectRatiosAndOddSizesWithoutJniCrash() {
        val detector = YuNetDetector(context)
        try {
            val sizes = listOf(
                320 to 240,
                480 to 640,
                333 to 222,
                640 to 360
            )
            for ((w, h) in sizes) {
                val bmp = TestMediaFixtures.createSyntheticBitmap(w, h)
                try {
                    val faces = detector.detect(bmp, threshold = 0.20f)
                    for (face in faces) {
                        assertTrue(face.box.left in 0f..1f)
                        assertTrue(face.box.top in 0f..1f)
                        assertTrue(face.box.right in 0f..1f)
                        assertTrue(face.box.bottom in 0f..1f)
                        assertTrue(face.score in 0f..1f)
                    }
                } finally {
                    bmp.recycle()
                }
            }
        } finally {
            detector.close()
        }
    }

    @Test
    fun onnxPersonDetector_runsMultipleSequentialFramesAndModelsCleanly() = runTest {
        val detector = OnnxPersonDetector(context)
        try {
            val bmp = TestMediaFixtures.createSyntheticBitmap(320, 240)
            try {
                for (i in 0 until 2) {
                    for (model in FaceDetectionModel.entries) {
                        val detections = detector.detectFrame(
                            bitmap = bmp,
                            timestampMs = i * 200L,
                            faceModel = model
                        )
                        for (det in detections) {
                            assertTrue(det.bounds.width > 0f)
                        }
                    }
                }
            } finally {
                bmp.recycle()
            }
        } finally {
            detector.close()
        }
    }
}
