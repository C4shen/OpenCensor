import OpenCensorCore
import PhotosUI
import SwiftUI
import UIKit

/// Step 2: Multi-area Liquid Glass censoring controls, built-in/custom presets, color picker + pipette, and emoji/image styling.
public struct CensoringView: View {
    @Bindable private var store: EditorStore
    @State private var presetNameInput = ""
    @State private var customPhotoItem: PhotosPickerItem?

    private static let emojiChoices = ["😷", "😎", "😶", "🤐", "🤖", "🎭", "🐱", "⬛"]
    private static let curatedSwatches: [Int32] = [
        CensorConfig.argb(r: 0, g: 0, b: 0),
        CensorConfig.argb(r: 1, g: 1, b: 1),
        CensorConfig.argb(r: 0.18, g: 0.20, b: 0.24),
        CensorConfig.argb(r: 0.56, g: 0.58, b: 0.62),
        CensorConfig.argb(r: 0.88, g: 0.20, b: 0.20)
    ]

    public init(store: EditorStore) {
        self.store = store
    }

    public var body: some View {
        VStack(spacing: 12) {
            selectionHeader

            AreaAvatarStrip(
                tracks: store.displayTracks,
                thumbnails: store.thumbnailsByPersonId,
                selectedIds: store.selectedPersonIds,
                allowDelete: false,
                onSelect: { track in
                    store.toggleSelection(track.personId)
                }
            )

            PresetChipBar(
                presets: store.presets,
                activePresetId: store.activePresetId,
                hasSelection: !store.selectedPersonIds.isEmpty,
                onSaveTapped: {
                    presetNameInput = ""
                    store.activeSheet = .savePreset
                },
                onApplyPreset: { preset in
                    store.applyPreset(preset)
                },
                onDeletePreset: { id in
                    store.deleteCustomPreset(id: id)
                }
            )

            if let agreement = store.selectionAgreement {
                controlsPanel(agreement: agreement)
            } else {
                Text("Select an area above (or tap an outline on the video) to configure its censor style.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(22)
                    .frame(maxWidth: .infinity)
                    .liquidGlass(in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .padding(.horizontal, 16)
            }
        }
        .alert("Save Custom Preset", isPresented: Binding(
            get: { store.activeSheet == .savePreset },
            set: { if !$0 { store.activeSheet = nil } }
        )) {
            TextField("Preset name", text: $presetNameInput)
            Button("Save") {
                store.saveCustomPreset(name: presetNameInput)
            }
            Button("Cancel", role: .cancel) {}
        }
        .onChange(of: customPhotoItem) { _, newItem in
            guard let newItem else { return }
            Task {
                if let data = try? await newItem.loadTransferable(type: Data.self) {
                    let tempURL = FileManager.default.temporaryDirectory
                        .appendingPathComponent("opencensor-sticker-\(UUID().uuidString).png")
                    try? data.write(to: tempURL, options: [.atomic])
                    store.updateSelectedConfig { cfg, _ in
                        cfg.isCensored = true
                        cfg.censorType = .customImage
                        cfg.customImageUri = tempURL.path
                    }
                }
            }
        }
    }

    private var selectionHeader: some View {
        HStack(spacing: 8) {
            HStack(spacing: 6) {
                Text("Areas")
                    .font(.headline)
                Text("\(store.activeCensoredCount)/\(store.displayTracks.count)")
                    .font(.caption.weight(.bold).monospacedDigit())
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .liquidGlass(in: Capsule())
            }

            Spacer()

            Button("In picture") {
                store.selectAllInFrame()
            }
            .font(.caption.weight(.semibold))
            .buttonStyle(.plain)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .liquidGlass(in: Capsule(), interactive: true)

            Button("All") {
                store.selectAllTracks()
            }
            .font(.caption.weight(.semibold))
            .buttonStyle(.plain)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .liquidGlass(in: Capsule(), interactive: true)

            Button("Clear") {
                store.clearSelection()
            }
            .font(.caption.weight(.semibold))
            .buttonStyle(.plain)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .liquidGlass(in: Capsule(), interactive: true)
        }
        .padding(.horizontal, 16)
    }

    private func controlsPanel(agreement: SelectionAgreement) -> some View {
        ScrollView {
            VStack(spacing: 14) {
                // Censoring ON / OFF
                HStack(spacing: 10) {
                    censorStateButton(title: "None", systemImage: "nosign", active: agreement.commonCensored == false) {
                        store.updateSelectedConfig { cfg, _ in cfg.isCensored = false }
                    }
                    censorStateButton(title: "Active", systemImage: "viewfinder", active: agreement.commonCensored == true) {
                        store.updateSelectedConfig { cfg, _ in cfg.isCensored = true }
                    }
                }

                // Mask Shape (only for tracks supporting shape)
                if agreement.anySupportsShape {
                    Picker("Mask Shape", selection: Binding(
                        get: { agreement.commonMaskShape ?? agreement.representative.maskShape },
                        set: { shape in
                            store.updateSelectedConfig { cfg, track in
                                if track.capabilities.supportsMaskShape {
                                    cfg.maskShape = shape
                                }
                            }
                        }
                    )) {
                        Text("Oval").tag(MaskShape.ellipse)
                        Text("Box").tag(MaskShape.rectangle)
                    }
                    .pickerStyle(.segmented)
                }

                // Safety Margin
                let marginVal = agreement.representative.safetyMargin
                LabeledSliderRow(
                    "Safety Margin",
                    valueText: "\(Int((marginVal * 100).rounded()))%",
                    value: Binding(
                        get: { Double(marginVal) },
                        set: { newVal in
                            store.updateSelectedConfig { cfg, _ in
                                cfg.safetyMargin = Float(newVal)
                            }
                        }
                    ),
                    in: -0.25...1.0,
                    step: 0.05
                )

                // Censor Type chips
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        censorTypeChip("Solid", systemImage: "paintpalette", type: .solidColor, agreement: agreement)
                        censorTypeChip("Blur", systemImage: "drop.fill", type: .blur, agreement: agreement)
                        censorTypeChip("Mosaic", systemImage: "square.grid.3x3.fill", type: .mosaic, agreement: agreement)
                        censorTypeChip("Emoji", systemImage: "face.smiling", type: .emoji, agreement: agreement)
                        censorTypeChip("Image", systemImage: "photo", type: .customImage, agreement: agreement)
                    }
                }

                // Type-specific parameters
                censorStyleParameters(for: agreement)
            }
            .padding(16)
            .liquidGlass(in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(.horizontal, 16)
        }
    }

    private func censorStateButton(
        title: String,
        systemImage: String,
        active: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Label(title, systemImage: systemImage)
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
        }
        .buttonStyle(.plain)
        .foregroundStyle(active ? Color.accentColor : .primary)
        .liquidGlass(in: Capsule(), interactive: true, tint: active ? .accentColor : nil)
    }

