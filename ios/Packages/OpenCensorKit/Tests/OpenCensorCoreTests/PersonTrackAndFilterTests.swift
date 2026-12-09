import XCTest
@testable import OpenCensorCore

final class PersonTrackAndFilterTests: XCTestCase {
    func testBinarySearchInterpolatesAndRespectsGapLimit() {
        let track = PersonTrack(
            personId: 1,
            label: "Person 1",
            detections: [
                PersonFrameDetection(timestampMs: 1000, bounds: NormalizedRect(left: 0.1, top: 0.1, right: 0.3, bottom: 0.3), confidence: 0.9),
                PersonFrameDetection(timestampMs: 2000, bounds: NormalizedRect(left: 0.3, top: 0.1, right: 0.5, bottom: 0.3), confidence: 0.9),
                PersonFrameDetection(timestampMs: 6000, bounds: NormalizedRect(left: 0.5, top: 0.1, right: 0.7, bottom: 0.3), confidence: 0.9)
            ],
            sampleIntervalMs: 200
        )

        // Outside endpoints (beyond 28ms tolerance) returns nil
        XCTAssertNil(track.detection(at: 900))
        XCTAssertNotNil(track.detection(at: 980))

        // Inside 1000...2000 interpolates smoothly
        let mid = track.detection(at: 1500)
        XCTAssertEqual(mid?.bounds.left ?? -1, 0.2, accuracy: 0.001)

        // Inside 4000ms gap (> defaultMaxGapMs 2200ms) splits cleanly
        XCTAssertNil(track.detection(at: 4000))
    }

    func testSensitivityFilterHysteresisAndManualImmunity() {
        let weakTrack = PersonTrack(
            personId: 1,
            label: "",
            detections: [
                PersonFrameDetection(timestampMs: 0, bounds: .defaultCenterFaceBox, confidence: 0.25)
            ]
        )
        let strongTrack = PersonTrack(
            personId: 2,
            label: "",
            detections: [
                PersonFrameDetection(timestampMs: 0, bounds: .defaultCenterFaceBox, confidence: 0.85),
                PersonFrameDetection(timestampMs: 200, bounds: .defaultCenterFaceBox, confidence: 0.82)
            ]
        )
        let manualRegion = PersonTrack(
            personId: 10000,
            label: "Area 1",
            detections: [
                PersonFrameDetection(timestampMs: 0, bounds: .defaultRegionBox, confidence: 0.10)
            ],
            isManual: true,
            isUserCreated: true,
            kind: .region,
            regionShape: .rectangle
        )

        let kept = TrackSensitivityFilter.filterTracks(
            [weakTrack, strongTrack, manualRegion],
            sensitivity: 0.70
        )
        XCTAssertEqual(kept.map(\.personId), [2, 10000])
        XCTAssertEqual(kept.first?.label, "Person 1")

        // At sensitivity 0, only manual/immune tracks remain
        let zeroSens = TrackSensitivityFilter.filterTracks([strongTrack, manualRegion], sensitivity: 0)
        XCTAssertEqual(zeroSens.map(\.personId), [10000])
    }

    func testMultiPersonTrackerAssociatesMovingFaceAcrossFrames() {
        let tracker = MultiPersonTracker(sampleIntervalMs: 200, frameAspectRatio: 16 / 9)
        for i in 0..<5 {
            let offset = Float(i) * 0.03
            let box = NormalizedRect(left: 0.2 + offset, top: 0.3, right: 0.35 + offset, bottom: 0.5)
            tracker.processFrameDetections(
                timestampMs: Int64(i) * 200,
                frameDetections: [PersonFrameDetection(timestampMs: Int64(i) * 200, bounds: box, confidence: 0.9)]
            )
        }
        let tracks = tracker.buildRawTracks()
        XCTAssertEqual(tracks.count, 1)
        XCTAssertEqual(tracks[0].detections.count, 5)
    }
}
