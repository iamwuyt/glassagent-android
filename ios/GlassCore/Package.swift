// swift-tools-version:5.9
import PackageDescription

// Phần lõi không phụ thuộc giao diện: chạy và kiểm thử được cả trên Linux lẫn macOS.
let package = Package(
    name: "GlassCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "GlassCore", targets: ["GlassCore"])],
    targets: [
        .target(name: "GlassCore"),
        .testTarget(name: "GlassCoreTests", dependencies: ["GlassCore"]),
    ]
)
