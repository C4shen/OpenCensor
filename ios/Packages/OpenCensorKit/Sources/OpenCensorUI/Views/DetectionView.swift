import OpenCensorCore
import OpenCensorVision
import SwiftUI

/// Step 1: Face detection, manual Circle/Rectangle/Freehand additions, Follow Object tracking, and keyframe transforms.
public struct DetectionView: View {
    @Bindable private var store: EditorStore

    @State private var detectAccuracyStep = 1
    @State private var followAccuracyStep = 1
    @State private var followAdaptShape = false

    public init(store: EditorStore) {
        self.store = store
    }

    public var body: some View {
        VStack(spacing: 12) {
            areasHeader

            if !store.displayTracks.isEmpty {
                AreaAvatarStrip(
                    tracks: store.displayTracks,
                    thumbnails: store.thumbnailsByPersonId,
                    selectedIds: store.selectedDetectionPersonId.map { [$0] } ?? [],
                    allowDelete: true,
                    onSelect: { track in
                        store.selectedDetectionPersonId = track.personId
                    },
                    onDelete: { id in
                        store.deleteTrack(id)
                    }
                )
            }

            if store.isDrawingRegion {
                brushDock
            } else {
                TransformPadView(store: store)
            }
        }
        .sheet(isPresented: Binding(
            get: { store.activeSheet == .detectFaces },
            set: { if !$0 { store.activeSheet = nil } }
        )) {
            detectFacesSheet
        }
        .sheet(isPresented: Binding(
            get: { store.activeSheet == .followObject },
            set: { if !$0 { store.activeSheet = nil } }
        )) {
            followObjectSheet
        }
    }

