import XCTest
@testable import OpenCensorCore

final class NormalizedRectTests: XCTestCase {
    func testClampedOrdersAndBoundsCoordinates() {
        let rect = NormalizedRect(left: 1.2, top: 0.8, right: -0.2, bottom: 0.2, rotationDegrees: 375)
        let clamped = rect.clamped()

        XCTAssertEqual(clamped.left, 0, accuracy: 0.0001)
        XCTAssertEqual(clamped.right, 1, accuracy: 0.0001)
        XCTAssertEqual(clamped.top, 0.2, accuracy: 0.0001)
        XCTAssertEqual(clamped.bottom, 0.8, accuracy: 0.0001)
        XCTAssertEqual(clamped.width, 1, accuracy: 0.0001)
        XCTAssertEqual(clamped.height, 0.6, accuracy: 0.0001)
        XCTAssertEqual(clamped.rotationDegrees, 15, accuracy: 0.0001)
    }

    func testSafetyMarginExpandsAndPreventsInversion() {
        let box = NormalizedRect(left: 0.4, top: 0.4, right: 0.6, bottom: 0.6)
        let expanded = box.withSafetyMargin(0.5)
        XCTAssertEqual(expanded.left, 0.3, accuracy: 0.0001)
        XCTAssertEqual(expanded.right, 0.7, accuracy: 0.0001)

        let shrunk = box.withSafetyMargin(-0.8)
        XCTAssertGreaterThan(shrunk.width, 0)
        XCTAssertGreaterThan(shrunk.height, 0)
    }

    func testUniformPaddingRespectsFrameAspectRatio() {
        let box = NormalizedRect(left: 0.4, top: 0.4, right: 0.6, bottom: 0.6)
        let padded = box.withUniformPadding(0.10, frameAspectRatio: 2.0)
        XCTAssertEqual(padded.right - box.right, 0.05, accuracy: 0.0001)
        XCTAssertEqual(padded.bottom - box.bottom, 0.10, accuracy: 0.0001)
    }

    func testTranslatedAndScaledClampsCenterAndRotation() {
        let box = NormalizedRect(left: 0.4, top: 0.4, right: 0.6, bottom: 0.6, rotationDegrees: 170)
        let moved = box.translatedAndScaled(dxNorm: 0.1, dyNorm: -0.1, scaleX: 2.0, scaleY: 1.5, dRotationDeg: 20)
        XCTAssertEqual(moved.width, 0.4, accuracy: 0.0001)
        XCTAssertEqual(moved.height, 0.3, accuracy: 0.0001)
        XCTAssertEqual(moved.rotationDegrees, -170, accuracy: 0.0001)
    }

    func testIouIdenticalAndDisjoint() {
        let a = NormalizedRect(left: 0.1, top: 0.1, right: 0.5, bottom: 0.5)
        let b = NormalizedRect(left: 0.6, top: 0.6, right: 0.9, bottom: 0.9)
        XCTAssertEqual(a.iou(with: a), 1, accuracy: 0.0001)
        XCTAssertEqual(a.iou(with: b), 0, accuracy: 0.0001)
    }

    func testLerpInterpolatesAcrossShortestAngle() {
        let start = NormalizedRect(left: 0.1, top: 0.2, right: 0.3, bottom: 0.4, rotationDegrees: 170)
        let end = NormalizedRect(left: 0.5, top: 0.6, right: 0.7, bottom: 0.8, rotationDegrees: -170)
        let mid = start.lerp(to: end, t: 0.5)

        XCTAssertEqual(mid.left, 0.3, accuracy: 0.0001)
        XCTAssertEqual(mid.top, 0.4, accuracy: 0.0001)
        XCTAssertEqual(mid.right, 0.5, accuracy: 0.0001)
        XCTAssertEqual(mid.bottom, 0.6, accuracy: 0.0001)
        XCTAssertEqual(abs(mid.rotationDegrees), 180, accuracy: 0.001)
    }

    func testWorldAabbForRotatedRect() {
        let box = CensorGeometry.BoundsF(left: 100, top: 100, right: 200, bottom: 150)
        let aabb = CensorGeometry.worldAabbForRotatedRect(box, rotationDeg: 90, canvasWidth: 400, canvasHeight: 400)
        XCTAssertEqual(aabb.width, 50, accuracy: 0.1)
        XCTAssertEqual(aabb.height, 100, accuracy: 0.1)
    }
}
