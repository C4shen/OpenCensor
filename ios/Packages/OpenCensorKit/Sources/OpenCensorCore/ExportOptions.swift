import Foundation

public enum ExportQualityPreset: String, Sendable, Equatable, Codable, CaseIterable {
    case compact = "COMPACT"
    case balanced = "BALANCED"
    case high = "HIGH"
}

public enum ExportVideoCodec: String, Sendable, Equatable, Codable, CaseIterable {
    case h264
    case hevc
}

public enum ExportVideoResolutionCap: Int, Sendable, Equatable, Codable, CaseIterable {
    case original = 0
    case p2160 = 2160
    case p1440 = 1440
    case p1080 = 1080
    case p720 = 720

    public var shortSidePx: Int? {
        self == .original ? nil : rawValue
    }
}

public enum ExportImageFormat: String, Sendable, Equatable, Codable, CaseIterable {
    case jpeg
    case png

    public var fileExtension: String {
        switch self {
        case .jpeg: return "jpg"
        case .png: return "png"
        }
    }
}

public enum ExportImageResolutionCap: Int, Sendable, Equatable, Codable, CaseIterable {
    case original = 0
    case p2048 = 2048
    case p1080 = 1080

    public var maxDimensionPx: Int? {
        self == .original ? nil : rawValue
    }
}

public struct ExportOptions: Sendable, Equatable, Codable, Hashable {
    public static let minVideoBitrateMbps = 2
    public static let maxVideoBitrateMbps = 25
    public static let minImageQuality = 50
    public static let maxImageQuality = 100

    public static let compactVideoBitrateBps = 4_000_000
    public static let balancedVideoBitrateBps = 10_000_000
    public static let highVideoBitrateBps = 18_000_000

    public static let compactImageQuality = 70
    public static let balancedImageQuality = 85
    public static let highImageQuality = 95

    public static let h264VbrEfficiencyFactor: Float = 0.48
    public static let hevcRelativeCodecFactor: Float = 0.72

    public var videoBitrateBps: Int
    public var videoCodec: ExportVideoCodec
    public var imageJpegQuality: Int
    public var videoResolutionCap: ExportVideoResolutionCap
    public var imageFormat: ExportImageFormat
    public var imageResolutionCap: ExportImageResolutionCap

    public init(
        videoBitrateBps: Int = ExportOptions.highVideoBitrateBps,
        videoCodec: ExportVideoCodec = .h264,
        imageJpegQuality: Int = ExportOptions.highImageQuality,
        videoResolutionCap: ExportVideoResolutionCap = .original,
        imageFormat: ExportImageFormat = .jpeg,
        imageResolutionCap: ExportImageResolutionCap = .original
    ) {
        self.videoBitrateBps = videoBitrateBps
        self.videoCodec = videoCodec
        self.imageJpegQuality = imageJpegQuality
        self.videoResolutionCap = videoResolutionCap
        self.imageFormat = imageFormat
        self.imageResolutionCap = imageResolutionCap
    }

    public var videoBitrateMbps: Int {
        min(max(videoBitrateBps / 1_000_000, Self.minVideoBitrateMbps), Self.maxVideoBitrateMbps)
    }

    public func matchedPreset(isImage: Bool) -> ExportQualityPreset? {
        if isImage {
            guard imageFormat == .jpeg else { return nil }
            switch (imageJpegQuality, imageResolutionCap) {
            case (Self.compactImageQuality, .p1080): return .compact
            case (Self.balancedImageQuality, .p2048): return .balanced
            case (Self.highImageQuality, .original): return .high
            default: return nil
            }
        } else {
            guard videoCodec == .h264 else { return nil }
            switch (videoBitrateBps, videoResolutionCap) {
            case (Self.compactVideoBitrateBps, .p720): return .compact
            case (Self.balancedVideoBitrateBps, .p1080): return .balanced
            case (Self.highVideoBitrateBps, .original): return .high
            default: return nil
            }
        }
    }

    public func applying(_ preset: ExportQualityPreset, isImage: Bool) -> ExportOptions {
        var copy = self
        if isImage {
            copy.imageFormat = .jpeg
            switch preset {
            case .compact:
                copy.imageJpegQuality = Self.compactImageQuality
                copy.imageResolutionCap = .p1080
            case .balanced:
                copy.imageJpegQuality = Self.balancedImageQuality
                copy.imageResolutionCap = .p2048
            case .high:
                copy.imageJpegQuality = Self.highImageQuality
                copy.imageResolutionCap = .original
            }
        } else {
            copy.videoCodec = .h264
            switch preset {
            case .compact:
                copy.videoBitrateBps = Self.compactVideoBitrateBps
                copy.videoResolutionCap = .p720
            case .balanced:
                copy.videoBitrateBps = Self.balancedVideoBitrateBps
                copy.videoResolutionCap = .p1080
            case .high:
                copy.videoBitrateBps = Self.highVideoBitrateBps
                copy.videoResolutionCap = .original
            }
        }
        return copy
    }

    public func estimatedVideoSizeMb(durationMs: Int64, includeAudio: Bool) -> Float {
        let safeDurationSec = Float(max(0, durationMs)) / 1000
        let codecFactor: Float = videoCodec == .hevc ? Self.hevcRelativeCodecFactor : 1.0
        let effectiveVideoBps = Float(max(1, videoBitrateBps)) * Self.h264VbrEfficiencyFactor * codecFactor
        let audioBps: Float = includeAudio ? 128_000 : 0
        let totalBits = safeDurationSec * (effectiveVideoBps + audioBps)
        return totalBits / (8 * 1024 * 1024)
    }

    public static func scaledImageDimensions(width: Int, height: Int, maxDimensionPx: Int?) -> (width: Int, height: Int) {
        let safeW = max(1, width)
        let safeH = max(1, height)
        guard let cap = maxDimensionPx else { return (safeW, safeH) }
        let longest = max(safeW, safeH)
        guard longest > cap else { return (safeW, safeH) }
        let scale = Float(cap) / Float(longest)
        return (
            max(1, Int((Float(safeW) * scale).rounded())),
            max(1, Int((Float(safeH) * scale).rounded()))
        )
    }

    public static func exportVideoTargetSize(width: Int, height: Int, maxShortSidePx: Int?) -> (width: Int, height: Int)? {
        guard let cap = maxShortSidePx, width > 0, height > 0, cap > 0 else { return nil }
        let shortSide = min(width, height)
        guard shortSide > cap else { return nil }
        let scale = Float(cap) / Float(shortSide)
        let evenW = (max(2, Int((Float(width) * scale).rounded())) / 2) * 2
        let evenH = (max(2, Int((Float(height) * scale).rounded())) / 2) * 2
        return (evenW, evenH)
    }
}
