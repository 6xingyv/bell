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
            kotlin.srcDir(rootProject.file("../core/data/src/commonMain/kotlin"))
            // The JVM offline storage adapter owns this schema. Apple has a separate
            // app-sandbox adapter, without Room, AndroidX, Android SDK or JVM code.
            kotlin.exclude("**/OfflineMediaRoom.kt")
            dependencies {
                api(project(":domain-logic"))
                api(libs.ktor.client.core)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.client.websockets)
                implementation(libs.ktor.serialization.json)
                implementation(libs.serialization.json)
            }
        }
        iosMain.dependencies {
            api("io.ktor:ktor-client-darwin:${libs.versions.ktor.get()}")
        }
    }
}
