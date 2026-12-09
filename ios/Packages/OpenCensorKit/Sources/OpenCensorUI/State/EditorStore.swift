import AVFoundation
import CoreImage
import Foundation
import Observation
import OpenCensorCore
import OpenCensorMedia
import OpenCensorPersistence
import OpenCensorRendering
import OpenCensorVision
import PhotosUI
import SwiftUI
import UIKit

public enum EditorStep: String, Sendable, Equatable {
    case landing
    case detection
    case censoring
}

public enum ActiveSheet: String, Identifiable, Sendable {
    case detectFaces
    case followObject
    case exportSettings
    case savePreset

    public var id: String { rawValue }
}

/// Unified `@MainActor @Observable` editor coordinator connecting Core models, Vision tracking,
/// Core Image rendering, AVFoundation playback/export, and offline persistence.
@MainActor
@Observable
public final class EditorStore {
    // Workflow & chrome
    public var currentStep: EditorStep = .landing
    public var activeSheet: ActiveSheet?
    public var isFullscreen = false
    public var isPipetteActive = false
    public var showOutlines = true
    public var errorMessage: String?

    // Loaded media
    public private(set) var loadedFileName: String?
    public private(set) var mediaIdentifier: String?
    public private(set) var isImage = false
    public private(set) var isMediaLoading = false
    public private(set) var videoAsset: AVAsset?
    public private(set) var sourcePhoto: UIImage?
    public private(set) var renderedPhoto: UIImage?
    public private(set) var mediaDisplaySize: CGSize = CGSize(width: 1280, height: 720)

    // Tracks & selection
    public private(set) var rawPersonTracks: [PersonTrack] = []
    public private(set) var personConfigMap: [Int: CensorConfig] = [:]
    public var detectionSensitivity: Float = PersonTrack.defaultDetectionSensitivity
    public var selectedDetectionPersonId: Int?
    public var selectedPersonIds: Set<Int> = []
    public var activePresetId: String?
    public private(set) var presets: [CensorPreset] = CensorPreset.builtInPresets
    public private(set) var thumbnailsByPersonId: [Int: UIImage] = [:]
    public private(set) var filmstrip: [FilmstripThumbnail] = []

    // Freehand drawing session
    public var isDrawingRegion = false
    public var editingDrawTrackId: Int?
    public var isBrushEraser = false
    public var brushRadiusNorm: Float = RegionBrushMath.defaultBrushRadiusNorm
    public var pendingBrushStrokes: [RegionBrushStroke] = []
    private var brushRedoStack: [RegionBrushStroke] = []

    // Analysis & Follow progress
    public private(set) var hasAnalyzed = false
    public private(set) var isAnalyzing = false
    public private(set) var analysisProgress: Float = 0
    public private(set) var isFollowingObject = false
    public private(set) var followProgress: Float = 0

    // Export state
    public var keepAudio = true
    public var exportOptions = ExportOptions()
    public private(set) var isExporting = false
    public private(set) var exportProgress: Float = 0
    public private(set) var exportedVideoURL: URL?
    public private(set) var exportedImageData: Data?
    public private(set) var exportedShareURL: URL?
    public private(set) var didSaveToPhotos = false

    // Dependencies & sub-controllers
    public let playback: PlaybackController
    private let pipeline: CensorRenderPipeline
    private let analysisService: VideoAnalysisService
    private let objectFollower: any ObjectFollower
    private let thumbnailService: FaceThumbnailService
    private let filmstripStore: FilmstripThumbnailStore
    private let videoExporter: HardwareVideoExporter
    private let photoExporter: PhotoExporter
    private let undoManager = EditorUndoManager()
    private let draftStore: DraftStore?
    private let presetStore: PresetStore?

    private var nextManualIdCounter = 10_000
    private var brushRevisionCounter: Int64 = 1
    private var analysisTask: Task<Void, Never>?
    private var followTask: Task<Void, Never>?
    private var exportTask: Task<Void, Never>?

    public init(
        pipeline: CensorRenderPipeline = CensorRenderPipeline(),
        objectFollower: any ObjectFollower = VisionObjectFollower()
    ) {
        self.pipeline = pipeline
        self.playback = PlaybackController(pipeline: pipeline)
        self.analysisService = VideoAnalysisService()
        self.objectFollower = objectFollower
        self.thumbnailService = FaceThumbnailService()
        self.filmstripStore = FilmstripThumbnailStore()
        self.videoExporter = HardwareVideoExporter(pipeline: pipeline)
        self.photoExporter = PhotoExporter(pipeline: pipeline)
        self.draftStore = try? DraftStore()
        self.presetStore = try? PresetStore()

        Task { await reloadPresets() }
    }

