// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Pairlink",
    platforms: [.macOS(.v13)],
    targets: [
        .executableTarget(
            name: "Pairlink",
            path: "Sources/Pairlink"
        )
    ]
)
