import Foundation

/// Aggregated tri-state agreement and capability summary across all currently selected tracks.
public struct SelectionAgreement: Sendable, Equatable {
    public let representative: CensorConfig
    public let commonCensored: Bool?
    public let commonMaskShape: MaskShape?
    public let commonCensorType: CensorType?
    public let anyCensored: Bool
    public let allSameMargin: Bool
    public let allSameBlur: Bool
    public let allSameMosaic: Bool
    public let commonSolidColorArgb: Int32?
    public let anySupportsShape: Bool
    public let allAreRegions: Bool

    public init(
        representative: CensorConfig,
        commonCensored: Bool?,
        commonMaskShape: MaskShape?,
        commonCensorType: CensorType?,
        anyCensored: Bool,
        allSameMargin: Bool,
        allSameBlur: Bool,
        allSameMosaic: Bool,
        commonSolidColorArgb: Int32?,
        anySupportsShape: Bool = true,
        allAreRegions: Bool = false
    ) {
        self.representative = representative
        self.commonCensored = commonCensored
        self.commonMaskShape = commonMaskShape
        self.commonCensorType = commonCensorType
        self.anyCensored = anyCensored
        self.allSameMargin = allSameMargin
        self.allSameBlur = allSameBlur
        self.allSameMosaic = allSameMosaic
        self.commonSolidColorArgb = commonSolidColorArgb
        self.anySupportsShape = anySupportsShape
        self.allAreRegions = allAreRegions
    }

    public static func compute(for selectedTracks: [PersonTrack]) -> SelectionAgreement? {
        guard !selectedTracks.isEmpty else { return nil }
        return compute(
            selectedConfigs: selectedTracks.map(\.config),
            capabilities: selectedTracks.map(\.capabilities)
        )
    }

    public static func compute(
        selectedConfigs: [CensorConfig],
        capabilities: [TrackCapabilities] = []
    ) -> SelectionAgreement? {
        guard let first = selectedConfigs.first else { return nil }
        let resolvedCaps: [TrackCapabilities]? = capabilities.count == selectedConfigs.count ? capabilities : nil

        let firstMarginPct = Int((first.safetyMargin * 100).rounded())
        let firstBlurRounded = Int(first.blurStrength.rounded())

        let commonCensored: Bool?
        if selectedConfigs.allSatisfy({ !$0.isCensored }) {
            commonCensored = false
        } else if selectedConfigs.allSatisfy({ $0.isCensored }) {
            commonCensored = true
        } else {
            commonCensored = nil
        }

        let commonShape: MaskShape?
        if let resolvedCaps {
            let faceShapes = zip(selectedConfigs, resolvedCaps)
                .filter { $0.1.supportsMaskShape }
                .map { $0.0.maskShape }
            if let firstShape = faceShapes.first, faceShapes.allSatisfy({ $0 == firstShape }) {
                commonShape = firstShape
            } else {
                commonShape = nil
            }
        } else {
            commonShape = selectedConfigs.allSatisfy({ $0.maskShape == first.maskShape }) ? first.maskShape : nil
        }

        return SelectionAgreement(
            representative: first,
            commonCensored: commonCensored,
            commonMaskShape: commonShape,
            commonCensorType: selectedConfigs.allSatisfy({ $0.censorType == first.censorType }) ? first.censorType : nil,
            anyCensored: selectedConfigs.contains { $0.isCensored },
            allSameMargin: selectedConfigs.allSatisfy { Int(($0.safetyMargin * 100).rounded()) == firstMarginPct },
            allSameBlur: selectedConfigs.allSatisfy { Int($0.blurStrength.rounded()) == firstBlurRounded },
            allSameMosaic: selectedConfigs.allSatisfy { $0.mosaicSize == first.mosaicSize },
            commonSolidColorArgb: selectedConfigs.allSatisfy({ $0.solidColorArgb == first.solidColorArgb }) ? first.solidColorArgb : nil,
            anySupportsShape: resolvedCaps?.contains(where: \.supportsMaskShape) ?? true,
            allAreRegions: resolvedCaps?.allSatisfy(\.usesUniformMargin) ?? false
        )
    }
}
