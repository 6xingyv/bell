// SPDX-License-Identifier: LicenseRef-Mocha-1.0
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}
kotlin {
    iosArm64()
    iosSimulatorArm64()
    sourceSets {
        commonMain {
            kotlin.srcDir(rootProject.file("../core/domain/src/commonMain/kotlin"))
            val playback = rootProject.file("../core/playback/src/commonMain/kotlin").canonicalFile
            kotlin.srcDir(playback)
            kotlin.exclude(org.gradle.api.specs.Spec<org.gradle.api.file.FileTreeElement> { entry ->
                !entry.isDirectory && entry.file.toPath().startsWith(playback.toPath()) &&
                    entry.file.name !in setOf("PlaybackQueueEditor.kt", "ListeningCommandRouter.kt", "ListeningSession.kt",
                        "RemotePlaybackState.kt", "RemoteOverlapRelay.kt")
            })
            dependencies {
                api(libs.coroutines.core)
                api(libs.serialization.core)
            }
        }
    }
}
