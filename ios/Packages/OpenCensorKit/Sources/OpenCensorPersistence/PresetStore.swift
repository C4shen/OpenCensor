import Foundation
import OpenCensorCore

/// Offline persistence actor managing built-in and user-saved `CensorPreset`s.
public actor PresetStore {
    private let store: JsonFileStore<[CensorPreset]>

    public init(directoryURL: URL? = nil) throws {
        let dir = try directoryURL ?? JsonFileStore<[CensorPreset]>.defaultStorageDirectory()
        self.store = JsonFileStore(fileURL: dir.appendingPathComponent("presets.json"))
    }

    public func loadAllPresets() async -> [CensorPreset] {
        let custom = (await store.load() ?? []).filter { !$0.isBuiltIn }
        return CensorPreset.builtInPresets + custom
    }

    public func saveCustomPreset(_ preset: CensorPreset) async throws -> [CensorPreset] {
        var sanitized = preset
        sanitized.isBuiltIn = false

        var custom = (await store.load() ?? []).filter { !$0.isBuiltIn && $0.id != sanitized.id }
        custom.append(sanitized)
        try await store.save(custom)
        return CensorPreset.builtInPresets + custom
    }

    public func deleteCustomPreset(id: String) async throws -> [CensorPreset] {
        let custom = (await store.load() ?? []).filter { !$0.isBuiltIn && $0.id != id }
        try await store.save(custom)
        return CensorPreset.builtInPresets + custom
    }
}
