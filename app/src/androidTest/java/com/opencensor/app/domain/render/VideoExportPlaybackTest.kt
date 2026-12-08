package com.opencensor.app.domain.render

import android.app.Application
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opencensor.app.OpenCensorApplication
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.NormalizedRect
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.testing.TestMediaFixtures
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoExportPlaybackTest {

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    private fun dummyTracks(): List<PersonTrack> = listOf(
        PersonTrack(
            personId = 1,
            label = "Person 1",
            detections = listOf(
                PersonFrameDetection(
                    timestampMs = 0L,
                    bounds = NormalizedRect(0.3f, 0.25f, 0.65f, 0.55f),
                    confidence = 0.95f
                ),
                PersonFrameDetection(
                    timestampMs = 1500L,
                    bounds = NormalizedRect(0.35f, 0.25f, 0.7f, 0.55f),
                    confidence = 0.95f
                )
            ),
            config = CensorConfig(isCensored = true, censorType = CensorType.BLUR)
        )
    )

    private fun hasHevcEncoder(): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        .codecInfos
        .any { info -> info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) } }

    private fun assertPlayableWithAndroidMediaPlayer(label: String, pathOrUri: Any) {
        val player = MediaPlayer()
        var playerError: String? = null
        val completedLatch = CountDownLatch(1)
        try {
            player.setOnErrorListener { _, what, extra ->
                playerError = "MediaPlayer error what=$what extra=$extra"
                completedLatch.countDown()
                true
            }
            player.setOnCompletionListener {
                completedLatch.countDown()
            }
            when (pathOrUri) {
                is String -> player.setDataSource(pathOrUri)
                is Uri -> player.setDataSource(app, pathOrUri)
                else -> error("Unsupported data source")
            }
            player.prepare()
            Log.i("VideoExportPlaybackTest", "[$label] MediaPlayer prepared: dur=${player.duration}ms ${player.videoWidth}x${player.videoHeight} err=$playerError")
            assertEquals("[$label] MediaPlayer error: $playerError", null, playerError)
            assertTrue("[$label] Duration should be > 0", player.duration > 0)
            assertTrue("[$label] Video width should be > 0", player.videoWidth > 0)
            assertTrue("[$label] Video height should be > 0", player.videoHeight > 0)

            player.start()
            val finished = completedLatch.await(15, TimeUnit.SECONDS)
            assertTrue("[$label] MediaPlayer did not finish playback within timeout", finished)
            assertEquals("[$label] MediaPlayer playback error: $playerError", null, playerError)

            val extractor = MediaExtractor()
            try {
                when (pathOrUri) {
                    is String -> extractor.setDataSource(pathOrUri)
                    is Uri -> extractor.setDataSource(app, pathOrUri, null)
                }
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    Log.i("VideoExportPlaybackTest", "[$label] Track $i: $fmt")
                }
            } finally {
                extractor.release()
            }
        } finally {
            runCatching { player.release() }
        }
    }

    @Test
    fun exportWithAudioH264AndH265_arePlayableByAndroidMediaPlayer(): Unit = runBlocking {
        val container = (app.applicationContext as OpenCensorApplication).container
        val manager = VideoExportManager(
            context = app,
            dispatchers = container.dispatchers,
            decoderCoordinator = container.hardwareDecoderCoordinator,
            processingNotifier = com.opencensor.app.service.NoOpProcessingNotifier
        )
        val audioVideoUri = TestMediaFixtures.createSyntheticMp4WithAudio(
            context = app,
            fileName = "src_with_audio.mp4",
            width = 1280,
            height = 720
        )

        // 1. Default H.264 + Audio
        val h264Out = manager.exportVideo(
            sourceUri = audioVideoUri,
            tracks = dummyTracks(),
            keepAudio = true,
            options = ExportOptions().applyPreset(ExportQualityPreset.HIGH, isImage = false),
            sourceWidth = 1280,
            sourceHeight = 720,
            onProgress = {}
        )
        assertPlayableWithAndroidMediaPlayer("H264+Audio", h264Out.file.absolutePath)
        h264Out.destinationUri?.let { assertPlayableWithAndroidMediaPlayer("H264+Audio MediaStore", it) }

        // 2. Portrait odd-aspect scaled down to 720p short side (720x1080)
        val portraitUri = TestMediaFixtures.createSyntheticMp4WithAudio(
            context = app,
            fileName = "src_portrait_audio.mp4",
            width = 1080,
            height = 1620
        )
        val portraitScaledOut = manager.exportVideo(
            sourceUri = portraitUri,
            tracks = dummyTracks(),
            keepAudio = true,
            options = ExportOptions().applyPreset(ExportQualityPreset.COMPACT, isImage = false),
            sourceWidth = 1080,
            sourceHeight = 1620,
            onProgress = {}
        )
        assertPlayableWithAndroidMediaPlayer("PortraitScaled720p+Audio", portraitScaledOut.file.absolutePath)

        // 3. H.265 + Audio when hardware/codec HEVC encoding is supported by device
        if (hasHevcEncoder()) {
            val h265Out = manager.exportVideo(
                sourceUri = audioVideoUri,
                tracks = dummyTracks(),
                keepAudio = true,
                options = ExportOptions(
                    videoMimeType = MimeTypes.VIDEO_H265,
                    videoBitrateBps = 8_000_000,
                    videoResolutionCap = ExportVideoResolutionCap.ORIGINAL
                ),
                sourceWidth = 1280,
                sourceHeight = 720,
                onProgress = {}
            )
            assertPlayableWithAndroidMediaPlayer("H265+Audio", h265Out.file.absolutePath)
        } else {
            Log.i("VideoExportPlaybackTest", "Skipping H.265 export verification: no HEVC encoder available on device")
        }
    }
}
