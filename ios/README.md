# Bell on iOS

Open [iosApp/iosApp.xcodeproj](iosApp/iosApp.xcodeproj) for the SwiftUI/UIKit app.
Build the Apple dependencies first. This directory is an **Apple host plus a small
standalone Kotlin/Native Gradle build**; it is not a second implementation of Bell.

| Directory | Owns |
| --- | --- |
| `domain-logic/` | Compiles the canonical sources in `../core/domain` and the portable queue/listening subset of `../core/playback` directly. No copied models or UI. |
| `network-data/` | Compiles `../core/data` for Apple with the Darwin HTTP engine and iOS adapters. The JVM-only offline Room schema is excluded. |
| `bell-core/` | The Swift-facing facade, snapshots, typed requests and Apple-specific persistence. It consumes the other two modules and emits the native Swift module and the single static Kotlin runtime. |
| `iosApp/` | The Xcode target, its native pages and navigation, resources, and local Swift package `AudioLink` for the separately compiled Zig engine. |

`settings.gradle.kts` includes just these three Kotlin modules and reads the parent
version catalog. The iOS wrapper delegates to the repository Gradle wrapper with
this directory as its project. Android SDK, JVM/desktop UI and Compose are not
part of the Swift host build. Canonical domain/data logic stays in the parent
source tree; the compiler projects it for the Apple targets. iOS build directories,
frameworks, AIR and derived Xcode projects are not source modules.

For a **Release device** build, from the repository root:

1. The Bell Xcode target invokes `./gradlew :bell-core:embedSwiftExportForXcode`
   during its first build phase. Kotlin 2.5.0 Swift Export generates the Swift
   module and static library in Xcode's product directory.
2. Build the matching Apple Foundation.audio archive from
   `vendor/foundation-audio` with its documented native dependencies and iOS 26
   deployment target, then stage it using its XCFramework packager at
   `ios/iosApp/AudioLink/Artifacts/CFoundationAudio.xcframework`.
   A simulator requires its own compatible slices; the device binary is not a substitute.
3. Open the app project and build the **Bell** scheme, or use
   `xcodebuild -project ios/iosApp/iosApp.xcodeproj -scheme Bell -configuration Release -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build`
   for an unsigned app with those dependencies present. A Debug configuration exports the Debug Swift module instead. Signing, the private singing
   model and installation are separate steps; never add them to the source tree.

See [the host source map and shader pipeline](iosApp/README.md) and
[the Kotlin/Native bridge contract](BELL-CORE.md).
