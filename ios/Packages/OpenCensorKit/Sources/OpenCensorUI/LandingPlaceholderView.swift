import OpenCensorCore
import OpenCensorMedia
import OpenCensorPersistence
import OpenCensorVision
import PhotosUI
import SwiftUI
import UIKit

/// Liquid Glass landing screen used to launch photo/video selection cleanly on iOS 17+.
public struct LandingPlaceholderView: View {
    @State private var selectedItem: PhotosPickerItem?
    @State private var statusText: String?

    public init() {}

    public var body: some View {
        NavigationStack {
            ZStack {
                ambientBackdrop

                VStack(spacing: 24) {
                    Spacer()

                    VStack(spacing: 16) {
                        Image(systemName: "eye.slash.circle.fill")
                            .font(.system(size: 60))
                            .symbolRenderingMode(.hierarchical)
                            .foregroundStyle(.tint)

                        Text("OpenCensor")
                            .font(.largeTitle.bold())

                        Text("Blur, pixelate, or mask faces and moving objects 100% offline.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)

                        Label("100% Offline • On-Device", systemImage: "lock.shield.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .liquidGlass(in: Capsule())
                    }
                    .padding(28)
                    .frame(maxWidth: 380)
                    .liquidGlass(in: RoundedRectangle(cornerRadius: 28, style: .continuous))

                    PhotosPicker(
                        selection: $selectedItem,
                        matching: .any(of: [.images, .videos]),
                        photoLibrary: .shared()
                    ) {
                        Label("Select Photo or Video", systemImage: "photo.on.rectangle.angled")
                            .font(.headline)
                            .padding(.horizontal, 22)
                            .padding(.vertical, 14)
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.primary)
                    .liquidGlass(in: Capsule(), interactive: true, tint: .accentColor)

                    if let statusText {
                        Text(statusText)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .liquidGlass(in: Capsule())
                    }

                    Spacer()
                }
                .padding()
            }
            .navigationTitle("OpenCensor")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.ultraThinMaterial, for: .navigationBar)
        }
        .onChange(of: selectedItem) { _, newItem in
            guard let newItem else {
                statusText = nil
                return
            }
            let typeList = newItem.supportedContentTypes.map(\.identifier).joined(separator: ", ")
            statusText = "Ready: \(typeList.isEmpty ? "media item" : typeList)"
        }
    }

    private var ambientBackdrop: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            RadialGradient(
                colors: [Color.accentColor.opacity(0.24), .clear],
                center: .topLeading,
                startRadius: 20,
                endRadius: 420
            )
            .ignoresSafeArea()
            RadialGradient(
                colors: [Color.cyan.opacity(0.16), .clear],
                center: .bottomTrailing,
                startRadius: 30,
                endRadius: 460
            )
            .ignoresSafeArea()
        }
    }
}