    private var areasHeader: some View {
        HStack(spacing: 10) {
            HStack(spacing: 6) {
                Text("Areas")
                    .font(.headline)
                Text("\(store.displayTracks.count)")
                    .font(.caption.weight(.bold).monospacedDigit())
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .liquidGlass(in: Capsule())
            }

            Spacer()

            if store.isAnalyzing {
                Button {
                    store.cancelFaceDetection()
                } label: {
                    HStack(spacing: 6) {
                        ProgressView()
                            .controlSize(.small)
                        Text("\(Int((store.analysisProgress * 100).rounded()))%")
                            .font(.caption.weight(.semibold).monospacedDigit())
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Capsule(), interactive: true, tint: .accentColor)
            } else if store.isFollowingObject {
                HStack(spacing: 6) {
                    ProgressView()
                        .controlSize(.small)
                    Text("Tracking \(Int((store.followProgress * 100).rounded()))%")
                        .font(.caption.weight(.semibold).monospacedDigit())
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .liquidGlass(in: Capsule(), tint: .accentColor)
            } else {
                Button {
                    store.activeSheet = .detectFaces
                } label: {
                    Label("Detect faces", systemImage: "face.smiling")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Capsule(), interactive: true, tint: .accentColor)
            }

            Menu {
                Button {
                    store.addManualRegion(shape: .ellipse)
                } label: {
                    Label("Circle", systemImage: "circle")
                }
                Button {
                    store.addManualRegion(shape: .rectangle)
                } label: {
                    Label("Rectangle", systemImage: "rectangle")
                }
                Button {
                    store.addManualRegion(shape: .freehand)
                } label: {
                    Label("Draw", systemImage: "scribble.variable")
                }
            } label: {
                Label("Add", systemImage: "plus")
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
            }
            .buttonStyle(.plain)
            .liquidGlass(in: Capsule(), interactive: true)
        }
        .padding(.horizontal, 16)
    }

    private var brushDock: some View {
        VStack(spacing: 12) {
            HStack(spacing: 10) {
                Button {
                    store.isBrushEraser = false
                } label: {
                    Label("Draw", systemImage: "pencil.tip")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                }
                .buttonStyle(.plain)
                .foregroundStyle(!store.isBrushEraser ? Color.accentColor : .primary)
                .liquidGlass(in: Capsule(), interactive: true, tint: !store.isBrushEraser ? .accentColor : nil)

                Button {
                    store.isBrushEraser = true
                } label: {
                    Label("Eraser", systemImage: "eraser")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                }
                .buttonStyle(.plain)
                .foregroundStyle(store.isBrushEraser ? Color.red : .primary)
                .liquidGlass(in: Capsule(), interactive: true, tint: store.isBrushEraser ? .red : nil)

                Spacer()

                Button {
                    store.undoBrushStroke()
                } label: {
                    Image(systemName: "arrow.uturn.backward")
                        .padding(8)
                }
                .buttonStyle(.plain)
                .disabled(!store.canUndoBrush)
                .liquidGlass(in: Circle(), interactive: true)

                Button {
                    store.redoBrushStroke()
                } label: {
                    Image(systemName: "arrow.uturn.forward")
                        .padding(8)
                }
                .buttonStyle(.plain)
                .disabled(!store.canRedoBrush)
                .liquidGlass(in: Circle(), interactive: true)
            }

            LabeledSliderRow(
                "Brush Size",
                valueText: "\(Int((store.brushRadiusNorm * 1000).rounded()))",
                value: Binding(
                    get: { Double(store.brushRadiusNorm) },
                    set: { store.brushRadiusNorm = Float($0) }
                ),
                in: Double(RegionBrushMath.minBrushRadiusNorm)...Double(RegionBrushMath.maxBrushRadiusNorm),
                step: 0.005
            )

            HStack(spacing: 12) {
                Button("Cancel") {
                    store.cancelBrushSession()
                }
                .buttonStyle(.bordered)

                Spacer()

                Button("Done") {
                    store.commitBrushSession()
                }
                .buttonStyle(.borderedProminent)
                .disabled(store.pendingBrushStrokes.isEmpty)
            }
        }
        .padding(16)
        .liquidGlass(in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .padding(.horizontal, 16)
    }

    private var detectFacesSheet: some View {
        OptionsSheetScaffold(
            title: "Detect faces",
            primaryTitle: "Start",
            onPrimary: {
                let step = detectAccuracyStep
                store.activeSheet = nil
                store.runFaceDetection(sampleFrameStep: step)
            }
        ) {
            if !store.isImage {
                Section("Accuracy") {
                    Picker("Accuracy", selection: $detectAccuracyStep) {
                        Text("Low").tag(4)
                        Text("Medium").tag(2)
                        Text("Max").tag(1)
                    }
                    .pickerStyle(.segmented)
                }
            }

            Section("Sensitivity") {
                LabeledSliderRow(
                    "Sensitivity",
                    valueText: "\(Int((store.detectionSensitivity * 100).rounded()))%",
                    value: Binding(
                        get: { Double(store.detectionSensitivity) },
                        set: { store.detectionSensitivity = Float($0) }
                    ),
                    in: 0.1...1.0,
                    step: 0.05
                )
                Text("Lower = fewer false positives • Runs 100% locally with Apple Vision")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var followObjectSheet: some View {
        OptionsSheetScaffold(
            title: "Follow object",
            primaryTitle: "Start",
            onPrimary: {
                let opts = FollowOptions(sampleFrameStep: followAccuracyStep, adaptShape: followAdaptShape)
                store.activeSheet = nil
                store.runFollowObject(options: opts)
            }
        ) {
            Section("Accuracy") {
                Picker("Accuracy", selection: $followAccuracyStep) {
                    Text("Low").tag(4)
                    Text("Medium").tag(2)
                    Text("Max").tag(1)
                }
                .pickerStyle(.segmented)
            }

            Section("Tracking Behavior") {
                Toggle("Adapt shape automatically", isOn: $followAdaptShape)
                Text("Tracks bidirectionally from the current frame using Apple Vision Neural Engine tracking.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }
}
