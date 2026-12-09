import OpenCensorCore
import OpenCensorMedia
import SwiftUI

/// Interactive Liquid Glass filmstrip scrubber with play/pause, frame-stepping, and keyframe markers.
public struct FilmstripTimelineView: View {
    @Bindable private var store: EditorStore

    public init(store: EditorStore) {
        self.store = store
    }

    public var body: some View {
        VStack(spacing: 8) {
            if !store.isImage {
                scrubberTrack
                transportBar
            }
        }
    }

    private var scrubberTrack: some View {
        GeometryReader { geo in
            let duration = max(1, store.playback.durationMs)
            let progress = CGFloat(store.playback.positionMs) / CGFloat(duration)
            let knobX = min(max(0, progress * geo.size.width), geo.size.width)

            ZStack(alignment: .leading) {
                HStack(spacing: 0) {
                    if store.filmstrip.isEmpty {
                        Color(.secondarySystemFill)
                    } else {
                        ForEach(Array(store.filmstrip.enumerated()), id: \.offset) { _, thumb in
                            Image(uiImage: thumb.image)
                                .resizable()
                                .scaledToFill()
                                .frame(width: geo.size.width / CGFloat(store.filmstrip.count), height: geo.size.height)
                                .clipped()
                        }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(.white.opacity(0.25), lineWidth: 0.75)
                }

                // Keyframe diamonds for currently selected track in Detection view
                if store.currentStep == .detection, let track = store.selectedDetectionTrack {
                    ForEach(Array(track.detections.enumerated()), id: \.offset) { _, det in
                        let kx = CGFloat(det.timestampMs) / CGFloat(duration) * geo.size.width
                        RoundedRectangle(cornerRadius: 1.5)
                            .fill(Color.accentColor)
                            .frame(width: 7, height: 7)
                            .rotationEffect(.degrees(45))
                            .position(x: min(max(4, kx), geo.size.width - 4), y: geo.size.height - 6)
                    }
                }

                Capsule()
                    .fill(.white)
                    .frame(width: 3, height: geo.size.height + 6)
                    .shadow(color: .black.opacity(0.45), radius: 2)
                    .position(x: min(max(2, knobX), geo.size.width - 2), y: geo.size.height * 0.5)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        let ratio = min(max(0, value.location.x / max(1, geo.size.width)), 1)
                        let targetMs = Int64((Double(ratio) * Double(duration)).rounded())
                        store.playback.pause()
                        store.playback.seek(toMs: targetMs)
                    }
            )
        }
        .frame(height: 44)
        .padding(.horizontal, 14)
    }

    private var transportBar: some View {
        HStack {
            Text("\(formatMs(store.playback.positionMs)) / \(formatMs(store.playback.durationMs))")
                .font(.caption.weight(.semibold).monospacedDigit())
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .liquidGlass(in: Capsule())

            Spacer()

            HStack(spacing: 12) {
                Button {
                    store.playback.stepFrames(-1)
                } label: {
                    Image(systemName: "backward.frame.fill")
                        .font(.subheadline)
                        .padding(9)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Circle(), interactive: true)

                Button {
                    store.playback.togglePlayPause()
                } label: {
                    Image(systemName: store.playback.isPlaying ? "pause.fill" : "play.fill")
                        .font(.body.weight(.semibold))
                        .padding(12)
                }
                .buttonStyle(.plain)
                .foregroundStyle(.primary)
                .liquidGlass(in: Circle(), interactive: true, tint: .accentColor)

                Button {
                    store.playback.stepFrames(1)
                } label: {
                    Image(systemName: "forward.frame.fill")
                        .font(.subheadline)
                        .padding(9)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Circle(), interactive: true)
            }

            Spacer()

            // Symmetry spacer matching timecode pill
            Color.clear.frame(width: 72, height: 1)
        }
        .padding(.horizontal, 14)
    }

    private func formatMs(_ ms: Int64) -> String {
        let totalSec = max(0, Int(ms / 1000))
        let m = totalSec / 60
        let s = totalSec % 60
        return String(format: "%d:%02d", m, s)
    }
}
