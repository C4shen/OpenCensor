package com.opencensor.app.data.model

import kotlinx.serialization.Serializable

/**
 * Available on-device neural face detection backends selectable in Recognize -> Extended settings.
 */
@Serializable
enum class FaceDetectionModel {
    CENTER_FACE,
    YUNET
}
