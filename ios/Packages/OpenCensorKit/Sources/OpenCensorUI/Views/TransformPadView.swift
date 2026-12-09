import OpenCensorCore
import SwiftUI

/// Precision Liquid Glass trackpad supporting 1-finger move, 2-finger pinch scale, and 2-finger twist rotate.
public struct TransformPadView: View {
    @Bindable private var store: EditorStore

    @State private var lastTranslation: CGSize = .zero
    @State private var lastMagnification: CGFloat = 1.0
    @State private var lastAngle: Angle = .zero
    @State private var isGestureActive = false

    public init(store: EditorStore) {
        self.store = store
    }

    public var body: some View {
        VStack(spacing: 10) {
            if let track = store.selectedDetectionTrack {
                keyframeBar(for: track)
                padSurface
            } else {
                Text("Tap \"Detect Faces\" or \"+ Add\" to add an area, or select an area above.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(24)
                    .frame(maxWidth: .infinity)
                    .liquidGlass(in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .padding(.horizontal, 16)
            }
        }
    }

    private func keyframeBar(for track: PersonTrack) -> some View {
        let ts = store.activeTimestampMs
        let hasKf = track.hasKeyframe(at: ts)
        let prevKf = track.previousKeyframeTimestamp(before: ts)
        let nextKf = track.nextKeyframeTimestamp(after: ts)

        return HStack(spacing: 10) {
            if !store.isImage {
                Button {
                    if let prevKf {
                        store.playback.pause()
                        store.playback.seek(toMs: prevKf)
                    }
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.caption.weight(.bold))
                        .padding(8)
                }
                .buttonStyle(.plain)
                .disabled(prevKf == nil)
                .opacity(prevKf == nil ? 0.35 : 1)
                .liquidGlass(in: Circle(), interactive: true)
            }

            Button {
                store.toggleKeyframeAtPlayhead()
            } label: {
                Label(
                    hasKf ? "Delete Keyframe" : "Add Keyframe",
                    systemImage: hasKf ? "trash" : "diamond.fill"
                )
                .font(.caption.weight(.semibold))
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
            }
            .buttonStyle(.plain)
            .foregroundStyle(hasKf ? Color.red : Color.accentColor)
            .liquidGlass(in: Capsule(), interactive: true, tint: hasKf ? .red : .accentColor)

            if !store.isImage {
                Button {
                    if let nextKf {
                        store.playback.pause()
                        store.playback.seek(toMs: nextKf)
                    }
                } label: {
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.bold))
                        .padding(8)
                }
                .buttonStyle(.plain)
                .disabled(nextKf == nil)
                .opacity(nextKf == nil ? 0.35 : 1)
                .liquidGlass(in: Circle(), interactive: true)
            }
        }
    }

    private var padSurface: some View {
        GeometryReader { geo in
            ZStack {
                VStack(spacing: 8) {
                    Image(systemName: "arrow.up.and.down.and.arrow.left.and.right")
                        .font(.title2)
                        .foregroundStyle(.secondary)
                    Text("Drag to move • Pinch to scale • Twist to rotate")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .liquidGlass(in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .simultaneously(with: MagnifyGesture())
                    .simultaneously(with: RotateGesture())
                    .onChanged { value in
                        if !isGestureActive {
                            isGestureActive = true
                            store.beginTransformGesture()
                        }

                        var dx: Float = 0
                        var dy: Float = 0
                        if let drag = value.first?.first {
                            dx = Float((drag.translation.width - lastTranslation.width) / max(120, geo.size.width))
                            dy = Float((drag.translation.height - lastTranslation.height) / max(120, geo.size.height))
                            lastTranslation = drag.translation
                        }

                        var scaleFactor: Float = 1.0
                        if let mag = value.first?.second {
                            scaleFactor = Float(mag.magnification / max(0.05, lastMagnification))
                            lastMagnification = mag.magnification
                        }

                        var dDeg: Float = 0
                        if let rot = value.second {
                            dDeg = Float((rot.rotation - lastAngle).degrees)
                            lastAngle = rot.rotation
                        }

                        if abs(dx) > 0.0001 || abs(dy) > 0.0001 || abs(scaleFactor - 1) > 0.001 || abs(dDeg) > 0.05 {
                            store.applyTransformGesture(
                                dxNorm: dx,
                                dyNorm: dy,
                                scaleX: scaleFactor,
                                scaleY: scaleFactor,
                                dRotationDeg: dDeg
                            )
                        }
                    }
                    .onEnded { _ in
                        lastTranslation = .zero
                        lastMagnification = 1.0
                        lastAngle = .zero
                        isGestureActive = false
                        store.endTransformGesture()
                    }
            )
        }
        .frame(minHeight: 140, maxHeight: 200)
        .padding(.horizontal, 16)
    }
}
