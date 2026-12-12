// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "FridayCore",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(name: "FridayCore", targets: ["FridayCore"]),
    ],
    targets: [
        .target(
            name: "FridayCore",
            path: "Sources/FridayCore"
        ),
        .testTarget(
            name: "FridayCoreTests",
            dependencies: ["FridayCore"],
            path: "Tests/FridayCoreTests"
        ),
    ]
)
