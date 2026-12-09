// swift-tools-version: 5.10
import PackageDescription

let package = Package(
    name: "OpenCensorKit",
    platforms: [
        .iOS(.v17)
    ],
    products: [
        .library(
            name: "OpenCensorKit",
            targets: [
                "OpenCensorCore",
                "OpenCensorRendering",
                "OpenCensorVision",
                "OpenCensorMedia",
                "OpenCensorPersistence",
                "OpenCensorUI"
            ]
        )
    ],
    targets: [
        .target(
            name: "OpenCensorCore",
            dependencies: []
        ),
        .target(
            name: "OpenCensorRendering",
            dependencies: ["OpenCensorCore"]
        ),
        .target(
            name: "OpenCensorVision",
            dependencies: ["OpenCensorCore"]
        ),
        .target(
            name: "OpenCensorMedia",
            dependencies: ["OpenCensorCore", "OpenCensorRendering"]
        ),
        .target(
            name: "OpenCensorPersistence",
            dependencies: ["OpenCensorCore"]
        ),
        .target(
            name: "OpenCensorUI",
            dependencies: [
                "OpenCensorCore",
                "OpenCensorMedia",
                "OpenCensorVision",
                "OpenCensorPersistence"
            ]
        ),
        .testTarget(
            name: "OpenCensorCoreTests",
            dependencies: ["OpenCensorCore"]
        ),
        .testTarget(
            name: "OpenCensorRenderingTests",
            dependencies: ["OpenCensorRendering", "OpenCensorCore"]
        ),
        .testTarget(
            name: "OpenCensorPersistenceTests",
            dependencies: ["OpenCensorPersistence", "OpenCensorCore"]
        ),
        .testTarget(
            name: "OpenCensorVisionTests",
            dependencies: ["OpenCensorVision", "OpenCensorCore"]
        ),
        .testTarget(
            name: "OpenCensorMediaTests",
            dependencies: ["OpenCensorMedia", "OpenCensorRendering", "OpenCensorCore"]
        )
    ]
)
