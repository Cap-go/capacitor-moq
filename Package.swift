// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "CapgoCapacitorMoq",
    platforms: [.iOS(.v16)],
    products: [
        .library(
            name: "CapgoCapacitorMoq",
            targets: ["MoqBroadcasterPlugin"])
    ],
    dependencies: [
        .package(url: "https://github.com/ionic-team/capacitor.git", from: "9.0.0"),
        // moq-kit main, built on moq-dev/moq 0.22 (moq-swift 0.22 / moq-swift-ffi 0.22.x).
        // Tagged moq-kit releases still ship the older 0.4 bindings, so pin the commit.
        .package(url: "https://github.com/software-mansion-labs/moq-kit.git", revision: "4f4a70643e079d7f246c41971d9eaeaacf437008")
    ],
    targets: [
        .target(
            name: "MoqBroadcasterPlugin",
            dependencies: [
                .product(name: "Capacitor", package: "capacitor"),
                .product(name: "MoQKit", package: "moq-kit")
            ],
            path: "ios/Sources/MoqBroadcasterPlugin"),
        .testTarget(
            name: "MoqBroadcasterPluginTests",
            dependencies: ["MoqBroadcasterPlugin"],
            path: "ios/Tests/MoqBroadcasterPluginTests")
    ]
)
