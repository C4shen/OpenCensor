import OpenCensorCore
import SwiftUI

/// Horizontal Liquid Glass preset strip with `+ Save` trigger and context-menu deletion for user presets.
public struct PresetChipBar: View {
    private let presets: [CensorPreset]
    private let activePresetId: String?
    private let hasSelection: Bool
    private let onSaveTapped: () -> Void
    private let onApplyPreset: (CensorPreset) -> Void
    private let onDeletePreset: (String) -> Void

    public init(
        presets: [CensorPreset],
        activePresetId: String?,
        hasSelection: Bool,
        onSaveTapped: @escaping () -> Void,
        onApplyPreset: @escaping (CensorPreset) -> Void,
        onDeletePreset: @escaping (String) -> Void
    ) {
        self.presets = presets
        self.activePresetId = activePresetId
        self.hasSelection = hasSelection
        self.onSaveTapped = onSaveTapped
        self.onApplyPreset = onApplyPreset
        self.onDeletePreset = onDeletePreset
    }

    public var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Button(action: onSaveTapped) {
                    Label("Save Preset", systemImage: "plus")
                        .font(.caption.weight(.semibold))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                }
                .buttonStyle(.plain)
                .disabled(!hasSelection)
                .opacity(hasSelection ? 1 : 0.45)
                .liquidGlass(in: Capsule(), interactive: true)

                ForEach(presets) { preset in
                    let isSelected = preset.id == activePresetId
                    Button {
                        onApplyPreset(preset)
                    } label: {
                        Text(preset.name)
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.plain)
                    .disabled(!hasSelection)
                    .opacity(hasSelection ? 1 : 0.5)
                    .foregroundStyle(isSelected ? Color.accentColor : .primary)
                    .liquidGlass(in: Capsule(), interactive: true, tint: isSelected ? .accentColor : nil)
                    .contextMenu {
                        if !preset.isBuiltIn {
                            Button(role: .destructive) {
                                onDeletePreset(preset.id)
                            } label: {
                                Label("Delete Preset", systemImage: "trash")
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 4)
        }
    }
}
