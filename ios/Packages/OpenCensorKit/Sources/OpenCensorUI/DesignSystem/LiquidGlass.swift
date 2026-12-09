import SwiftUI

/// Specular, frosted-glass modifier inspired by Apple's Liquid Glass design language.
/// Uses native `.glassEffect` on iOS 26+ and a crisp multi-layered translucent material fallback on iOS 17–18.
public struct LiquidGlassModifier<S: InsettableShape>: ViewModifier {
    private let shape: S
    private let interactive: Bool
    private let tintColor: Color?

    public init(shape: S, interactive: Bool = false, tintColor: Color? = nil) {
        self.shape = shape
        self.interactive = interactive
        self.tintColor = tintColor
    }

    public func body(content: Content) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            content
                .glassEffect(
                    {
                        var glass = Glass.regular
                        if let tintColor {
                            glass = glass.tint(tintColor)
                        }
                        if interactive {
                            glass = glass.interactive()
                        }
                        return glass
                    }(),
                    in: shape
                )
        } else {
            fallbackGlass(content)
        }
        #else
        fallbackGlass(content)
        #endif
    }

    @ViewBuilder
    private func fallbackGlass(_ content: Content) -> some View {
        content
            .background {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    if let tintColor {
                        shape.fill(tintColor.opacity(0.16))
                    }
                    shape.fill(
                        LinearGradient(
                            colors: [
                                .white.opacity(0.24),
                                .white.opacity(0.05),
                                .clear
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                    )
                }
            }
            .overlay {
                shape.strokeBorder(
                    LinearGradient(
                        colors: [
                            .white.opacity(0.55),
                            .white.opacity(0.18),
                            .white.opacity(0.08),
                            .white.opacity(0.28)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 0.75
                )
            }
            .clipShape(shape)
            .shadow(color: .black.opacity(0.18), radius: 14, x: 0, y: 6)
    }
}

public extension View {
    func liquidGlass<S: InsettableShape>(
        in shape: S = Capsule(),
        interactive: Bool = false,
        tint: Color? = nil
    ) -> some View {
        modifier(LiquidGlassModifier(shape: shape, interactive: interactive, tintColor: tint))
    }
}

/// Reusable floating Liquid Glass pill button for HUD actions over video (`Outlines`, `Follow object`, `Fullscreen`).
public struct GlassHudButton: View {
    private let title: String
    private let systemImage: String
    private let isActive: Bool
    private let action: () -> Void

    public init(
        _ title: String,
        systemImage: String,
        isActive: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.systemImage = systemImage
        self.isActive = isActive
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Label(title, systemImage: systemImage)
                .font(.subheadline.weight(.semibold))
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
        }
        .buttonStyle(.plain)
        .foregroundStyle(isActive ? Color.accentColor : .primary)
        .liquidGlass(in: Capsule(), interactive: true, tint: isActive ? .accentColor : nil)
    }
}

/// Reusable slider row with tabular numeric badge shared across Blur, Mosaic, Margin, Sensitivity, and Quality controls.
public struct LabeledSliderRow: View {
    private let title: String
    private let valueText: String
    @Binding private var value: Double
    private let range: ClosedRange<Double>
    private let step: Double

    public init(
        _ title: String,
        valueText: String,
        value: Binding<Double>,
        in range: ClosedRange<Double>,
        step: Double = 1
    ) {
        self.title = title
        self.valueText = valueText
        self._value = value
        self.range = range
        self.step = step
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title)
                    .font(.subheadline.weight(.medium))
                Spacer()
                Text(valueText)
                    .font(.caption.weight(.semibold).monospacedDigit())
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .liquidGlass(in: Capsule())
            }
            Slider(value: $value, in: range, step: step)
        }
    }
}