    // MARK: - Derived State

    public var frameAspectRatio: Float {
        Float(max(1, mediaDisplaySize.width)) / Float(max(1, mediaDisplaySize.height))
    }

    public var activeTimestampMs: Int64 {
        isImage ? 0 : playback.positionMs
    }

    public var displayTracks: [PersonTrack] {
        TrackSensitivityFilter.filterTracks(
            rawPersonTracks,
            sensitivity: detectionSensitivity,
            existingConfigs: personConfigMap
        )
    }

    public var selectedDetectionTrack: PersonTrack? {
        guard let id = selectedDetectionPersonId else { return nil }
        return displayTracks.first { $0.personId == id }
    }

    public var selectedCensorTracks: [PersonTrack] {
        displayTracks.filter { selectedPersonIds.contains($0.personId) }
    }

    public var selectionAgreement: SelectionAgreement? {
        SelectionAgreement.compute(for: selectedCensorTracks)
    }

    public var canUndo: Bool { undoManager.canUndo }
    public var canRedo: Bool { undoManager.canRedo }
    public var canUndoBrush: Bool { !pendingBrushStrokes.isEmpty }
    public var canRedoBrush: Bool { !brushRedoStack.isEmpty }

    public var activeCensoredCount: Int {
        displayTracks.filter(\.config.isCensored).count
    }

    // MARK: - Media Loading

