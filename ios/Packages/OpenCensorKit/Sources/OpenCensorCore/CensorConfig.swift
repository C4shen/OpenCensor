import Foundation

public enum CensorType: String, Sendable, Equatable, Codable, CaseIterable {
    case solidColor = "SOLID_COLOR"
    case blur = "BLUR"
    case mosaic = "MOSAIC"
    case emoji = "EMOJI"
    case customImage = "CUSTOM_PNG"
}

public enum MaskShape: String, Sendable, Equatable, Codable, CaseIterable {
    case ellipse = "ELLIPSE"
    case rectangle = "RECTANGLE"
}

public struct RGBAComponents: Sendable, Equatable, Hashable {
    public var r: Double
    public var g: Double
    public var b: Double
    public var a: Double

    public init(r: Double, g: Double, b: Double, a: Double = 1.0) {
        self.r = r
        self.g = g
        self.b = b
        self.a = a
    }
}

/// Per-track or preset anonymization styling configuration.
public struct CensorConfig: Sendable, Equatable, Codable, Hashable {
    public var isCensored: Bool
    public var censorType: CensorType
    public var maskShape: MaskShape
    public var blurStrength: Float
    public var mosaicSize: Int
    public var solidColorArgb: Int32
    public var safetyMargin: Float
    public var emojiChar: String
    public var customImageUri: String?

    public var rgbaComponents: RGBAComponents {
        let bits = UInt32(bitPattern: solidColorArgb)
        return RGBAComponents(
            r: Double((bits >> 16) & 0xFF) / 255.0,
            g: Double((bits >> 8) & 0xFF) / 255.0,
            b: Double(bits & 0xFF) / 255.0,
            a: Double((bits >> 24) & 0xFF) / 255.0
        )
    }

    public static func argb(r: Double, g: Double, b: Double, a: Double = 1.0) -> Int32 {
        func byte(_ v: Double) -> UInt32 {
            UInt32(min(max((v * 255.0).rounded(), 0), 255))
        }
        let packed = (byte(a) << 24) | (byte(r) << 16) | (byte(g) << 8) | byte(b)
        return Int32(bitPattern: packed)
    }

    public init(
        isCensored: Bool = false,
        censorType: CensorType = .solidColor,
        maskShape: MaskShape = .ellipse,
        blurStrength: Float = 28,
        mosaicSize: Int = 20,
        solidColorArgb: Int32 = Int32(bitPattern: 0xFF000000),
        safetyMargin: Float = 0.30,
        emojiChar: String = "😷",
        customImageUri: String? = nil
    ) {
        self.isCensored = isCensored
        self.censorType = censorType
        self.maskShape = maskShape
        self.blurStrength = blurStrength
        self.mosaicSize = mosaicSize
        self.solidColorArgb = solidColorArgb
        self.safetyMargin = safetyMargin
        self.emojiChar = emojiChar
        self.customImageUri = customImageUri
    }
}

public struct FacePresetDefaults: Sendable, Equatable, Codable, Hashable {
    public var maskShape: MaskShape
    public var safetyMargin: Float

    public init(maskShape: MaskShape = .ellipse, safetyMargin: Float = 0.30) {
        self.maskShape = maskShape
        self.safetyMargin = safetyMargin
    }
}

public struct CensorPreset: Sendable, Equatable, Codable, Identifiable, Hashable {
    public var id: String
    public var name: String
    public var config: CensorConfig
    public var isBuiltIn: Bool
    public var faceDefaults: FacePresetDefaults?

    public init(
        id: String,
        name: String,
        config: CensorConfig,
        isBuiltIn: Bool = false,
        faceDefaults: FacePresetDefaults? = nil
    ) {
        self.id = id
        self.name = name
        self.config = config
        self.isBuiltIn = isBuiltIn
        self.faceDefaults = faceDefaults
    }

    /// Applies visual censor style and applies face geometry defaults only when `track.capabilities.supportsMaskShape` is true.
    public func applied(to track: PersonTrack, currentConfig: CensorConfig) -> CensorConfig {
        var styled = currentConfig
        styled.isCensored = true
        styled.censorType = config.censorType
        styled.blurStrength = config.blurStrength
        styled.mosaicSize = config.mosaicSize
        styled.solidColorArgb = config.solidColorArgb
        styled.emojiChar = config.emojiChar
        styled.customImageUri = config.customImageUri

        let resolvedFace = faceDefaults ?? FacePresetDefaults(
            maskShape: config.maskShape,
            safetyMargin: config.safetyMargin
        )

        if !track.capabilities.supportsMaskShape {
            styled.maskShape = currentConfig.maskShape
            styled.safetyMargin = track.capabilities.usesUniformMargin
                ? currentConfig.safetyMargin
                : resolvedFace.safetyMargin
            return styled
        }

        styled.maskShape = resolvedFace.maskShape
        styled.safetyMargin = resolvedFace.safetyMargin
        return styled
    }

    public static let builtInPresets: [CensorPreset] = [
        CensorPreset(
            id: "builtin_default_blur",
            name: "OpenCensor Classic Blur",
            config: CensorConfig(
                isCensored: true,
                censorType: .blur,
                maskShape: .ellipse,
                blurStrength: 28,
                safetyMargin: 0.30
            ),
            isBuiltIn: true,
            faceDefaults: FacePresetDefaults(maskShape: .ellipse, safetyMargin: 0.30)
        ),
        CensorPreset(
            id: "builtin_face_mosaic",
            name: "Face Pixelate",
            config: CensorConfig(
                isCensored: true,
                censorType: .mosaic,
                maskShape: .ellipse,
                mosaicSize: 18,
                safetyMargin: 0.35
            ),
            isBuiltIn: true,
            faceDefaults: FacePresetDefaults(maskShape: .ellipse, safetyMargin: 0.35)
        ),
        CensorPreset(
            id: "builtin_black_box",
            name: "Solid Blackout Box",
            config: CensorConfig(
                isCensored: true,
                censorType: .solidColor,
                maskShape: .rectangle,
                solidColorArgb: Int32(bitPattern: 0xFF000000),
                safetyMargin: 0.25
            ),
            isBuiltIn: true,
            faceDefaults: FacePresetDefaults(maskShape: .rectangle, safetyMargin: 0.25)
        ),
        CensorPreset(
            id: "builtin_mask_emoji",
            name: "Mask Emoji",
            config: CensorConfig(
                isCensored: true,
                censorType: .emoji,
                maskShape: .ellipse,
                safetyMargin: 0.20,
                emojiChar: "😷"
            ),
            isBuiltIn: true,
            faceDefaults: FacePresetDefaults(maskShape: .ellipse, safetyMargin: 0.20)
        )
    ]
}
