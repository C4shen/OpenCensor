package com.opencensor.app.service

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoProcessingForegroundServiceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun waitForServiceState(expectedActive: Boolean, timeoutMs: Long = 6_000L): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (VideoProcessingForegroundService.isServiceActive() == expectedActive) return true
            SystemClock.sleep(50)
        }
        return VideoProcessingForegroundService.isServiceActive() == expectedActive
    }

    @Test
    fun startUpdateAndStop_transitionsServiceActiveStateAndStopsCleanly() {
        VideoProcessingForegroundService.startOrUpdate(
            context = context,
            progressPercent = 10,
            mode = VideoProcessingForegroundService.ProcessingMode.ANALYSIS
        )
        assertTrue(
            "Foreground service did not become active after startOrUpdate",
            waitForServiceState(expectedActive = true)
        )

        VideoProcessingForegroundService.startOrUpdate(
            context = context,
            progressPercent = 85,
            mode = VideoProcessingForegroundService.ProcessingMode.EXPORT
        )
        assertTrue(VideoProcessingForegroundService.isServiceActive())

        VideoProcessingForegroundService.stop(context)
        assertTrue(
            "Foreground service did not become inactive after stop",
            waitForServiceState(expectedActive = false)
        )
    }

    @Test
    fun rapidStartThenImmediateStop_doesNotCrashOrRemainActive() {
        VideoProcessingForegroundService.startOrUpdate(
            context = context,
            progressPercent = 0,
            mode = VideoProcessingForegroundService.ProcessingMode.ANALYSIS
        )
        VideoProcessingForegroundService.stop(context)
        // Wait longer than Android's FGS start window (~5s) to prove no delayed crash occurs.
        SystemClock.sleep(5_500)
        assertFalse(VideoProcessingForegroundService.isServiceActive())
    }
}
