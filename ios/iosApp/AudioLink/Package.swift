// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "BellAudioLink",
    platforms: [.iOS("26.0")],
    products: [.library(name: "BellAudioLink", targets: ["BellAudioLink"])],
    targets: [
        .binaryTarget(
            name: "CFoundationAudio",
            path: "Artifacts/CFoundationAudio.xcframework"
        ),
        .target(
            name: "BellAudioLink",
            dependencies: ["CFoundationAudio"],
            linkerSettings: [
                .linkedFramework("AudioToolbox"),
                .linkedFramework("AVFoundation"),
                .linkedFramework("CoreFoundation"),
                .linkedFramework("CoreMotion"),
                .linkedFramework("Foundation"),
                .linkedLibrary("objc"),
            ]
        ),
    ]
)
