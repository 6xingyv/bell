// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import java.io.File

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":shared"))
    implementation(project(":core:data"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.components.resources)
    implementation(libs.koin.core)
    implementation(libs.coroutines.swing)
}

val bellVersionName = providers.gradleProperty("bellVersionName").get()
val bellVersionSuffix = providers.gradleProperty("bellVersionSuffix").orElse("").get()
val releaseVersion = "$bellVersionName$bellVersionSuffix"

compose.desktop {
    application {
        mainClass = "com.mocharealm.bell.desktop.MainKt"
        jvmArgs += "-Djellify.version=$releaseVersion"
    }
}

tasks.withType<JavaExec>().configureEach {
    systemProperty("jellify.version", releaseVersion)
    val audioDir =
        rootProject.file(
            providers.gradleProperty("desktopAudioDir").getOrElse("vendor/foundation-audio")
        )
    jvmArgs(
        "-Djna.library.path=${audioDir.resolve("zig-out/bin")}${File.pathSeparator}${audioDir.resolve("ffmpeg-windows-shared/bin")}"
    )
    environment(
        "PATH",
        audioDir.resolve("ffmpeg-windows-shared/bin").path +
            File.pathSeparator +
            System.getenv("PATH"),
    )
}
