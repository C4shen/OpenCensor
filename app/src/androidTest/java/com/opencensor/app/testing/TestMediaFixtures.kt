package com.opencensor.app.testing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import java.io.File
import java.nio.ByteBuffer

/**
 * Reusable self-contained media fixture generator for instrumented tests.
 * Creates real encoded MP4 videos (via MediaCodec + MediaMuxer) and Bitmap frames
 * so pipeline tests never depend on external files or device storage.
 */
object TestMediaFixtures {

    fun createSyntheticBitmap(
        width: Int = 320,
        height: Int = 240
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(210, 220, 235))

        // Draw simple high-contrast oval + features
        val skinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(235, 195, 165) }
        val featurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(35, 35, 45) }
        val cx = width * 0.5f
        val cy = height * 0.42f
        val rx = width * 0.14f
        val ry = height * 0.22f
        canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, skinPaint)
        canvas.drawCircle(cx - rx * 0.4f, cy - ry * 0.15f, rx * 0.12f, featurePaint)
        canvas.drawCircle(cx + rx * 0.4f, cy - ry * 0.15f, rx * 0.12f, featurePaint)
        return bitmap
    }

    /**
     * Encodes a valid H.264/MP4 file on disk and returns its [Uri].
     */
    fun createSyntheticMp4(
        context: Context,
        fileName: String,
        width: Int = 320,
        height: Int = 240,
        fps: Int = 15,
        frameCount: Int = 18,
        orientationHint: Int = 0
    ): Uri {
        val outputFile = File(context.cacheDir, fileName)
        if (outputFile.exists()) outputFile.delete()

        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 600_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var inputSurface: android.view.Surface? = null

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            encoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                if (orientationHint != 0) {
                    setOrientationHint(orientationHint)
                }
            }

            val bufferInfo = MediaCodec.BufferInfo()
            val frameDurationUs = 1_000_000L / fps.coerceAtLeast(1)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            var writtenFrameIdx = 0

            for (frameIdx in 0 until frameCount) {
                val canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    inputSurface.lockHardwareCanvas()
                } else {
                    inputSurface.lockCanvas(null)
                }
                try {
                    canvas.drawColor(Color.rgb(40 + (frameIdx * 6) % 150, 110, 180))
                    paint.color = Color.WHITE
                    val x = (width * (0.2f + 0.6f * (frameIdx.toFloat() / frameCount.coerceAtLeast(1))))
                    canvas.drawCircle(x, height * 0.5f, (minOf(width, height) * 0.15f), paint)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }

                // Drain available encoded buffers
                while (true) {
                    val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 5_000L)
                    if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(!muxerStarted)
                        trackIndex = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (outIdx >= 0) {
                        val encodedData = encoder.getOutputBuffer(outIdx)
                        if (encodedData != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            muxerStarted
                        ) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            bufferInfo.presentationTimeUs = writtenFrameIdx * frameDurationUs
                            muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                            writtenFrameIdx++
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                    }
                }
            }

            encoder.signalEndOfInputStream()
            var eos = false
            val deadlineNs = System.nanoTime() + 5_000_000_000L
            while (!eos && System.nanoTime() < deadlineNs) {
                val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val encodedData = encoder.getOutputBuffer(outIdx)
                        if (encodedData != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            muxerStarted
                        ) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            bufferInfo.presentationTimeUs = writtenFrameIdx * frameDurationUs
                            muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                            writtenFrameIdx++
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            eos = true
                        }
                    }
                }
            }
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { inputSurface?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
        }

        check(outputFile.exists() && outputFile.length() > 0L) {
            "Synthetic MP4 creation failed for $fileName"
        }
        return Uri.fromFile(outputFile)
    }

    /**
     * Encodes a valid H.264 + AAC/MP4 file on disk for audio-muxed export and playback tests.
     */
    fun createSyntheticMp4WithAudio(
        context: Context,
        fileName: String,
        width: Int = 320,
        height: Int = 240,
        fps: Int = 15,
        frameCount: Int = 15
    ): Uri {
        val videoOnlyUri = createSyntheticMp4(
            context = context,
            fileName = "vonly_$fileName",
            width = width,
            height = height,
            fps = fps,
            frameCount = frameCount
        )
        val outFile = File(context.cacheDir, fileName).apply { if (exists()) delete() }

        val videoExtractor = MediaExtractor()
        val audioMime = MediaFormat.MIMETYPE_AUDIO_AAC
        val sampleRate = 44100
        val channelCount = 1
        val audioFormat = MediaFormat.createAudioFormat(audioMime, sampleRate, channelCount).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val audioEncoder = MediaCodec.createEncoderByType(audioMime)
        var muxer: MediaMuxer? = null
        var muxStarted = false

        try {
            videoExtractor.setDataSource(context, videoOnlyUri, null)
            val vTrackIdx = (0 until videoExtractor.trackCount).first {
                videoExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            videoExtractor.selectTrack(vTrackIdx)
            val vFormat = videoExtractor.getTrackFormat(vTrackIdx)

            audioEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            audioEncoder.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVTrack = muxer.addTrack(vFormat)
            val aInfo = MediaCodec.BufferInfo()
            val encodedAudioPackets = ArrayList<Pair<ByteArray, MediaCodec.BufferInfo>>()
            var encodedAudioFormat: MediaFormat? = null
            val pcmChunk = ByteArray(2048)
            val samplesUs = (1024L * 1_000_000L) / sampleRate
            var ptsUs = 0L

            fun drainAudioEncoder(waitEos: Boolean) {
                while (true) {
                    val outIdx = audioEncoder.dequeueOutputBuffer(aInfo, if (waitEos) 5_000L else 1_000L)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        encodedAudioFormat = audioEncoder.outputFormat
                    } else if (outIdx >= 0) {
                        if ((aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && aInfo.size > 0) {
                            val b = audioEncoder.getOutputBuffer(outIdx)!!
                            b.position(aInfo.offset)
                            val bytes = ByteArray(aInfo.size)
                            b.get(bytes)
                            val copyInfo = MediaCodec.BufferInfo().apply {
                                set(0, bytes.size, aInfo.presentationTimeUs, aInfo.flags)
                            }
                            encodedAudioPackets.add(bytes to copyInfo)
                        }
                        val end = (aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        audioEncoder.releaseOutputBuffer(outIdx, false)
                        if (waitEos && end) break
                    } else {
                        break
                    }
                }
            }

            repeat(45) {
                val inIdx = audioEncoder.dequeueInputBuffer(5_000L)
                if (inIdx >= 0) {
                    val buf = audioEncoder.getInputBuffer(inIdx)!!
                    buf.clear()
                    buf.put(pcmChunk)
                    audioEncoder.queueInputBuffer(inIdx, 0, pcmChunk.size, ptsUs, 0)
                    ptsUs += samplesUs
                }
                drainAudioEncoder(waitEos = false)
            }
            val eosIn = audioEncoder.dequeueInputBuffer(5_000L)
            if (eosIn >= 0) {
                audioEncoder.queueInputBuffer(eosIn, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainAudioEncoder(waitEos = true)

            val muxATrack = muxer.addTrack(encodedAudioFormat ?: audioFormat)
            muxer.start()
            muxStarted = true

            val buf = ByteBuffer.allocate(512 * 1024)
            val vInfo = MediaCodec.BufferInfo()
            val frameDurationUs = 1_000_000L / fps.coerceAtLeast(1)
            var frameIdx = 0
            while (true) {
                val size = videoExtractor.readSampleData(buf, 0)
                if (size < 0) break
                vInfo.set(0, size, frameIdx * frameDurationUs, videoExtractor.sampleFlags)
                muxer.writeSampleData(muxVTrack, buf, vInfo)
                frameIdx++
                videoExtractor.advance()
            }
            for ((bytes, info) in encodedAudioPackets) {
                muxer.writeSampleData(muxATrack, ByteBuffer.wrap(bytes), info)
            }
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioEncoder.stop() }
            runCatching { audioEncoder.release() }
            runCatching { if (muxStarted) muxer?.stop() }
            runCatching { muxer?.release() }
        }

        check(outFile.exists() && outFile.length() > 0L) {
            "Synthetic MP4-with-audio creation failed for $fileName"
        }
        return Uri.fromFile(outFile)
    }
}
