package com.opencensor.app.domain.detector

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.core.graphics.createBitmap
import com.opencensor.app.domain.gl.OffscreenGlFrameReader
import com.opencensor.app.domain.media.findVideoTrackIndex
import com.opencensor.app.domain.media.setUriDataSource
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Hardware-accelerated sequential video frame extractor using [MediaExtractor], [MediaCodec],
 * and an offscreen OpenGL ES 2.0 [OffscreenGlFrameReader].
 */
class SequentialVideoFrameExtractor(context: Context) {

    private val appContext = context.applicationContext

    /**
     * Reusable hardware decode pipeline ([MediaExtractor] + [MediaCodec] + [OffscreenGlFrameReader])
     * allowing callers such as backward chunked tracking to decode multiple disconnected windows
     * with [codec.flush()] instead of recreating EGL/MediaCodec instances per chunk.
     */
    internal inner class DecoderSession(
        videoUri: Uri,
        extractWidth: Int,
        extractHeight: Int
    ) : AutoCloseable {
        private val extractor = MediaExtractor()
        private var codec: MediaCodec? = null
        private var glHelper: OffscreenGlFrameReader? = null
        private val format: MediaFormat
        private val reusableBitmap = createBitmap(extractWidth, extractHeight, Bitmap.Config.ARGB_8888)
        private val probedLastFramePtsUs: Long

        init {
            try {
                extractor.setUriDataSource(appContext, videoUri)
                val videoTrackIndex = extractor.findVideoTrackIndex()
                require(videoTrackIndex >= 0) { "No video track found in $videoUri" }

                extractor.selectTrack(videoTrackIndex)
                format = extractor.getTrackFormat(videoTrackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME)
                    ?: throw IllegalStateException("Video track missing MIME type")

                val helper = OffscreenGlFrameReader(extractWidth, extractHeight)
                glHelper = helper
                val decoder = MediaCodec.createDecoderByType(mime)
                codec = decoder
                decoder.configure(format, helper.surface, null, 0)
                decoder.start()
                probedLastFramePtsUs = findLastFramePtsUs(extractor, format)
            } catch (t: Throwable) {
                close()
                throw t
            }
        }

        suspend fun decodeRange(
            sampleIntervalUs: Long,
            sampleEveryFrame: Boolean = false,
            sampleFrameStep: Int = 0,
            startTimeUs: Long = 0L,
            endTimeUs: Long = Long.MAX_VALUE,
            coroutineContext: CoroutineContext? = null,
            onFrame: suspend (bitmap: Bitmap, timestampMs: Long, isLastFrame: Boolean) -> Unit
        ) {
            val activeCodec = codec ?: return
            val activeGl = glHelper ?: return
            val activeContext = coroutineContext ?: currentCoroutineContext()

            activeCodec.flush()
            extractor.seekTo(startTimeUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val intervalUs = sampleIntervalUs.coerceAtLeast(1_000L)
            var nextSampleTimeUs = startTimeUs.coerceAtLeast(0L)
            var decodedFrameIndex = 0
            var maxQueuedPtsUs = if (endTimeUs == Long.MAX_VALUE) probedLastFramePtsUs else -1L
            var lastFrameSampled = false
            var idleIterations = 0

            while (!outputDone && idleIterations < MAX_IDLE_DECODER_LOOPS) {
                activeContext.ensureActive()

                if (!inputDone) {
                    val fedPtsUs = feedNextSample(
                        extractor = extractor,
                        codec = activeCodec,
                        endOfStreamCutoffUs = if (endTimeUs < Long.MAX_VALUE) endTimeUs + 500_000L else Long.MAX_VALUE
                    )
                    when {
                        fedPtsUs == FED_EOS -> inputDone = true
                        fedPtsUs >= 0L -> {
                            if (fedPtsUs > maxQueuedPtsUs) maxQueuedPtsUs = fedPtsUs
                            idleIterations = 0
                        }
                    }
                }

                val outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                if (outIdx >= 0) {
                    idleIterations = 0
                    val isEndOfStream = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    if (isEndOfStream) {
                        outputDone = true
                    }

                    val ptsUs = bufferInfo.presentationTimeUs
                    if (ptsUs > endTimeUs) {
                        activeCodec.releaseOutputBuffer(outIdx, false)
                        outputDone = true
                        continue
                    }
                    val isLastVideoFrame = endTimeUs == Long.MAX_VALUE && bufferInfo.size > 0 && !lastFrameSampled && (
                        isEndOfStream || (maxQueuedPtsUs > 0L && ptsUs + 2_000L >= maxQueuedPtsUs)
                    )

                    val inWindow = ptsUs + 2_000L >= startTimeUs
                    val stepMatch = if (sampleFrameStep >= 1) {
                        val idx = decodedFrameIndex++
                        idx % sampleFrameStep == 0
                    } else {
                        sampleEveryFrame || ptsUs + 2_000L >= nextSampleTimeUs
                    }
                    val shouldSample = bufferInfo.size > 0 && (
                        isLastVideoFrame || (inWindow && stepMatch)
                    )

                    if (shouldSample) {
                        if (isLastVideoFrame) lastFrameSampled = true
                        // Advance monotonically along the sampling grid instead of drifting from ptsUs
                        while (nextSampleTimeUs <= ptsUs + 2_000L) {
                            nextSampleTimeUs += intervalUs
                        }
                        activeGl.prepareForNewFrame()
                        activeCodec.releaseOutputBuffer(outIdx, true)

                        if (activeGl.awaitAndReadFrame(reusableBitmap)) {
                            val timestampMs = (ptsUs / 1000L).coerceAtLeast(0L)
                            onFrame(reusableBitmap, timestampMs, isLastVideoFrame)
                        }
                    } else {
                        activeCodec.releaseOutputBuffer(outIdx, false)
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    idleIterations++
                }
            }
        }

        suspend fun decodeSyncFrames(
            targetTimestampsMs: List<Long>,
            coroutineContext: CoroutineContext? = null,
            onFrame: suspend (bitmap: Bitmap, timestampMs: Long) -> Unit
        ) {
            val activeCodec = codec ?: return
            val activeGl = glHelper ?: return
            val activeContext = coroutineContext ?: currentCoroutineContext()
            val bufferInfo = MediaCodec.BufferInfo()
            var lastDecodedSyncPtsUs = Long.MIN_VALUE
            var consecutiveFailures = 0

            for (targetMs in targetTimestampsMs) {
                activeContext.ensureActive()

                extractor.seekTo(targetMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val syncPtsUs = extractor.sampleTime
                if (syncPtsUs < 0L) continue
                if (lastDecodedSyncPtsUs != Long.MIN_VALUE && abs(syncPtsUs - lastDecodedSyncPtsUs) < 400_000L) {
                    continue
                }

                activeCodec.flush()
                var packetsQueued = 0
                var inputDone = false
                var gotFrame = false
                var loopAttempts = 0

                while (!gotFrame && loopAttempts < 40) {
                    activeContext.ensureActive()
                    loopAttempts++

                    if (!inputDone) {
                        val forceEos = packetsQueued >= 6
                        val fedPts = feedNextSample(
                            extractor = extractor,
                            codec = activeCodec,
                            endOfStreamCutoffUs = Long.MAX_VALUE,
                            forceEndOfStream = forceEos
                        )
                        if (fedPts == FED_EOS) {
                            inputDone = true
                        } else if (fedPts >= 0L) {
                            packetsQueued++
                        }
                    }

                    val outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                    if (outIdx >= 0) {
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (bufferInfo.size > 0 && !gotFrame) {
                            activeGl.prepareForNewFrame()
                            activeCodec.releaseOutputBuffer(outIdx, true)
                            if (activeGl.awaitAndReadFrame(reusableBitmap)) {
                                lastDecodedSyncPtsUs = bufferInfo.presentationTimeUs
                                val ptsMs = (bufferInfo.presentationTimeUs / 1000L).coerceAtLeast(0L)
                                onFrame(reusableBitmap, ptsMs)
                                gotFrame = true
                            }
                        } else {
                            activeCodec.releaseOutputBuffer(outIdx, false)
                        }
                        if (isEos && !gotFrame) break
                    }
                }

                if (gotFrame) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= 3) break
                }
            }
        }

        override fun close() {
            if (!reusableBitmap.isRecycled) {
                reusableBitmap.recycle()
            }
            runCatching { codec?.stop() }.onFailure { Log.w(TAG, "codec.stop() failed", it) }
            runCatching { codec?.release() }.onFailure { Log.w(TAG, "codec.release() failed", it) }
            codec = null
            runCatching { glHelper?.close() }.onFailure { Log.w(TAG, "glHelper.close() failed", it) }
            glHelper = null
            runCatching { extractor.release() }.onFailure { Log.w(TAG, "extractor.release() failed", it) }
        }
    }

    internal fun openSession(
        videoUri: Uri,
        extractWidth: Int,
        extractHeight: Int
    ): DecoderSession = DecoderSession(videoUri, extractWidth, extractHeight)

    suspend fun extractFrames(
        videoUri: Uri,
        extractWidth: Int,
        extractHeight: Int,
        sampleIntervalUs: Long,
        sampleEveryFrame: Boolean = false,
        sampleFrameStep: Int = 0,
        startTimeUs: Long = 0L,
        endTimeUs: Long = Long.MAX_VALUE,
        coroutineContext: CoroutineContext? = null,
        onFrame: suspend (bitmap: Bitmap, timestampMs: Long, isLastFrame: Boolean) -> Unit
    ) {
        DecoderSession(videoUri, extractWidth, extractHeight).use { session ->
            session.decodeRange(
                sampleIntervalUs = sampleIntervalUs,
                sampleEveryFrame = sampleEveryFrame,
                sampleFrameStep = sampleFrameStep,
                startTimeUs = startTimeUs,
                endTimeUs = endTimeUs,
                coroutineContext = coroutineContext,
                onFrame = onFrame
            )
        }
    }

    suspend fun extractSyncFramesAtTimestamps(
        videoUri: Uri,
        extractWidth: Int,
        extractHeight: Int,
        targetTimestampsMs: List<Long>,
        coroutineContext: CoroutineContext? = null,
        onFrame: suspend (bitmap: Bitmap, timestampMs: Long) -> Unit
    ) {
        if (targetTimestampsMs.isEmpty()) return
        DecoderSession(videoUri, extractWidth, extractHeight).use { session ->
            session.decodeSyncFrames(
                targetTimestampsMs = targetTimestampsMs,
                coroutineContext = coroutineContext,
                onFrame = onFrame
            )
        }
    }

    private fun feedNextSample(
        extractor: MediaExtractor,
        codec: MediaCodec,
        endOfStreamCutoffUs: Long,
        forceEndOfStream: Boolean = false
    ): Long {
        val inputBufIdx = codec.dequeueInputBuffer(TIMEOUT_US)
        if (inputBufIdx < 0) return FED_BUSY
        val inputBuf = codec.getInputBuffer(inputBufIdx) ?: return FED_BUSY

        if (forceEndOfStream) {
            codec.queueInputBuffer(inputBufIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return FED_EOS
        }

        val sampleSize = extractor.readSampleData(inputBuf, 0)
        val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
        if (sampleSize < 0 || (endOfStreamCutoffUs < Long.MAX_VALUE && ptsUs > endOfStreamCutoffUs)) {
            codec.queueInputBuffer(inputBufIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return FED_EOS
        }
        val sampleFlags = extractor.sampleFlags.coerceAtLeast(0)
        codec.queueInputBuffer(inputBufIdx, 0, sampleSize, ptsUs, sampleFlags)
        extractor.advance()
        return ptsUs
    }

    private fun findLastFramePtsUs(extractor: MediaExtractor, format: MediaFormat): Long {
        return try {
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val seekTargetUs = if (durationUs > 0L) durationUs else Long.MAX_VALUE / 2
            extractor.seekTo(seekTargetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var maxPtsUs = -1L
            var safetySteps = 0
            while (safetySteps < 600) {
                val pts = extractor.sampleTime
                if (pts < 0L) break
                if (pts > maxPtsUs) maxPtsUs = pts
                if (!extractor.advance()) break
                safetySteps++
            }
            extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            maxPtsUs
        } catch (_: Throwable) {
            runCatching { extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC) }
            -1L
        }
    }

    companion object {
        private const val TAG = "SequentialExtractor"
        private const val TIMEOUT_US = 10_000L
        private const val MAX_IDLE_DECODER_LOOPS = 500
        private const val FED_BUSY = -1L
        private const val FED_EOS = -2L
    }
}
