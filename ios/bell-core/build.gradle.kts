// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import org.jetbrains.kotlin.gradle.plugin.mpp.export.SwiftExportVisibility
import org.jetbrains.kotlin.gradle.swiftexport.ExperimentalSwiftExportDsl

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}
val stageCanonicalHomeDiscovery by tasks.registering(Sync::class) {
    val canonical = layout.projectDirectory.file("../../shared/src/commonMain/kotlin/com/mocharealm/bell/ui/screen/home/HomeDiscovery.kt")
    // Android uses this pure function directly; the Native projection must not export its domain DTO.
    from(canonical) { filter { line: String ->
        if (line == "data class HomeDiscoverySnapshot(") "internal $line" else line
    } }
    into(layout.buildDirectory.dir("generated/bell-home-discovery"))
}

kotlin {
    iosArm64()
    iosSimulatorArm64()
    compilerOptions {
        freeCompilerArgs.add("-Xoverride-konan-properties=minVersion.ios=26.0")
    }
    export {
        @OptIn(ExperimentalSwiftExportDsl::class)
        swift {
            moduleName = "BellCore"
            rootPackage = "com.mocharealm.bell.ios"
            // The umbrella is the sole Swift export. The implementation dependencies,
            // repositories and credential-bearing Session are kept internal.
            xcodeIntegration {
                configure(project(":network-data"), SwiftExportVisibility.HIDDEN)
            }
        }
    }
    sourceSets {
        iosMain.configure { kotlin.srcDir(stageCanonicalHomeDiscovery) }
        iosMain.dependencies {
            implementation(project(":network-data"))
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation("com.russhwolf:multiplatform-settings:1.3.0")
        }
    }
}
