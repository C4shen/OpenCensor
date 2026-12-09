import XCTest
@testable import OpenCensorCore

final class CensorAndUndoTests: XCTestCase {
    func testPresetAppliedRespectsTrackCapabilities() {
        let preset = CensorPreset.builtInPresets.first { $0.id == "builtin_default_blur" }!

        let faceTrack = PersonTrack(personId: 1, label: "Person 1", detections: [], kind: .face)
        let appliedFace = preset.applied(to: faceTrack, currentConfig: CensorConfig(maskShape: .rectangle, safetyMargin: 0.10))
        XCTAssertTrue(appliedFace.isCensored)
        XCTAssertEqual(appliedFace.censorType, .blur)
        XCTAssertEqual(appliedFace.maskShape, .ellipse)
        XCTAssertEqual(appliedFace.safetyMargin, 0.30, accuracy: 0.0001)

        let regionTrack = PersonTrack(
            personId: 10000,
            label: "Area 1",
            detections: [],
            isManual: true,
            isUserCreated: true,
            kind: .region,
            regionShape: .rectangle
        )
        let appliedRegion = preset.applied(to: regionTrack, currentConfig: CensorConfig(maskShape: .rectangle, safetyMargin: 0.05))
        XCTAssertEqual(appliedRegion.censorType, .blur)
        XCTAssertEqual(appliedRegion.maskShape, .rectangle)
        XCTAssertEqual(appliedRegion.safetyMargin, 0.05, accuracy: 0.0001)
    }

    func testSelectionAgreementMixedAndUnanimous() {
        let t1 = PersonTrack(
            personId: 1,
            label: "P1",
            detections: [],
            config: CensorConfig(isCensored: true, censorType: .blur, maskShape: .ellipse, blurStrength: 28, safetyMargin: 0.30)
        )
        let t2 = PersonTrack(
            personId: 2,
            label: "P2",
            detections: [],
            config: CensorConfig(isCensored: true, censorType: .mosaic, maskShape: .ellipse, blurStrength: 28, safetyMargin: 0.30)
        )
        let agreement = SelectionAgreement.compute(for: [t1, t2])
        XCTAssertEqual(agreement?.commonCensored, true)
        XCTAssertEqual(agreement?.commonMaskShape, .ellipse)
        XCTAssertNil(agreement?.commonCensorType)
        XCTAssertTrue(agreement?.allSameMargin == true)
    }

    func testKeyframeEditorAndUndoManager() {
        let (track, _) = KeyframeTrackEditor.createManualTrack(
            personId: 10000,
            label: "Area 1",
            timestampMs: 500,
            kind: .region,
            maskShape: .rectangle,
            initialBounds: .defaultRegionBox
        )
        var tracks = [track]
        let undoManager = EditorUndoManager(maxUndoHistory: 5)

        let startSnap = EditorStateSnapshot(rawPersonTracks: tracks, personConfigMap: [:], selectedDetectionPersonId: 10000)
        undoManager.beginGesture(startSnap)

        tracks = KeyframeTrackEditor.transformKeyframe(
            in: tracks,
            displayTracks: tracks,
            targetPersonId: 10000,
            timestampMs: 1200,
            dxNorm: 0.1,
            dyNorm: 0.0,
            scaleX: 1.0
        )!
        XCTAssertTrue(undoManager.commitGestureIfChanged(currentRawTracks: tracks))
        XCTAssertTrue(undoManager.canUndo)
        XCTAssertEqual(tracks[0].detections.count, 2)

        let curSnap = EditorStateSnapshot(rawPersonTracks: tracks, personConfigMap: [:], selectedDetectionPersonId: 10000)
        let restored = undoManager.undo(currentSnapshot: curSnap)!
        XCTAssertEqual(restored.rawPersonTracks[0].detections.count, 1)
        XCTAssertTrue(undoManager.canRedo)
    }

    func testExportOptionsPresetsAndTimelinePlanner() {
        let base = ExportOptions()
        XCTAssertEqual(base.matchedPreset(isImage: false), .high)
        let compact = base.applying(.compact, isImage: false)
        XCTAssertEqual(compact.matchedPreset(isImage: false), .compact)
        XCTAssertEqual(compact.videoResolutionCap, .p720)

        let step = ScrubTimelinePlanner.computeThumbnailStepMs(durationMs: 15_000)
        XCTAssertGreaterThanOrEqual(step, 50)
    }
}
