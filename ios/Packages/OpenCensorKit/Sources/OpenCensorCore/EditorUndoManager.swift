import Foundation

/// Unified undoable snapshot covering detection track/keyframe geometry edits and censor style/preset edits.
public struct EditorStateSnapshot: Sendable, Equatable {
    public var rawPersonTracks: [PersonTrack]
    public var personConfigMap: [Int: CensorConfig]
    public var selectedDetectionPersonId: Int?
    public var selectedPersonIds: Set<Int>
    public var activePresetId: String?

    public init(
        rawPersonTracks: [PersonTrack],
        personConfigMap: [Int: CensorConfig],
        selectedDetectionPersonId: Int?,
        selectedPersonIds: Set<Int> = [],
        activePresetId: String? = nil
    ) {
        self.rawPersonTracks = rawPersonTracks
        self.personConfigMap = personConfigMap
        self.selectedDetectionPersonId = selectedDetectionPersonId
        self.selectedPersonIds = selectedPersonIds
        self.activePresetId = activePresetId
    }
}

/// Bounded undo/redo stack manager supporting gesture coalescing.
public final class EditorUndoManager {
    private let maxUndoHistory: Int
    private var undoStack: [EditorStateSnapshot] = []
    private var redoStack: [EditorStateSnapshot] = []
    private var preGestureSnapshot: EditorStateSnapshot?

    public init(maxUndoHistory: Int = 35) {
        self.maxUndoHistory = max(1, maxUndoHistory)
    }

    public var canUndo: Bool { !undoStack.isEmpty }
    public var canRedo: Bool { !redoStack.isEmpty }

    public func pushUndo(_ snapshot: EditorStateSnapshot) {
        if undoStack.count >= maxUndoHistory {
            undoStack.removeFirst()
        }
        undoStack.append(snapshot)
        redoStack.removeAll()
    }

    public func beginGesture(_ snapshot: EditorStateSnapshot) {
        preGestureSnapshot = snapshot
    }

    @discardableResult
    public func commitGestureIfChanged(currentRawTracks: [PersonTrack]) -> Bool {
        guard let snapshot = preGestureSnapshot else { return false }
        preGestureSnapshot = nil
        guard currentRawTracks != snapshot.rawPersonTracks else { return false }
        pushUndo(snapshot)
        return true
    }

    public func undo(currentSnapshot: EditorStateSnapshot) -> EditorStateSnapshot? {
        guard let previous = undoStack.popLast() else { return nil }
        redoStack.append(currentSnapshot)
        return previous
    }

    public func redo(currentSnapshot: EditorStateSnapshot) -> EditorStateSnapshot? {
        guard let next = redoStack.popLast() else { return nil }
        undoStack.append(currentSnapshot)
        return next
    }

    public func clear() {
        undoStack.removeAll()
        redoStack.removeAll()
        preGestureSnapshot = nil
    }
}
