import OpenCensorCore
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// Root Liquid Glass coordinator view orchestrating Landing, Detection, Censoring, Export, and file import.
public struct EditorRootView: View {
    @State private var store = EditorStore()
    @State private var pickedItem: PhotosPickerItem?
    @State private var showFileImporter = false

    public init() {}

    public var body: some View {
        NavigationStack {
            ZStack {
                ambientBackdrop

                switch store.currentStep {
                case .landing:
                    landingBody
                case .detection, .censoring:
                    workspaceBody
                }
            }
            .navigationTitle("OpenCensor")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.ultraThinMaterial, for: .navigationBar)
            .toolbar {
                toolbarContent
            }
            .sheet(isPresented: Binding(
                get: { store.activeSheet == .exportSettings },
                set: { if !$0 { store.activeSheet = nil } }
            )) {
                ExportSheetView(store: store)
            }
            .fileImporter(
                isPresented: $showFileImporter,
                allowedContentTypes: [.image, .movie],
                allowsMultipleSelection: false
            ) { result in
                if case .success(let urls) = result, let url = urls.first {
                    Task { await store.loadMediaURL(url) }
                }
            }
            .alert(
                "Error",
                isPresented: Binding(
                    get: { store.errorMessage != nil },
                    set: { if !$0 { store.errorMessage = nil } }
                ),
                actions: { Button("OK", role: .cancel) {} },
                message: { Text(store.errorMessage ?? "") }
            )
            .onChange(of: pickedItem) { _, newItem in
                guard let newItem else { return }
                pickedItem = nil
                Task { await store.loadPickedItem(newItem) }
            }
            .onOpenURL { url in
                Task { await store.loadMediaURL(url) }
            }
            .sensoryFeedback(.selection, trigger: store.currentStep)
            .sensoryFeedback(.success, trigger: store.didSaveToPhotos)
        }
    }

    private var landingBody: some View {
        VStack(spacing: 24) {
            Spacer()

            VStack(spacing: 16) {
                Image(systemName: "eye.slash.circle.fill")
                    .font(.system(size: 62))
                    .symbolRenderingMode(.hierarchical)
                    .foregroundStyle(.tint)

                Text("OpenCensor")
                    .font(.largeTitle.bold())

                Text("Blur, pixelate, or mask faces and moving objects 100% offline.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                Label("100% Offline • On-Device Apple Vision", systemImage: "lock.shield.fill")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .liquidGlass(in: Capsule())
            }
            .padding(28)
            .frame(maxWidth: 380)
            .liquidGlass(in: RoundedRectangle(cornerRadius: 28, style: .continuous))

            VStack(spacing: 12) {
                PhotosPicker(
                    selection: $pickedItem,
                    matching: .any(of: [.images, .videos]),
                    photoLibrary: .shared()
                ) {
                    Label("Select from Photos", systemImage: "photo.on.rectangle.angled")
                        .font(.headline)
                        .frame(maxWidth: 260)
                        .padding(.vertical, 14)
                }
                .buttonStyle(.plain)
                .foregroundStyle(.primary)
                .liquidGlass(in: Capsule(), interactive: true, tint: .accentColor)

                Button {
                    showFileImporter = true
                } label: {
                    Label("Open from Files", systemImage: "folder")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: 260)
                        .padding(.vertical, 12)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Capsule(), interactive: true)
            }

            if store.isMediaLoading {
                ProgressView("Loading media…")
                    .padding(.top, 8)
            }

            Spacer()
        }
        .padding()
    }

    private var workspaceBody: some View {
        VStack(spacing: 10) {
            VideoViewportView(
                store: store,
                allowSelectionEdit: store.currentStep == .detection,
                onFollowObjectTapped: {
                    store.activeSheet = .followObject
                }
            )
            .frame(maxWidth: .infinity)
            .frame(height: store.isFullscreen ? nil : 260)
            .frame(maxHeight: store.isFullscreen ? .infinity : 260)
            .padding(.horizontal, store.isFullscreen ? 0 : 12)

            if !store.isFullscreen {
                FilmstripTimelineView(store: store)

                if store.currentStep == .detection {
                    DetectionView(store: store)
                } else if store.currentStep == .censoring {
                    CensoringView(store: store)
                }

                Spacer(minLength: 0)
            }
        }
        .padding(.top, 6)
    }

    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
        if store.currentStep != .landing {
            ToolbarItem(placement: .topBarLeading) {
                HStack(spacing: 8) {
                    Button {
                        if store.currentStep == .censoring {
                            store.currentStep = .detection
                        } else {
                            store.returnToLanding()
                        }
                    } label: {
                        Image(systemName: "chevron.backward")
                    }

                    Button {
                        store.undo()
                    } label: {
                        Image(systemName: "arrow.uturn.backward")
                    }
                    .disabled(!store.canUndo)

                    Button {
                        store.redo()
                    } label: {
                        Image(systemName: "arrow.uturn.forward")
                    }
                    .disabled(!store.canRedo)
                }
            }

            ToolbarItem(placement: .topBarTrailing) {
                if store.currentStep == .detection {
                    Button {
                        if store.selectedPersonIds.isEmpty, let detId = store.selectedDetectionPersonId {
                            store.selectedPersonIds = [detId]
                        }
                        store.currentStep = .censoring
                    } label: {
                        Label("Continue", systemImage: "arrow.right")
                            .labelStyle(.titleAndIcon)
                            .font(.subheadline.weight(.semibold))
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                    .disabled(store.displayTracks.isEmpty)
                } else {
                    Button {
                        store.playback.pause()
                        store.activeSheet = .exportSettings
                    } label: {
                        Label("Export", systemImage: "square.and.arrow.up")
                            .labelStyle(.titleAndIcon)
                            .font(.subheadline.weight(.semibold))
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                }
            }
        }
    }

    private var ambientBackdrop: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            RadialGradient(
                colors: [Color.accentColor.opacity(0.20), .clear],
                center: .topLeading,
                startRadius: 20,
                endRadius: 420
            )
            .ignoresSafeArea()
            RadialGradient(
                colors: [Color.cyan.opacity(0.14), .clear],
                center: .bottomTrailing,
                startRadius: 30,
                endRadius: 460
            )
            .ignoresSafeArea()
        }
    }
}
