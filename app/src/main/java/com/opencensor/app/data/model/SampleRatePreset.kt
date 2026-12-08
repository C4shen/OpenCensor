package com.opencensor.app.data.model

import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

/**
 * High-level tracking / detection frame-interval presets mapping directly to exact frame strides
 * (`1`, `4`, `10`, or a custom integer stride) so sampled frames stay evenly spaced on any video:
 *
 * - [MAX]: every frame (`frameStep = 1`, safest).
 * - [MEDIUM]: every 4th frame (`frameStep = 4`).
 * - [LOW]: every 10th frame (`frameStep = 10`).
 * - [CUSTOM]: any user-selected integer stride in `1..maxFrameStepForVideo(videoFrameRate)`.
 */
@Serializable
enum class SampleRatePreset {
    LOW,
    MEDIUM,
    MAX,
    CUSTOM;

    fun resolveFrameStep(videoFrameRate: Float, customFrameStep: Int): Int {
        val maxStep = maxFrameStepForVideo(videoFrameRate)
        return when (this) {
            MAX -> MAX_FRAME_STEP
            MEDIUM -> MEDIUM_FRAME_STEP.coerceIn(1, maxStep)
            LOW -> LOW_FRAME_STEP.coerceIn(1, maxStep)
            CUSTOM -> customFrameStep.coerceIn(1, maxStep)
        }
    }

    companion object {
        const val MAX_FRAME_STEP = 1
        const val MEDIUM_FRAME_STEP = 4
        const val LOW_FRAME_STEP = 10

        fun maxFrameStepForVideo(videoFrameRate: Float): Int =
            videoFrameRate.roundToInt().coerceIn(1, 60)

        fun presetForFrameStep(frameStep: Int, videoFrameRate: Float): SampleRatePreset {
            val maxStep = maxFrameStepForVideo(videoFrameRate)
            val clamped = frameStep.coerceIn(1, maxStep)
            return when (clamped) {
                MAX_FRAME_STEP -> MAX
                MEDIUM_FRAME_STEP.coerceIn(1, maxStep) -> MEDIUM
                LOW_FRAME_STEP.coerceIn(1, maxStep) -> LOW
                else -> CUSTOM
            }
        }

        fun intervalMsForFrameStep(frameStep: Int, videoFrameRate: Float = 30f): Long {
            val safeFps = videoFrameRate.coerceIn(1f, 120f).toDouble()
            val clampedStep = frameStep.coerceAtLeast(1).toDouble()
            return ((clampedStep * 1000.0) / safeFps).roundToLong().coerceIn(8L, 2000L)
        }
    }
}
