package com.opencensor.app.ui.state

import android.graphics.Bitmap
import android.net.Uri
import com.opencensor.app.data.model.PersonFrameDetection
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.domain.detector.FaceThumbnail
import com.opencensor.app.domain.detector.VideoAnalysisManager
import com.opencensor.app.domain.media.PlayheadFrame
import com.opencensor.app.ui.EditorUiState
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keeps circular face and region avatar thumbnails synchronized whenever tracks are created,
 * restored via undo/redo, or have their first keyframe moved or deleted.
 */
internal class FaceThumbnailSyncCoordinator(
    scope: CoroutineScope,
    uiState: StateFlow<EditorUiState>,
    loadedImageBitmap: StateFlow<Bitmap?>,
    activePlayheadFrame: StateFlow<PlayheadFrame?>,
    faceThumbnails: MutableStateFlow<Map<Int, FaceThumbnail>>,
    analysisManager: VideoAnalysisManager
) {
    private data class ThumbnailSyncKey(
        val uri: Uri?,
        val isImage: Boolean,
        val isAnalyzing: Boolean,
        val firstKeyframesByPersonId: Map<Int, Pair<Boolean, PersonFrameDetection>>
    )

    init {
        scope.launch {
            uiState
                .map { state ->
                    ThumbnailSyncKey(
                        uri = state.playbackUri,
                        isImage = state.isImage,
                        isAnalyzing = state.isAnalyzing,
                        firstKeyframesByPersonId = state.rawPersonTracks
                            .filter { it.detections.isNotEmpty() }
                            .associate { it.personId to (it.isUserCreated to it.detections.first()) }
                    )
                }
                .distinctUntilChanged()
                .collectLatest { (uri, isImage, isAnalyzing, firstKeyframesByPersonId) ->
                    if (uri == null || isAnalyzing) return@collectLatest
                    val existing = faceThumbnails.value
                    val toUpdate = firstKeyframesByPersonId.filter { (id, entry) ->
                        val (isUserCreated, firstDet) = entry
                        val prev = existing[id]
                        if (isUserCreated) {
                            prev == null ||
                                prev.timestampMs != firstDet.timestampMs ||
                                prev.cropBox != firstDet.bounds
                        } else {
                            prev == null
                        }
                    }
                    if (toUpdate.isEmpty()) return@collectLatest

                    val isDraggingSameFrame = toUpdate.any { (id, entry) ->
                        existing[id]?.timestampMs == entry.second.timestampMs
                    }
                    if (isDraggingSameFrame) {
                        delay(80L)
                    }

                    val updated = LinkedHashMap<Int, FaceThumbnail>()
                    val loadedImg = if (isImage) loadedImageBitmap.value else null
                    val playhead = activePlayheadFrame.value
                    for ((personId, entry) in toUpdate) {
                        val firstDet = entry.second
                        val matchingCached = playhead
                            ?.takeIf { abs(it.timestampMs - firstDet.timestampMs) <= PersonTrack.KEYFRAME_TOLERANCE_MS }
                            ?.bitmap
                        val thumb = analysisManager.extractFaceThumbnailAt(
                            videoUri = uri,
                            loadedImage = loadedImg,
                            cachedFrameBitmap = matchingCached,
                            timestampMs = firstDet.timestampMs,
                            bounds = firstDet.bounds
                        )
                        if (thumb != null) {
                            updated[personId] = thumb
                        }
                    }
                    if (updated.isNotEmpty()) {
                        faceThumbnails.update { current -> current + updated }
                    }
                }
        }
    }
}
