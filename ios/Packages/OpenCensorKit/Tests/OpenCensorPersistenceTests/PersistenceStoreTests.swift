import Foundation
import OpenCensorCore
@testable import OpenCensorPersistence
import XCTest

final class PersistenceStoreTests: XCTestCase {
    private var tempDir: URL!

    override func setUp() async throws {
        tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("OpenCensorPersistenceTests-\(UUID().uuidString)", isDirectory: true)
    }

    override func tearDown() async throws {
        if let tempDir, FileManager.default.fileExists(atPath: tempDir.path) {
            try? FileManager.default.removeItem(at: tempDir)
        }
    }

    func testDraftStoreRoundTripAndBackupExclusion() async throws {
        let store = try DraftStore(directoryURL: tempDir)
        let initial = await store.loadDraft()
        XCTAssertNil(initial)

        let track = PersonTrack(
            personId: 1,
            label: "Person 1",
            detections: [PersonFrameDetection(timestampMs: 200, bounds: .defaultCenterFaceBox, confidence: 0.92)],
            config: CensorConfig(isCensored: true, censorType: .blur, blurStrength: 24)
        )
        let draft = EditorDraft(
            mediaRelativePathOrIdentifier: "clip.mp4",
            isImage: false,
            positionMs: 1200,
            hasAnalyzed: true,
            rawPersonTracks: [track],
            personConfigMap: [1: track.config],
            selectedDetectionPersonId: 1,
            selectedPersonIds: [1],
            activePresetId: "builtin_default_blur"
        )

        try await store.saveDraft(draft)
        let loaded = await store.loadDraft()
        XCTAssertEqual(loaded, draft)

        let values = try store.fileURL.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)

        try await store.clearDraft()
        let afterClear = await store.loadDraft()
        XCTAssertNil(afterClear)
    }

    func testPresetStoreMergesBuiltInAndCustomPresets() async throws {
        let store = try PresetStore(directoryURL: tempDir)
        let initial = await store.loadAllPresets()
        XCTAssertEqual(initial.count, CensorPreset.builtInPresets.count)

        let custom = CensorPreset(
            id: "custom_1",
            name: "Strong Mosaic",
            config: CensorConfig(isCensored: true, censorType: .mosaic, mosaicSize: 32, safetyMargin: 0.4),
            isBuiltIn: true // should be sanitized to false on save
        )
        let afterSave = try await store.saveCustomPreset(custom)
        XCTAssertEqual(afterSave.count, CensorPreset.builtInPresets.count + 1)
        XCTAssertEqual(afterSave.last?.isBuiltIn, false)
        XCTAssertEqual(afterSave.last?.name, "Strong Mosaic")

        // Attempting to delete a built-in id leaves built-ins intact
        let afterDeleteBuiltIn = try await store.deleteCustomPreset(id: "builtin_default_blur")
        XCTAssertEqual(afterDeleteBuiltIn.count, CensorPreset.builtInPresets.count + 1)

        let afterDeleteCustom = try await store.deleteCustomPreset(id: "custom_1")
        XCTAssertEqual(afterDeleteCustom.count, CensorPreset.builtInPresets.count)
    }
}
