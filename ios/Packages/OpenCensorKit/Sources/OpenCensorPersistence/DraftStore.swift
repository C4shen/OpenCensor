import Foundation
import OpenCensorCore

/// Offline editor draft snapshot persisted locally (backup-excluded).
public struct EditorDraft: Sendable, Equatable, Codable {
    public var schemaVersion: Int
    public var mediaRelativePathOrIdentifier: String
    public var isImage: Bool
    public var positionMs: Int64
    public var hasAnalyzed: Bool
    public var detectionSensitivity: Float
    public var sampleFrameStep: Int
    public var followSampleFrameStep: Int
    public var rawPersonTracks: [PersonTrack]
    public var personConfigMap: [Int: CensorConfig]
    public var selectedDetectionPersonId: Int?
    public var selectedPersonIds: Set<Int>
    public var activePresetId: String?
    public var nextManualIdCounter: Int

    public init(
        schemaVersion: Int = 1,
        mediaRelativePathOrIdentifier: String,
        isImage: Bool = false,
        positionMs: Int64 = 0,
        hasAnalyzed: Bool = false,
        detectionSensitivity: Float = PersonTrack.defaultDetectionSensitivity,
        sampleFrameStep: Int = 1,
        followSampleFrameStep: Int = 1,
        rawPersonTracks: [PersonTrack] = [],
        personConfigMap: [Int: CensorConfig] = [:],
        selectedDetectionPersonId: Int? = nil,
        selectedPersonIds: Set<Int> = [],
        activePresetId: String? = nil,
        nextManualIdCounter: Int = 10000
    ) {
        self.schemaVersion = schemaVersion
        self.mediaRelativePathOrIdentifier = mediaRelativePathOrIdentifier
        self.isImage = isImage
        self.positionMs = positionMs
        self.hasAnalyzed = hasAnalyzed
        self.detectionSensitivity = detectionSensitivity
        self.sampleFrameStep = sampleFrameStep
        self.followSampleFrameStep = followSampleFrameStep
        self.rawPersonTracks = rawPersonTracks
        self.personConfigMap = personConfigMap
        self.selectedDetectionPersonId = selectedDetectionPersonId
        self.selectedPersonIds = selectedPersonIds
        self.activePresetId = activePresetId
        self.nextManualIdCounter = nextManualIdCounter
    }
}

/// Offline persistence actor for `active_draft.json`.
public actor DraftStore {
    private let store: JsonFileStore<EditorDraft>

    public init(directoryURL: URL? = nil) throws {
        let dir = try directoryURL ?? JsonFileStore<EditorDraft>.defaultStorageDirectory()
        self.store = JsonFileStore(fileURL: dir.appendingPathComponent("active_draft.json"))
    }

    public nonisolated var fileURL: URL {
        store.fileURL
    }

    public func loadDraft() async -> EditorDraft? {
        await store.load()
    }

    public func saveDraft(_ draft: EditorDraft) async throws {
        try await store.save(draft)
    }

    public func clearDraft() async throws {
        try await store.delete()
    }
}
