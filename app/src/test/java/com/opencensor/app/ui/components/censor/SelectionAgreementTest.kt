package com.opencensor.app.ui.components.censor

import com.opencensor.app.data.model.CensorConfig
import com.opencensor.app.data.model.CensorType
import com.opencensor.app.data.model.MaskShape
import com.opencensor.app.data.model.PersonTrack
import com.opencensor.app.data.model.RegionShape
import com.opencensor.app.data.model.TrackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionAgreementTest {

    @Test
    fun emptySelection_returnsNull() {
        assertNull(computeSelectionAgreement(emptyList()))
    }

    @Test
    fun uniformSelection_agreesOnAllFields() {
        val cfg = CensorConfig(
            isCensored = true,
            censorType = CensorType.MOSAIC,
            maskShape = MaskShape.RECTANGLE,
            safetyMargin = 0.25f,
            mosaicSize = 18,
            solidColorArgb = 0xFF1976D2.toInt()
        )
        val agreement = computeSelectionAgreement(listOf(cfg, cfg.copy()))!!
        assertEquals(true, agreement.commonCensored)
        assertEquals(MaskShape.RECTANGLE, agreement.commonMaskShape)
        assertEquals(CensorType.MOSAIC, agreement.commonCensorType)
        assertTrue(agreement.anyCensored)
        assertTrue(agreement.allSameMargin)
        assertTrue(agreement.allSameBlur)
        assertTrue(agreement.allSameMosaic)
        assertEquals(0xFF1976D2.toInt(), agreement.commonSolidColorArgb)
    }

    @Test
    fun mixedSelection_nullifiesDiscrepantFieldsAndTracksAnyCensored() {
        val first = CensorConfig(
            isCensored = false,
            censorType = CensorType.BLUR,
            maskShape = MaskShape.ELLIPSE,
            safetyMargin = 0.10f,
            blurStrength = 20f,
            mosaicSize = 16,
            solidColorArgb = 0xFF000000.toInt()
        )
        val second = CensorConfig(
            isCensored = true,
            censorType = CensorType.SOLID_COLOR,
            maskShape = MaskShape.RECTANGLE,
            safetyMargin = 0.40f,
            blurStrength = 35f,
            mosaicSize = 24,
            solidColorArgb = 0xFFFFFFFF.toInt()
        )

        val agreement = computeSelectionAgreement(listOf(first, second))
        assertNotNull(agreement)
        agreement!!
        assertNull(agreement.commonCensored)
        assertNull(agreement.commonMaskShape)
        assertNull(agreement.commonCensorType)
        assertTrue(agreement.anyCensored)
        assertFalse(agreement.allSameMargin)
        assertFalse(agreement.allSameBlur)
        assertFalse(agreement.allSameMosaic)
        assertNull(agreement.commonSolidColorArgb)
    }

    @Test
    fun mixedShapesAcrossShapedAndRegionTracks_agreesOnActiveAndShapedTracksOnly() {
        val faceCfg = CensorConfig(
            isCensored = true,
            maskShape = MaskShape.ELLIPSE
        )
        val regionActiveCfg = CensorConfig(
            isCensored = true,
            maskShape = MaskShape.RECTANGLE
        )

        val agreement = computeSelectionAgreement(
            selectedConfigs = listOf(faceCfg, regionActiveCfg),
            trackSupportsShape = listOf(true, false)
        )
        assertNotNull(agreement)
        assertEquals(true, agreement!!.commonCensored)
        assertEquals(MaskShape.ELLIPSE, agreement.commonMaskShape)
    }

    @Test
    fun manualAdditionsDisableMaskShapeWhileDetectedFacesKeepShape() {
        val manualRegion = PersonTrack(
            personId = 2,
            label = "Region 1",
            detections = emptyList(),
            kind = TrackKind.REGION,
            isUserCreated = true,
            regionShape = RegionShape.RECTANGLE
        )
        val manualFace = PersonTrack(
            personId = 3,
            label = "Person 1",
            detections = emptyList(),
            kind = TrackKind.FACE,
            isUserCreated = true
        )
        val manualOnlyAgreement = computeSelectionAgreementForTracks(listOf(manualRegion, manualFace))!!
        assertFalse(manualOnlyAgreement.anySupportsShape)

        val detectedFace = PersonTrack(
            personId = 4,
            label = "Person 2",
            detections = emptyList(),
            kind = TrackKind.FACE,
            isUserCreated = false
        )
        val detectedAgreement = computeSelectionAgreementForTracks(listOf(detectedFace))!!
        assertTrue(detectedAgreement.anySupportsShape)
    }
}
