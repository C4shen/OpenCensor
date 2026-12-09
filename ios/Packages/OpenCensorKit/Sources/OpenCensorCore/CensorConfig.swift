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
