package com.opencensor.app.ui.components.censor

import androidx.compose.runtime.Immutable
import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.TrackCapabilities
import kotlin.math.roundToInt

/**
 * Aggregated agreement and capability summary across all currently selected tracks so multi-selection
 * UI highlights shared options cleanly without parallel boolean flag lists.
 */
@Immutable
internal data class SelectionAgreement(
    val representative: CensorConfig,
    val commonCensored: Boolean?,
    val commonMaskShape: MaskShape?,
    val commonCensorType: CensorType?,
    val anyCensored: Boolean,
    val allSameMargin: Boolean,
    val allSameBlur: Boolean,
    val allSameMosaic: Boolean,
    val commonSolidColorArgb: Int?,
    val anySupportsShape: Boolean = true,
    val allAreRegions: Boolean = false
)

internal fun computeSelectionAgreementForTracks(
    selectedTracks: List<PersonTrack>
): SelectionAgreement? {
    if (selectedTracks.isEmpty()) return null
    return computeSelectionAgreement(
        selectedConfigs = selectedTracks.map { it.config },
        capabilities = selectedTracks.map { it.capabilities }
    )
}

internal fun computeSelectionAgreement(
    selectedConfigs: List<CensorConfig>,
    capabilities: List<TrackCapabilities> = emptyList(),
    trackSupportsShape: List<Boolean> = emptyList()
): SelectionAgreement? {
    val first = selectedConfigs.firstOrNull() ?: return null
    val resolvedCaps = if (capabilities.size == selectedConfigs.size) {
        capabilities
    } else if (trackSupportsShape.size == selectedConfigs.size) {
        selectedConfigs.indices.map { idx ->
            val supportsShape = trackSupportsShape[idx]
            TrackCapabilities(
                supportsMaskShape = supportsShape,
                usesUniformMargin = !supportsShape,
                isFreehandRegion = false
            )
        }
    } else {
        null
    }

    val firstMarginPct = (first.safetyMargin * 100f).roundToInt()
    val firstBlurRounded = first.blurStrength.roundToInt()

    val commonCensored = when {
        selectedConfigs.all { !it.isCensored } -> false
        selectedConfigs.all { it.isCensored } -> true
        else -> null
    }

    val commonShape = if (resolvedCaps != null) {
        val faceShapes = selectedConfigs.indices
            .filter { resolvedCaps[it].supportsMaskShape }
            .map { selectedConfigs[it].maskShape }
        faceShapes.firstOrNull()?.takeIf { shape -> faceShapes.all { it == shape } }
    } else {
        first.maskShape.takeIf { shape -> selectedConfigs.all { it.maskShape == shape } }
    }

    return SelectionAgreement(
        representative = first,
        commonCensored = commonCensored,
        commonMaskShape = commonShape,
        commonCensorType = first.censorType.takeIf { type -> selectedConfigs.all { it.censorType == type } },
        anyCensored = selectedConfigs.any { it.isCensored },
        allSameMargin = selectedConfigs.all { (it.safetyMargin * 100f).roundToInt() == firstMarginPct },
        allSameBlur = selectedConfigs.all { it.blurStrength.roundToInt() == firstBlurRounded },
        allSameMosaic = selectedConfigs.all { it.mosaicSize == first.mosaicSize },
        commonSolidColorArgb = first.solidColorArgb.takeIf { argb -> selectedConfigs.all { it.solidColorArgb == argb } },
        anySupportsShape = resolvedCaps?.any { it.supportsMaskShape } ?: true,
        allAreRegions = resolvedCaps?.all { it.usesUniformMargin } ?: false
    )
}
