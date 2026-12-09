import SwiftUI

/// Shared Apple HIG sheet scaffold (`NavigationStack` + grouped `Form` + `Cancel`/primary toolbar buttons).
public struct OptionsSheetScaffold<Content: View>: View {
    @Environment(\.dismiss) private var dismiss

    private let title: String
    private let primaryTitle: String
    private let primaryDisabled: Bool
    private let onPrimary: () -> Void
    private let content: Content

    public init(
        title: String,
        primaryTitle: String,
        primaryDisabled: Bool = false,
        onPrimary: @escaping () -> Void,
        @ViewBuilder content: () -> Content
    ) {
        self.title = title
        self.primaryTitle = primaryTitle
        self.primaryDisabled = primaryDisabled
        self.onPrimary = onPrimary
        self.content = content()
    }

    public var body: some View {
        NavigationStack {
            Form {
                content
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(primaryTitle) {
                        onPrimary()
                    }
                    .fontWeight(.semibold)
                    .disabled(primaryDisabled)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(.ultraThinMaterial)
    }
}
