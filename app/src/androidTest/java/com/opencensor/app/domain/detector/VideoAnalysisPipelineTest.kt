package com.opencensor.app.domain.detector

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.OpenCensorApplication
import com.opencensor.app.service.NoOpProcessingNotifier
import com.opencensor.app.testing.TestMediaFixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoAnalysisPipelineTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun extractMetadataAndAnalyzeVideo_landscapeMp4_completesWithoutCrash() = runBlocking {
        val uri = TestMediaFixtures.createSyntheticMp4(
            context = context,
            fileName = "test_landscape.mp4",
            width = 320,
            height = 240,
            fps = 15,
            frameCount = 18
        )
        val container = (context.applicationContext as OpenCensorApplication).container
        val manager = VideoAnalysisManager(
            context = context,
            dispatchers = container.dispatchers,
            decoderCoordinator = container.hardwareDecoderCoordinator,
            processingNotifier = NoOpProcessingNotifier
        )
        try {
            val metadata = manager.extractMetadata(uri)
            assertEquals(320, metadata.width)
            assertEquals(240, metadata.height)
            assertTrue(metadata.durationMs >= 500L)

            val reportedProgress = ArrayList<Float>()
            manager.analyzeVideo(
                videoUri = uri,
                metadata = metadata,
                sampleFrameStep = 3,
                onProgress = { progress -> reportedProgress.add(progress.progressFraction) }
            )
            assertTrue(reportedProgress.isNotEmpty())
            assertEquals(1f, reportedProgress.last(), 0.01f)
        } finally {
            manager.close()
        }
    }

    @Test
    fun extractMetadataAndAnalyzeVideo_rotatedPortraitMp4_swapsDimensionsAndCompletes() = runBlocking {
        val uri = TestMediaFixtures.createSyntheticMp4(
            context = context,
            fileName = "test_portrait_90.mp4",
            width = 480,
            height = 320,
            fps = 15,
            frameCount = 15,
            orientationHint = 90
        )
        val container = (context.applicationContext as OpenCensorApplication).container
        val manager = VideoAnalysisManager(
            context = context,
            dispatchers = container.dispatchers,
            decoderCoordinator = container.hardwareDecoderCoordinator,
            processingNotifier = NoOpProcessingNotifier
        )
        try {
            val metadata = manager.extractMetadata(uri)
            // Orientation 90 must swap width and height
            assertEquals(320, metadata.width)
            assertEquals(480, metadata.height)

            val reportedProgress = ArrayList<Float>()
            manager.analyzeVideo(
                videoUri = uri,
                metadata = metadata,
                sampleFrameStep = 3,
                onProgress = { progress -> reportedProgress.add(progress.progressFraction) }
            )
            assertEquals(1f, reportedProgress.last(), 0.01f)
        } finally {
            manager.close()
        }
    }

    @Test(expected = Throwable::class)
    fun extractMetadata_invalidUri_throwsCleanlyInsteadOfNativeAbort() {
        val container = (context.applicationContext as OpenCensorApplication).container
        val manager = VideoAnalysisManager(
            context = context,
            dispatchers = container.dispatchers,
            decoderCoordinator = container.hardwareDecoderCoordinator,
            processingNotifier = NoOpProcessingNotifier
        )
        try {
            manager.extractMetadata(Uri.parse("file:///nonexistent/missing_video.mp4"))
        } finally {
            manager.close()
        }
    }
}
