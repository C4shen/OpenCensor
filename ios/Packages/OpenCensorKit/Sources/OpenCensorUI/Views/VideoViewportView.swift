import AVFoundation
import OpenCensorCore
import SwiftUI
import UIKit

/// Hardware-backed `AVPlayerLayer` host view for `VideoViewportView`.
private struct PlayerLayerRepresentable: UIViewRepresentable {
    let player: AVPlayer

    func makeUIView(context: Context) -> PlayerContainerView {
        let view = PlayerContainerView()
        view.playerLayer.player = player
        view.playerLayer.videoGravity = .resizeAspect
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ uiView: PlayerContainerView, context: Context) {
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
        }
    }

    final class PlayerContainerView: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}

/// Interactive aspect-fitted media viewport supporting live censored video/photo playback,
/// track outline selection/dragging, freehand brush painting, and pipette sampling.
public struct VideoViewportView: View {
    @Bindable private var store: EditorStore
    private let allowSelectionEdit: Bool
    private let onFollowObjectTapped: (() -> Void)?

    @State private var activeStrokePoints: [BrushPoint] = []
    @State private var pipettePosition: CGPoint?

    public init(
        store: EditorStore,
        allowSelectionEdit: Bool,
        onFollowObjectTapped: (() -> Void)? = nil
    ) {
        self.store = store
        self.allowSelectionEdit = allowSelectionEdit
        self.onFollowObjectTapped = onFollowObjectTapped
    }

    public var body: some View {
        GeometryReader { geo in
            let fitted = aspectFittedRect(
                contentSize: store.mediaDisplaySize,
                containerSize: geo.size
            )

            ZStack {
                Color.black

                Group {
                    if store.isImage, let img = store.renderedPhoto ?? store.sourcePhoto {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                    } else {
                        PlayerLayerRepresentable(player: store.playback.player)
                    }
                }
                .frame(width: fitted.width, height: fitted.height)
                .position(x: fitted.midX, y: fitted.midY)

                if store.showOutlines && !store.isDrawingRegion {
                    outlinesOverlay(in: fitted)
                }

                if store.isDrawingRegion {
                    brushOverlay(in: fitted)
                }

                if store.isPipetteActive {
                    pipetteOverlay(in: fitted)
                }

                hudOverlay(in: geo.size)
            }
            .clipShape(RoundedRectangle(cornerRadius: store.isFullscreen ? 0 : 18, style: .continuous))
        }
    }

