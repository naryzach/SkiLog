// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "SkiLog",
    platforms: [
        .iOS(.v16),
        .macOS(.v13)
    ],
    products: [
        .library(
            name: "SkiLogKit",
            targets: ["SkiLogKit"]
        ),
    ],
    targets: [
        .target(
            name: "SkiLogKit",
            dependencies: [],
            path: "Sources/SkiLogKit",
            resources: [
                .process("Resources/resorts.tsv")
            ]
        ),
        .testTarget(
            name: "SkiLogKitTests",
            dependencies: ["SkiLogKit"],
            path: "Tests/SkiLogKitTests"
        )
    ]
)
