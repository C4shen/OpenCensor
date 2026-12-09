import OpenCensorCore
import OpenCensorMedia
import OpenCensorPersistence
import OpenCensorVision
import PhotosUI
import SwiftUI

/// Initial iOS 17+ landing shell used in Phase 0 to verify Apple HIG presentation, PhotosPicker
/// access, and sideloading end-to-end before adding the full editor screens.
public struct LandingPlaceholderView: View {
    @State private var selectedItem: PhotosPickerItem?
    @State private var statusText: String?

    public init() {}

    public var body: some View {
        NavigationStack {
            ContentUnavailableView {
                Label("OpenCensor", systemImage: "eye.slash.circle.fill")
            } description: {
                Text("100% offline photo & video redaction. Nothing leaves your iPhone.")
            } actions: {
                PhotosPicker(
                    selection: $selectedItem,
                    matching: .any(of: [.images, .videos]),
                    photoLibrary: .shared()
                ) {
                    Label("Select Photo or Video", systemImage: "photo.on.rectangle.angled")
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)

                if let statusText {
                    Text(statusText)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.top, 8)
                }
            }
            .navigationTitle("OpenCensor")
            .navigationBarTitleDisplayMode(.inline)
        }
        .onChange(of: selectedItem) { _, newItem in
            guard let newItem else {
                statusText = nil
                return
            }
            let typeList = newItem.supportedContentTypes.map(\.identifier).joined(separator: ", ")
            statusText = "Selected media item (\(typeList.isEmpty ? "media" : typeList)) ready."
        }
    }
}
