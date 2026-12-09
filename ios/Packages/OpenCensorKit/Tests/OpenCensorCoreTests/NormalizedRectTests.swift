import XCTest
@testable import OpenCensorCore

final class NormalizedRectTests: XCTestCase {
    func testClampedOrdersAndBoundsCoordinates() {
        let rect = NormalizedRect(left: 1.2, top: 0.8, right: -0.2, bottom: 0.2, rotationDegrees: 15)
        let clamped = rect.clamped()

        XCTAssertEqual(clamped.left, 0, accuracy: 0.0001)
        XCTAssertEqual(clamped.right, 1, accuracy: 0.0001)
        XCTAssertEqual(clamped.top, 0.2, accuracy: 0.0001)
        XCTAssertEqual(clamped.bottom, 0.8, accuracy: 0.0001)
        XCTAssertEqual(clamped.width, 1, accuracy: 0.0001)
        XCTAssertEqual(clamped.height, 0.6, accuracy: 0.0001)
        XCTAssertEqual(clamped.rotationDegrees, 15, accuracy: 0.0001)
    }

    func testLerpInterpolatesAcrossShortestAngle() {
        let start = NormalizedRect(left: 0.1, top: 0.2, right: 0.3, bottom: 0.4, rotationDegrees: 350)
        let end = NormalizedRect(left: 0.5, top: 0.6, right: 0.7, bottom: 0.8, rotationDegrees: 10)
        let mid = start.lerp(to: end, t: 0.5)

        XCTAssertEqual(mid.left, 0.3, accuracy: 0.0001)
        XCTAssertEqual(mid.top, 0.4, accuracy: 0.0001)
        XCTAssertEqual(mid.right, 0.5, accuracy: 0.0001)
        XCTAssertEqual(mid.bottom, 0.6, accuracy: 0.0001)
        XCTAssertEqual(mid.rotationDegrees, 360, accuracy: 0.0001)
    }

    func testCensorConfigCodableRoundTrip() throws {
        let original = CensorConfig(
            isCensored: true,
            censorType: .mosaic,
            maskShape: .rectangle,
            blurStrength: 36,
            mosaicSize: 24,
            solidColorArgb: Int32(bitPattern: 0xFF112233),
            safetyMargin: 0.45,
            emojiChar: "😎",
            customImageUri: "sticker_demo"
        )

        let data = try JSONEncoder().encode(original)
        let decoded = try JSONDecoder().decode(CensorConfig.self, from: data)
        XCTAssertEqual(decoded, original)
    }
}