    private func censorTypeChip(
        _ title: String,
        systemImage: String,
        type: CensorType,
        agreement: SelectionAgreement
    ) -> some View {
        let isSelected = agreement.commonCensorType == type
        return Button {
            store.updateSelectedConfig { cfg, _ in
                cfg.isCensored = true
                cfg.censorType = type
            }
        } label: {
            Label(title, systemImage: systemImage)
                .font(.caption.weight(.semibold))
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
        }
        .buttonStyle(.plain)
        .foregroundStyle(isSelected ? Color.accentColor : .primary)
        .liquidGlass(in: Capsule(), interactive: true, tint: isSelected ? .accentColor : nil)
    }

    @ViewBuilder
    private func censorStyleParameters(for agreement: SelectionAgreement) -> some View {
        switch agreement.commonCensorType ?? agreement.representative.censorType {
        case .blur:
            let blur = agreement.representative.blurStrength
            LabeledSliderRow(
                "Blur Strength",
                valueText: "\(Int(blur.rounded())) px",
                value: Binding(
                    get: { Double(blur) },
                    set: { val in
                        store.updateSelectedConfig { cfg, _ in cfg.blurStrength = Float(val) }
                    }
                ),
                in: 4...64,
                step: 2
            )

        case .mosaic:
            let mosaic = agreement.representative.mosaicSize
            LabeledSliderRow(
                "Mosaic Size",
                valueText: "\(mosaic) px",
                value: Binding(
                    get: { Double(mosaic) },
                    set: { val in
                        store.updateSelectedConfig { cfg, _ in cfg.mosaicSize = Int(val.rounded()) }
                    }
                ),
                in: 4...64,
                step: 2
            )

        case .solidColor:
            let rgba = agreement.representative.rgbaComponents
            HStack(spacing: 12) {
                ColorPicker(
                    "",
                    selection: Binding(
                        get: { Color(red: rgba.r, green: rgba.g, blue: rgba.b, opacity: rgba.a) },
                        set: { newColor in
                            let ui = UIColor(newColor)
                            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 1
                            ui.getRed(&r, green: &g, blue: &b, alpha: &a)
                            let argb = CensorConfig.argb(r: Double(r), g: Double(g), b: Double(b), a: Double(a))
                            store.updateSelectedConfig { cfg, _ in
                                cfg.isCensored = true
                                cfg.censorType = .solidColor
                                cfg.solidColorArgb = argb
                            }
                        }
                    ),
                    supportsOpacity: false
                )
                .labelsHidden()

                Button {
                    store.isPipetteActive.toggle()
                } label: {
                    Image(systemName: "eyedropper")
                        .padding(9)
                }
                .buttonStyle(.plain)
                .foregroundStyle(store.isPipetteActive ? Color.accentColor : .primary)
                .liquidGlass(in: Circle(), interactive: true, tint: store.isPipetteActive ? .accentColor : nil)

                Spacer()

                ForEach(Self.curatedSwatches, id: \.self) { argb in
                    let swatch = CensorConfig(solidColorArgb: argb).rgbaComponents
                    let isChosen = agreement.commonSolidColorArgb == argb
                    Button {
                        store.isPipetteActive = false
                        store.updateSelectedConfig { cfg, _ in
                            cfg.isCensored = true
                            cfg.censorType = .solidColor
                            cfg.solidColorArgb = argb
                        }
                    } label: {
                        Circle()
                            .fill(Color(red: swatch.r, green: swatch.g, blue: swatch.b))
                            .frame(width: 28, height: 28)
                            .overlay {
                                Circle()
                                    .strokeBorder(isChosen ? Color.accentColor : .white.opacity(0.45), lineWidth: isChosen ? 2.5 : 1)
                            }
                    }
                    .buttonStyle(.plain)
                }
            }

        case .emoji:
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(Self.emojiChoices, id: \.self) { emoji in
                        let isSelected = agreement.representative.emojiChar == emoji
                        Button {
                            store.updateSelectedConfig { cfg, _ in
                                cfg.isCensored = true
                                cfg.censorType = .emoji
                                cfg.emojiChar = emoji
                            }
                        } label: {
                            Text(emoji)
                                .font(.title2)
                                .padding(8)
                        }
                        .buttonStyle(.plain)
                        .liquidGlass(in: Circle(), interactive: true, tint: isSelected ? .accentColor : nil)
                    }
                }
            }

        case .customImage:
            PhotosPicker(
                selection: $customPhotoItem,
                matching: .images,
                photoLibrary: .shared()
            ) {
                Label("Choose Overlay Image", systemImage: "photo.badge.plus")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
            }
            .buttonStyle(.plain)
            .liquidGlass(in: Capsule(), interactive: true, tint: .accentColor)
        }
    }
}
