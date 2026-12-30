// swift-tools-version:5.9
import PackageDescription

/// AurumDesign: the "Quiet Luxury" design system. Tokens, type, icons and
/// reusable SwiftUI components. No business logic lives here.
let package = Package(
    name: "AurumDesign",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "AurumDesign", targets: ["AurumDesign"])
    ],
    dependencies: [
        .package(path: "../AurumCore")
    ],
    targets: [
        .target(name: "AurumDesign", dependencies: ["AurumCore"]),
        .testTarget(name: "AurumDesignTests", dependencies: ["AurumDesign"])
    ]
)