    public func loadPickedItem(_ item: PhotosPickerItem) async {
        isMediaLoading = true
        errorMessage = nil
        defer { isMediaLoading = false }

        do {
            if item.supportedContentTypes.contains(where: { $0.conforms(to: .movie) }),
               let movie = try await item.loadTransferable(type: MovieFileTransferable.self) {
                await loadVideo(url: movie.url)
                return
            }

            if let data = try await item.loadTransferable(type: Data.self),
               let image = Self.normalizedOrientationImage(from: data) {
                loadPhoto(image, identifier: item.itemIdentifier ?? "photo.jpg")
                return
            }

            errorMessage = "Unsupported or unreadable media item."
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    public func loadMediaURL(_ url: URL) async {
        let needsAccess = url.startAccessingSecurityScopedResource()
        defer {
            if needsAccess { url.stopAccessingSecurityScopedResource() }
        }

        let ext = url.pathExtension.lowercased()
        let videoExts: Set<String> = ["mp4", "mov", "m4v", "avi", "mkv"]
        if videoExts.contains(ext) {
            let tempDest = FileManager.default.temporaryDirectory
                .appendingPathComponent("opencensor-open-\(UUID().uuidString).\(ext.isEmpty ? "mp4" : ext)")
            do {
                if FileManager.default.fileExists(atPath: tempDest.path) {
                    try FileManager.default.removeItem(at: tempDest)
                }
                try FileManager.default.copyItem(at: url, to: tempDest)
                await loadVideo(url: tempDest, displayName: url.lastPathComponent)
            } catch {
                errorMessage = error.localizedDescription
            }
        } else if let data = try? Data(contentsOf: url),
                  let image = Self.normalizedOrientationImage(from: data) {
            loadPhoto(image, identifier: url.lastPathComponent)
        } else {
            errorMessage = "Could not open the selected file."
        }
    }

    public func loadVideo(url: URL, displayName: String? = nil) async {
        resetEditorSession(keepPresets: true)
        isMediaLoading = true
        defer { isMediaLoading = false }

        let asset = AVURLAsset(url: url)
        do {
            try await playback.load(asset: asset)
            videoAsset = asset
            isImage = false
            mediaDisplaySize = playback.displaySize
            loadedFileName = displayName ?? url.lastPathComponent
            mediaIdentifier = url.path
            currentStep = .detection

            let thumbs = try? await filmstripStore.generateFilmstrip(for: asset)
            filmstrip = thumbs ?? []
            exportOptions = ExportOptions()
        } catch {
            errorMessage = "Failed to load video: \(error.localizedDescription)"
        }
    }

    public func loadPhoto(_ image: UIImage, identifier: String) {
        resetEditorSession(keepPresets: true)
        sourcePhoto = image
        renderedPhoto = image
        isImage = true
        mediaDisplaySize = image.size
        loadedFileName = identifier
        mediaIdentifier = identifier
        currentStep = .detection
        exportOptions = ExportOptions()
    }

    public func returnToLanding() {
        resetEditorSession(keepPresets: true)
        currentStep = .landing
    }

    // MARK: - Detection & Region Creation

    public func runFaceDetection(sampleFrameStep: Int) {
        analysisTask?.cancel()
        isAnalyzing = true
        analysisProgress = 0
        errorMessage = nil

        let service = analysisService
        let currentRaw = rawPersonTracks
        let configs = personConfigMap
        let selectedDetId = selectedDetectionPersonId

        analysisTask = Task { [weak self] in
            guard let self else { return }
            defer { self.isAnalyzing = false }

            do {
                let detectedTracks: [PersonTrack]
                if self.isImage, let photo = self.sourcePhoto, let cg = photo.cgImage {
                    detectedTracks = try await service.analyzePhoto(cg)
                } else if let asset = self.videoAsset {
                    detectedTracks = try await service.analyzeVideo(
                        asset: asset,
                        sampleFrameStep: sampleFrameStep,
                        onProgress: { progress in
                            Task { @MainActor [weak self] in
                                self?.analysisProgress = progress
                            }
                        }
                    )
                } else {
                    return
                }

                self.pushUndoSnapshot()
                let preserved = currentRaw.filter { $0.isUserCreated || $0.kind != .face }
                let preservedIds = Set(preserved.map(\.personId))
                let newAuto = detectedTracks.filter { !preservedIds.contains($0.personId) }
                self.rawPersonTracks = newAuto + preserved
                self.personConfigMap = configs.filter { preservedIds.contains($0.key) }
                self.hasAnalyzed = true
                self.selectedDetectionPersonId = selectedDetId.flatMap { preservedIds.contains($0) ? $0 : nil }
                    ?? self.displayTracks.first?.personId
                await self.refreshThumbnailsAndPreview()
            } catch is CancellationError {
                // Cancelled cleanly by user
            } catch {
                self.errorMessage = error.localizedDescription
            }
        }
    }

    public func cancelFaceDetection() {
        analysisTask?.cancel()
        isAnalyzing = false
    }

    public func addManualRegion(shape: RegionShape) {
        if shape == .freehand {
            beginBrushSession(editingTrackId: nil)
            return
        }

        pushUndoSnapshot()
        let personId = nextManualIdCounter
        nextManualIdCounter += 1

        let existingRegions = rawPersonTracks.filter { $0.kind == .region }.count
        let maskShape: MaskShape = shape == .rectangle ? .rectangle : .ellipse
        let initialBox = NormalizedRect.defaultCenterSquare(frameAspectRatio: frameAspectRatio)

        let (track, config) = KeyframeTrackEditor.createManualTrack(
            personId: personId,
            label: "Area \(existingRegions + 1)",
            timestampMs: activeTimestampMs,
            kind: .region,
            maskShape: maskShape,
            safetyMargin: 0,
            initialBounds: initialBox,
            frameAspectRatio: frameAspectRatio,
            regionShape: shape
        )

        rawPersonTracks.append(track)
        personConfigMap[personId] = config
        selectedDetectionPersonId = personId
        Task { await refreshThumbnailsAndPreview() }
    }

    public func beginBrushSession(editingTrackId: Int?) {
        isDrawingRegion = true
        editingDrawTrackId = editingTrackId
        isBrushEraser = false
        brushRedoStack.removeAll()
        if let editingTrackId,
           let track = displayTracks.first(where: { $0.personId == editingTrackId }),
           let det = track.detection(at: activeTimestampMs),
           let existingMask = det.brushMask {
            pendingBrushStrokes = existingMask.strokes
        } else {
            pendingBrushStrokes = []
        }
    }

    public func appendBrushStroke(_ stroke: RegionBrushStroke) {
        guard !stroke.points.isEmpty else { return }
        pendingBrushStrokes.append(stroke)
        brushRedoStack.removeAll()
    }

    public func undoBrushStroke() {
        guard let last = pendingBrushStrokes.popLast() else { return }
        brushRedoStack.append(last)
    }

    public func redoBrushStroke() {
        guard let last = brushRedoStack.popLast() else { return }
        pendingBrushStrokes.append(last)
    }

    public func cancelBrushSession() {
        isDrawingRegion = false
        editingDrawTrackId = nil
        pendingBrushStrokes.removeAll()
        brushRedoStack.removeAll()
    }

    public func commitBrushSession() {
        let strokes = pendingBrushStrokes
        isDrawingRegion = false
        guard !strokes.isEmpty else {
            editingDrawTrackId = nil
            return
        }

        // Convert frame-normalized strokes into tight bounding box + box-local `[0...1]` mask.
        let allPoints = strokes.flatMap(\.points)
        guard let minX = allPoints.map(\.x).min(),
              let maxX = allPoints.map(\.x).max(),
              let minY = allPoints.map(\.y).min(),
              let maxY = allPoints.map(\.y).max() else {
            editingDrawTrackId = nil
            return
        }

        let pad = brushRadiusNorm * 1.15
        let bounds = NormalizedRect(
            left: max(0, minX - pad),
            top: max(0, minY - pad),
            right: min(1, maxX + pad),
            bottom: min(1, maxY + pad)
        ).clamped()
        let boxW = max(0.01, bounds.width)
        let boxH = max(0.01, bounds.height)

        let localStrokes = strokes.map { s in
            RegionBrushStroke(
                points: s.points.map { pt in
                    BrushPoint(
                        x: min(max(0, (pt.x - bounds.left) / boxW), 1),
                        y: min(max(0, (pt.y - bounds.top) / boxH), 1)
                    )
                },
                brushRadiusNorm: s.brushRadiusNorm,
                isEraser: s.isEraser,
                isFilledContour: s.isFilledContour
            )
        }

        let rev = brushRevisionCounter
        brushRevisionCounter += 1
        let mask = RegionBrushMask(
            revisionId: rev,
            brushRadiusNorm: brushRadiusNorm,
            strokes: localStrokes,
            sdfGrid: [],
            frameAspectRatio: frameAspectRatio
        )

        pushUndoSnapshot()
        if let editId = editingDrawTrackId,
           let updated = KeyframeTrackEditor.upsertDrawKeyframe(
               in: rawPersonTracks,
               targetPersonId: editId,
               timestampMs: activeTimestampMs,
               bounds: bounds,
               brushMask: mask
           ) {
            rawPersonTracks = updated
            selectedDetectionPersonId = editId
        } else {
            let personId = nextManualIdCounter
            nextManualIdCounter += 1
            let existingRegions = rawPersonTracks.filter { $0.kind == .region }.count
            let (track, config) = KeyframeTrackEditor.createManualTrack(
                personId: personId,
                label: "Area \(existingRegions + 1)",
                timestampMs: activeTimestampMs,
                kind: .region,
                maskShape: .rectangle,
                safetyMargin: 0,
                initialBounds: bounds,
                brushMask: mask,
                frameAspectRatio: frameAspectRatio,
                regionShape: .freehand
            )
            rawPersonTracks.append(track)
            personConfigMap[personId] = config
            selectedDetectionPersonId = personId
        }

        editingDrawTrackId = nil
        pendingBrushStrokes.removeAll()
        brushRedoStack.removeAll()
        Task { await refreshThumbnailsAndPreview() }
    }

    public func beginTransformGesture() {
        undoManager.beginGesture(makeSnapshot())
    }

    public func applyTransformGesture(
        dxNorm: Float,
        dyNorm: Float,
        scaleX: Float,
        scaleY: Float? = nil,
        dRotationDeg: Float = 0
    ) {
        guard let targetId = selectedDetectionPersonId,
              let updated = KeyframeTrackEditor.transformKeyframe(
                  in: rawPersonTracks,
                  displayTracks: displayTracks,
                  targetPersonId: targetId,
                  timestampMs: activeTimestampMs,
                  dxNorm: dxNorm,
                  dyNorm: dyNorm,
                  scaleX: scaleX,
                  scaleY: scaleY,
                  dRotationDeg: dRotationDeg
              ) else {
            return
        }
        rawPersonTracks = updated
        syncRenderedPreview()
    }

    public func endTransformGesture() {
        undoManager.commitGestureIfChanged(currentRawTracks: rawPersonTracks)
        Task { await refreshThumbnailsAndPreview() }
    }

    public func toggleKeyframeAtPlayhead() {
        guard let targetId = selectedDetectionPersonId,
              let updated = KeyframeTrackEditor.toggleKeyframe(
                  in: rawPersonTracks,
                  displayTracks: displayTracks,
                  targetPersonId: targetId,
                  timestampMs: activeTimestampMs
              ) else {
            return
        }
        pushUndoSnapshot()
        rawPersonTracks = updated
        if !rawPersonTracks.contains(where: { $0.personId == targetId }) {
            selectedDetectionPersonId = displayTracks.first?.personId
        }
        syncRenderedPreview()
    }

    public func deleteTrack(_ personId: Int) {
        pushUndoSnapshot()
        rawPersonTracks = KeyframeTrackEditor.deleteTrack(in: rawPersonTracks, personId: personId)
        personConfigMap.removeValue(forKey: personId)
        selectedPersonIds.remove(personId)
        if selectedDetectionPersonId == personId {
            selectedDetectionPersonId = displayTracks.first?.personId
        }
        Task { await refreshThumbnailsAndPreview() }
    }

    public func runFollowObject(options: FollowOptions) {
        guard let asset = videoAsset,
              let targetId = selectedDetectionPersonId,
              let track = displayTracks.first(where: { $0.personId == targetId }),
              let anchorDet = track.detection(at: activeTimestampMs) else {
            return
        }

        followTask?.cancel()
        isFollowingObject = true
        followProgress = 0
        errorMessage = nil

        let follower = objectFollower
        let anchorMs = activeTimestampMs
        let anchorBounds = anchorDet.bounds

        followTask = Task { [weak self] in
            guard let self else { return }
            defer { self.isFollowingObject = false }

            do {
                let tracked = try await follower.track(
                    asset: asset,
                    anchorTimestampMs: anchorMs,
                    anchorBounds: anchorBounds,
                    options: options,
                    onProgress: { p in
                        Task { @MainActor [weak self] in
                            self?.followProgress = p
                        }
                    }
                )
                self.pushUndoSnapshot()
                self.rawPersonTracks = self.rawPersonTracks.map { raw in
                    guard raw.personId == targetId else { return raw }
                    var copy = raw
                    // Preserve any existing brush mask on the anchor detection by propagating onto followed frames.
                    if let anchorMask = anchorDet.brushMask {
                        copy.detections = tracked.map { det in
                            var withMask = det
                            withMask.brushMask = anchorMask
                            return withMask
                        }
                    } else {
                        copy.detections = tracked
                    }
                    copy.isManual = true
                    copy.immuneToSensitivityFilter = true
                    return copy
                }
                await self.refreshThumbnailsAndPreview()
            } catch is CancellationError {
                // Cancelled cleanly
            } catch {
                self.errorMessage = error.localizedDescription
            }
        }
    }

    // MARK: - Censoring & Presets

    public func selectAllInFrame() {
        let ts = activeTimestampMs
        let ids = displayTracks.filter { $0.detection(at: ts) != nil }.map(\.personId)
        selectedPersonIds = Set(ids)
    }

    public func selectAllTracks() {
        selectedPersonIds = Set(displayTracks.map(\.personId))
    }

    public func clearSelection() {
        selectedPersonIds.removeAll()
        isPipetteActive = false
    }

    public func toggleSelection(_ personId: Int) {
        if selectedPersonIds.contains(personId) {
            selectedPersonIds.remove(personId)
        } else {
            selectedPersonIds.insert(personId)
        }
    }

    public func updateSelectedConfig(_ transform: (inout CensorConfig, PersonTrack) -> Void) {
        let targets = selectedCensorTracks
        guard !targets.isEmpty else { return }
        pushUndoSnapshot()
        for track in targets {
            var cfg = personConfigMap[track.personId] ?? track.config
            transform(&cfg, track)
            personConfigMap[track.personId] = cfg
        }
        activePresetId = nil
        syncRenderedPreview()
    }

    public func applyPreset(_ preset: CensorPreset) {
        let targets = selectedCensorTracks
        guard !targets.isEmpty else { return }
        pushUndoSnapshot()
        for track in targets {
            let cur = personConfigMap[track.personId] ?? track.config
            personConfigMap[track.personId] = preset.applied(to: track, currentConfig: cur)
        }
        activePresetId = preset.id
        syncRenderedPreview()
    }

    public func saveCustomPreset(name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let rep = selectionAgreement?.representative else { return }
        let preset = CensorPreset(
            id: "custom_\(UUID().uuidString)",
            name: trimmed,
            config: rep,
            isBuiltIn: false,
            faceDefaults: FacePresetDefaults(maskShape: rep.maskShape, safetyMargin: rep.safetyMargin)
        )
        Task {
            guard let presetStore else { return }
            if let updated = try? await presetStore.saveCustomPreset(preset) {
                self.presets = updated
                self.activePresetId = preset.id
            }
        }
    }

    public func deleteCustomPreset(id: String) {
        Task {
            guard let presetStore else { return }
            if let updated = try? await presetStore.deleteCustomPreset(id: id) {
                self.presets = updated
                if self.activePresetId == id { self.activePresetId = nil }
            }
        }
    }

    public func samplePipette(atNormalized point: (x: Float, y: Float)) async {
        let sampleFrame: CIImage?
        if isImage, let sourcePhoto, let cg = sourcePhoto.cgImage {
            sampleFrame = CIImage(cgImage: cg)
        } else if let asset = videoAsset {
            let gen = AVAssetImageGenerator(asset: asset)
            gen.appliesPreferredTrackTransform = true
            gen.requestedTimeToleranceBefore = .zero
            gen.requestedTimeToleranceAfter = .zero
            if let (cg, _) = try? await gen.image(at: CMTime(value: activeTimestampMs, timescale: 1000)) {
                sampleFrame = CIImage(cgImage: cg)
            } else {
                sampleFrame = nil
            }
        } else {
            sampleFrame = nil
        }

        guard let sampleFrame,
              let argb = pipeline.sampleColor(in: sampleFrame, atNormalizedPoint: point) else {
            return
        }

        updateSelectedConfig { cfg, _ in
            cfg.isCensored = true
            cfg.censorType = .solidColor
            cfg.solidColorArgb = argb
        }
        isPipetteActive = false
    }

    // MARK: - Undo / Redo

    public func undo() {
        guard let restored = undoManager.undo(currentSnapshot: makeSnapshot()) else { return }
        applySnapshot(restored)
    }

    public func redo() {
        guard let restored = undoManager.redo(currentSnapshot: makeSnapshot()) else { return }
        applySnapshot(restored)
    }

    // MARK: - Export

    public func runExport() {
        exportTask?.cancel()
        isExporting = true
        exportProgress = 0
        exportedVideoURL = nil
        exportedImageData = nil
        exportedShareURL = nil
        didSaveToPhotos = false
        errorMessage = nil

        let tracks = displayTracks
        let opts = exportOptions
        let keep = keepAudio

        exportTask = Task { [weak self] in
            guard let self else { return }
            defer { self.isExporting = false }

            do {
                if self.isImage, let photo = self.sourcePhoto {
                    let data = try self.photoExporter.exportPhoto(photo, tracks: tracks, options: opts)
                    let ext = opts.imageFormat.fileExtension
                    let tempURL = FileManager.default.temporaryDirectory
                        .appendingPathComponent("OpenCensor-\(Int(Date().timeIntervalSince1970)).\(ext)")
                    try data.write(to: tempURL, options: [.atomic])
                    self.exportedImageData = data
                    self.exportedShareURL = tempURL
                    self.exportProgress = 1.0
                } else if let asset = self.videoAsset {
                    let tempURL = FileManager.default.temporaryDirectory
                        .appendingPathComponent("OpenCensor-\(Int(Date().timeIntervalSince1970)).mp4")
                    let url = try await self.videoExporter.exportVideo(
                        asset: asset,
                        to: tempURL,
                        tracks: tracks,
                        options: opts,
                        keepAudio: keep,
                        onProgress: { p in
                            Task { @MainActor [weak self] in
                                self?.exportProgress = p
                            }
                        }
                    )
                    self.exportedVideoURL = url
                    self.exportedShareURL = url
                }
            } catch is CancellationError {
                // Cancelled cleanly
            } catch {
                self.errorMessage = "Export failed: \(error.localizedDescription)"
            }
        }
    }

    public func cancelExport() {
        exportTask?.cancel()
        isExporting = false
    }

    public func saveExportToPhotos() async {
        do {
            if let url = exportedVideoURL {
                try await PhotoLibrarySaver.saveVideo(at: url)
            } else if let data = exportedImageData {
                try await PhotoLibrarySaver.saveImageData(data)
            }
            didSaveToPhotos = true
        } catch {
            errorMessage = "Could not save to Photos: \(error.localizedDescription)"
        }
    }

    // MARK: - Private Helpers

    private func reloadPresets() async {
        guard let presetStore else { return }
        presets = await presetStore.loadAllPresets()
    }

    private func syncRenderedPreview() {
        let tracks = displayTracks
        playback.updateTracks(tracks)

        if isImage, let photo = sourcePhoto, let cg = photo.cgImage {
            let baseCI = CIImage(cgImage: cg)
            let censored = pipeline.render(frame: baseCI, at: 0, tracks: tracks)
            if let outCG = pipeline.context.createCGImage(censored, from: baseCI.extent) {
                renderedPhoto = UIImage(cgImage: outCG)
            }
        }
        persistDraftAsync()
    }

    private func refreshThumbnailsAndPreview() async {
        syncRenderedPreview()
        let current = displayTracks
        var updated = thumbnailsByPersonId

        for track in current {
            if isImage, let sourcePhoto {
                if let img = await thumbnailService.thumbnail(for: track, from: sourcePhoto) {
                    updated[track.personId] = img
                }
            } else if let asset = videoAsset {
                if let img = await thumbnailService.thumbnail(for: track, from: asset) {
                    updated[track.personId] = img
                }
            }
        }
        thumbnailsByPersonId = updated
    }

    private func persistDraftAsync() {
        guard let draftStore, let mediaId = mediaIdentifier else { return }
        let draft = EditorDraft(
            mediaRelativePathOrIdentifier: mediaId,
            isImage: isImage,
            positionMs: activeTimestampMs,
            hasAnalyzed: hasAnalyzed,
            detectionSensitivity: detectionSensitivity,
            rawPersonTracks: rawPersonTracks,
            personConfigMap: personConfigMap,
            selectedDetectionPersonId: selectedDetectionPersonId,
            selectedPersonIds: selectedPersonIds,
            activePresetId: activePresetId,
            nextManualIdCounter: nextManualIdCounter
        )
        Task { try? await draftStore.saveDraft(draft) }
    }

    private func makeSnapshot() -> EditorStateSnapshot {
        EditorStateSnapshot(
            rawPersonTracks: rawPersonTracks,
            personConfigMap: personConfigMap,
            selectedDetectionPersonId: selectedDetectionPersonId,
            selectedPersonIds: selectedPersonIds,
            activePresetId: activePresetId
        )
    }

    private func applySnapshot(_ snapshot: EditorStateSnapshot) {
        rawPersonTracks = snapshot.rawPersonTracks
        personConfigMap = snapshot.personConfigMap
        selectedDetectionPersonId = snapshot.selectedDetectionPersonId
        selectedPersonIds = snapshot.selectedPersonIds
        activePresetId = snapshot.activePresetId
        Task { await refreshThumbnailsAndPreview() }
    }

    private func pushUndoSnapshot() {
        undoManager.pushUndo(makeSnapshot())
    }

    private func resetEditorSession(keepPresets: Bool) {
        analysisTask?.cancel()
        followTask?.cancel()
        exportTask?.cancel()
        playback.tearDown()

        videoAsset = nil
        sourcePhoto = nil
        renderedPhoto = nil
        loadedFileName = nil
        mediaIdentifier = nil
        rawPersonTracks = []
        personConfigMap = [:]
        selectedDetectionPersonId = nil
        selectedPersonIds = []
        activePresetId = nil
        hasAnalyzed = false
        isAnalyzing = false
        isFollowingObject = false
        isExporting = false
        exportedVideoURL = nil
        exportedImageData = nil
        exportedShareURL = nil
        didSaveToPhotos = false
        thumbnailsByPersonId = [:]
        filmstrip = []
        isDrawingRegion = false
        isPipetteActive = false
        undoManager.clear()
        if !keepPresets {
            presets = CensorPreset.builtInPresets
        }
    }

    private static func normalizedOrientationImage(from data: Data) -> UIImage? {
        guard let img = UIImage(data: data) else { return nil }
        if img.imageOrientation == .up { return img }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        return UIGraphicsImageRenderer(size: img.size, format: format).image { _ in
            img.draw(in: CGRect(origin: .zero, size: img.size))
        }
    }
}
