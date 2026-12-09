import OpenCensorCore
import SwiftUI
import UIKit

/// Shared horizontal circular avatar strip supporting single-selection (`DetectionView`) and multi-selection (`CensoringView`).
public struct AreaAvatarStrip: View {
    private let tracks: [PersonTrack]
    private let thumbnails: [Int: UIImage]
    private let selectedIds: Set<Int>
    private let allowDelete: Bool
    private let onSelect: (PersonTrack) -> Void
    private let onDelete: ((Int) -> Void)?

    public init(
        tracks: [PersonTrack],
        thumbnails: [Int: UIImage],
        selectedIds: Set<Int>,
        allowDelete: Bool = false,
        onSelect: @escaping (PersonTrack) -> Void,
        onDelete: ((Int) -> Void)? = nil
    ) {
        self.tracks = tracks
        self.thumbnails = thumbnails
        self.selectedIds = selectedIds
        self.allowDelete = allowDelete
        self.onSelect = onSelect
        self.onDelete = onDelete
    }

    public var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 12) {
                ForEach(tracks, id: \.personId) { track in
                    let isSelected = selectedIds.contains(track.personId)
                    avatarChip(for: track, isSelected: isSelected)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
        }
    }

    private func avatarChip(for track: PersonTrack, isSelected: Bool) -> some View {
        Button {
            onSelect(track)
        } label: {
            ZStack(alignment: .bottomTrailing) {
                avatarContent(for: track)
                    .frame(width: 56, height: 56)
                    .clipShape(Circle())
                    .overlay {
                        Circle()
                            .strokeBorder(
                                isSelected ? Color.accentColor : .white.opacity(0.28),
                                lineWidth: isSelected ? 2.5 : 1
                            )
                    }
                    .shadow(color: isSelected ? Color.accentColor.opacity(0.35) : .clear, radius: 6)

                if track.config.isCensored {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.system(size: 16))
                        .foregroundStyle(.white, Color.accentColor)
                        .offset(x: 2, y: 2)
                }
            }
        }
        .buttonStyle(.plain)
        .overlay(alignment: .topTrailing) {
            if allowDelete && isSelected, let onDelete {
                Button {
                    onDelete(track.personId)
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 18))
                        .foregroundStyle(.white, Color(.systemRed))
                }
                .buttonStyle(.plain)
                .offset(x: 4, y: -4)
            }
        }
        .accessibilityLabel(track.label)
    }

    @ViewBuilder
    private func avatarContent(for track: PersonTrack) -> some View {
        if let thumb = thumbnails[track.personId] {
            Image(uiImage: thumb)
                .resizable()
                .scaledToFill()
        } else {
            ZStack {
                Color(.secondarySystemFill)
                Image(systemName: track.kind == .region ? "viewfinder" : "person.fill")
                    .font(.title3)
                    .foregroundStyle(.secondary)
            }
        }
    }
}
