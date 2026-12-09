import OpenCensorCore
import SwiftUI

/// Native Apple HIG export configuration, live progress, Photos save, and Share sheet.
public struct ExportSheetView: View {
    @Environment(\.dismiss) private var dismiss
    @Bindable private var store: EditorStore

    public init(store: EditorStore) {
        self.store = store
    }

    public var body: some View {
        NavigationStack {
            Group {
                if store.isExporting {
                    exportingProgressBody
                } else if let shareURL = store.exportedShareURL {
                    exportCompleteBody(shareURL: shareURL)
                } else {
                    exportSettingsForm
                }
            }
            .navigationTitle(store.isImage ? "Export Photo" : "Export Video")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(store.isExporting ? "Cancel" : "Close") {
                        if store.isExporting {
                            store.cancelExport()
                        }
                        dismiss()
                    }
                }
                if !store.isExporting && store.exportedShareURL == nil {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Export") {
                            store.runExport()
                        }
                        .fontWeight(.semibold)
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(.ultraThinMaterial)
    }

    private var exportSettingsForm: some View {
        Form {
            Section {
                Picker("Quality", selection: Binding(
                    get: { store.exportOptions.matchedPreset(isImage: store.isImage) ?? .high },
                    set: { preset in
                        store.exportOptions = store.exportOptions.applying(preset, isImage: store.isImage)
                    }
                )) {
                    Text("Compact").tag(ExportQualityPreset.compact)
                    Text("Balanced").tag(ExportQualityPreset.balanced)
                    Text("High").tag(ExportQualityPreset.high)
                }
                .pickerStyle(.segmented)
            } header: {
                Text("Quality")
            } footer: {
                Text(summaryLine)
                    .font(.caption.monospacedDigit())
            }

            if !store.isImage {
                Section {
                    Toggle("Keep original audio", isOn: $store.keepAudio)
                }
            }

            Section {
                DisclosureGroup("Advanced options") {
                    if store.isImage {
                        Picker("Format", selection: $store.exportOptions.imageFormat) {
                            Text("JPEG").tag(ExportImageFormat.jpeg)
                            Text("PNG (Lossless)").tag(ExportImageFormat.png)
                        }
                        if store.exportOptions.imageFormat == .jpeg {
                            LabeledSliderRow(
                                "JPEG Quality",
                                valueText: "\(store.exportOptions.imageJpegQuality)%",
                                value: Binding(
                                    get: { Double(store.exportOptions.imageJpegQuality) },
                                    set: { store.exportOptions.imageJpegQuality = Int($0.rounded()) }
                                ),
                                in: Double(ExportOptions.minImageQuality)...Double(ExportOptions.maxImageQuality),
                                step: 5
                            )
                        }
                        Picker("Resolution", selection: $store.exportOptions.imageResolutionCap) {
                            Text("Original").tag(ExportImageResolutionCap.original)
                            Text("2048 px").tag(ExportImageResolutionCap.p2048)
                            Text("1080 px").tag(ExportImageResolutionCap.p1080)
                        }
                    } else {
                        Picker("Codec", selection: $store.exportOptions.videoCodec) {
                            Text("H.264").tag(ExportVideoCodec.h264)
                            Text("HEVC (H.265)").tag(ExportVideoCodec.hevc)
                        }
                        Picker("Resolution", selection: $store.exportOptions.videoResolutionCap) {
                            Text("Original").tag(ExportVideoResolutionCap.original)
                            Text("4K").tag(ExportVideoResolutionCap.p2160)
                            Text("1440p").tag(ExportVideoResolutionCap.p1440)
                            Text("1080p").tag(ExportVideoResolutionCap.p1080)
                            Text("720p").tag(ExportVideoResolutionCap.p720)
                        }
                        LabeledSliderRow(
                            "Bitrate",
                            valueText: "\(store.exportOptions.videoBitrateMbps) Mbps",
                            value: Binding(
                                get: { Double(store.exportOptions.videoBitrateMbps) },
                                set: { store.exportOptions.videoBitrateBps = Int($0.rounded()) * 1_000_000 }
                            ),
                            in: Double(ExportOptions.minVideoBitrateMbps)...Double(ExportOptions.maxVideoBitrateMbps),
                            step: 1
                        )
                    }
                }
            }
        }
    }

    private var exportingProgressBody: some View {
        VStack(spacing: 18) {
            Spacer()
            ProgressView(value: Double(store.exportProgress))
                .progressViewStyle(.linear)
                .padding(.horizontal, 36)
            Text("Exporting offline… \(Int((store.exportProgress * 100).rounded()))%")
                .font(.headline.monospacedDigit())
            Text("100% processed locally on your iPhone")
                .font(.caption)
                .foregroundStyle(.secondary)
            Spacer()
        }
    }

    private func exportCompleteBody(shareURL: URL) -> some View {
        VStack(spacing: 20) {
            Spacer()
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 56))
                .foregroundStyle(.green)

            Text("Export Complete")
                .font(.title2.bold())

            Text(store.didSaveToPhotos ? "Saved to your Photo Library." : "Ready to save to Photos or share.")
                .font(.subheadline)
                .foregroundStyle(.secondary)

            HStack(spacing: 12) {
                Button {
                    Task { await store.saveExportToPhotos() }
                } label: {
                    Label(store.didSaveToPhotos ? "Saved" : "Save to Photos", systemImage: "square.and.arrow.down")
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                }
                .buttonStyle(.plain)
                .disabled(store.didSaveToPhotos)
                .liquidGlass(in: Capsule(), interactive: true, tint: .accentColor)

                ShareLink(item: shareURL) {
                    Label("Share", systemImage: "square.and.arrow.up")
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Capsule(), interactive: true)
            }
            .padding(.horizontal, 24)

            Spacer()
        }
    }

    private var summaryLine: String {
        if store.isImage {
            let cap = store.exportOptions.imageResolutionCap == .original ? "Original" : "\(store.exportOptions.imageResolutionCap.rawValue)px"
            return "\(cap) • \(store.exportOptions.imageFormat.rawValue.uppercased())"
        } else {
            let cap = store.exportOptions.videoResolutionCap == .original ? "Original" : "\(store.exportOptions.videoResolutionCap.rawValue)p"
            let estMb = store.exportOptions.estimatedVideoSizeMb(
                durationMs: store.playback.durationMs,
                includeAudio: store.keepAudio
            )
            let codecLabel = store.exportOptions.videoCodec == .hevc ? "HEVC" : "H.264"
            return String(format: "%@ • %d Mbps • %@ • Est. ~%.1f MB", cap, store.exportOptions.videoBitrateMbps, codecLabel, estMb)
        }
    }
}