    @ViewBuilder
    private func outlinesOverlay(in fitted: CGRect) -> some View {
        let ts = store.activeTimestampMs
        let tracks = store.displayTracks
        let selectedDetId = store.selectedDetectionPersonId

        ZStack {
            ForEach(tracks, id: \.personId) { track in
                if let box = track.activeBox(at: ts) {
                    let isSelected = allowSelectionEdit
                        ? (track.personId == selectedDetId)
                        : store.selectedPersonIds.contains(track.personId)
                    let rect = CGRect(
                        x: fitted.minX + CGFloat(box.left) * fitted.width,
                        y: fitted.minY + CGFloat(box.top) * fitted.height,
                        width: max(12, CGFloat(box.width) * fitted.width),
                        height: max(12, CGFloat(box.height) * fitted.height)
                    )
                    let isOval = (track.kind == .region && track.regionShape == .ellipse)
                        || (track.kind == .face && track.config.maskShape == .ellipse)

                    Group {
                        if isOval {
                            Ellipse()
                                .strokeBorder(
                                    isSelected ? Color.accentColor : .white.opacity(0.85),
                                    style: StrokeStyle(lineWidth: isSelected ? 2.5 : 1.5, dash: isSelected ? [] : [5, 4])
                                )
                        } else {
                            RoundedRectangle(cornerRadius: 6, style: .continuous)
                                .strokeBorder(
                                    isSelected ? Color.accentColor : .white.opacity(0.85),
                                    style: StrokeStyle(lineWidth: isSelected ? 2.5 : 1.5, dash: isSelected ? [] : [5, 4])
                                )
                        }
                    }
                    .frame(width: rect.width, height: rect.height)
                    .rotationEffect(.degrees(Double(box.rotationDegrees)))
                    .position(x: rect.midX, y: rect.midY)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if allowSelectionEdit {
                            store.selectedDetectionPersonId = track.personId
                        } else {
                            store.toggleSelection(track.personId)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func brushOverlay(in fitted: CGRect) -> some View {
        let minDim = min(fitted.width, fitted.height)

        Canvas { ctx, _ in
            let allStrokes = store.pendingBrushStrokes + (
                activeStrokePoints.isEmpty ? [] : [
                    RegionBrushStroke(
                        points: activeStrokePoints,
                        brushRadiusNorm: store.brushRadiusNorm,
                        isEraser: store.isBrushEraser
                    )
                ]
            )
            for stroke in allStrokes where !stroke.points.isEmpty {
                var path = Path()
                for (i, pt) in stroke.points.enumerated() {
                    let cgPt = CGPoint(
                        x: fitted.minX + CGFloat(pt.x) * fitted.width,
                        y: fitted.minY + CGFloat(pt.y) * fitted.height
                    )
                    if i == 0 {
                        path.move(to: cgPt)
                    } else {
                        path.addLine(to: cgPt)
                    }
                }
                let lineWidth = max(4, CGFloat(stroke.brushRadiusNorm) * minDim * 2)
                ctx.stroke(
                    path,
                    with: .color(stroke.isEraser ? .red.opacity(0.55) : .accentColor.opacity(0.55)),
                    style: StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round)
                )
            }
        }
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { value in
                    let nx = Float(min(max(0, (value.location.x - fitted.minX) / max(1, fitted.width)), 1))
                    let ny = Float(min(max(0, (value.location.y - fitted.minY) / max(1, fitted.height)), 1))
                    activeStrokePoints.append(BrushPoint(x: nx, y: ny))
                }
                .onEnded { _ in
                    if !activeStrokePoints.isEmpty {
                        store.appendBrushStroke(
                            RegionBrushStroke(
                                points: activeStrokePoints,
                                brushRadiusNorm: store.brushRadiusNorm,
                                isEraser: store.isBrushEraser
                            )
                        )
                    }
                    activeStrokePoints = []
                }
        )
    }

    @ViewBuilder
    private func pipetteOverlay(in fitted: CGRect) -> some View {
        ZStack {
            Color.clear
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            pipettePosition = value.location
                        }
                        .onEnded { value in
                            let nx = Float(min(max(0, (value.location.x - fitted.minX) / max(1, fitted.width)), 1))
                            let ny = Float(min(max(0, (value.location.y - fitted.minY) / max(1, fitted.height)), 1))
                            pipettePosition = nil
                            Task {
                                await store.samplePipette(atNormalized: (nx, ny))
                            }
                        }
                )

            if let pos = pipettePosition {
                Image(systemName: "eyedropper")
                    .font(.title2.weight(.semibold))
                    .padding(10)
                    .liquidGlass(in: Circle())
                    .position(x: pos.x, y: max(32, pos.y - 44))
            }
        }
    }

    @ViewBuilder
    private func hudOverlay(in containerSize: CGSize) -> some View {
        VStack {
            HStack(spacing: 8) {
                if allowSelectionEdit && !store.isImage && store.selectedDetectionTrack != nil,
                   let onFollowObjectTapped {
                    GlassHudButton("Follow object", systemImage: "viewfinder") {
                        onFollowObjectTapped()
                    }
                }

                Spacer()

                GlassHudButton(
                    "Outlines",
                    systemImage: store.showOutlines ? "eye" : "eye.slash",
                    isActive: store.showOutlines
                ) {
                    store.showOutlines.toggle()
                }
            }
            .padding(10)

            Spacer()

            HStack {
                Spacer()
                Button {
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                        store.isFullscreen.toggle()
                    }
                } label: {
                    Image(systemName: store.isFullscreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                        .font(.subheadline.weight(.semibold))
                        .padding(10)
                }
                .buttonStyle(.plain)
                .liquidGlass(in: Circle(), interactive: true)
            }
            .padding(10)
        }
    }

    private func aspectFittedRect(contentSize: CGSize, containerSize: CGSize) -> CGRect {
        let cw = max(1, contentSize.width)
        let ch = max(1, contentSize.height)
        let scale = min(containerSize.width / cw, containerSize.height / ch)
        let w = cw * scale
        let h = ch * scale
        return CGRect(
            x: (containerSize.width - w) * 0.5,
            y: (containerSize.height - h) * 0.5,
            width: w,
            height: h
        )
    }
}
