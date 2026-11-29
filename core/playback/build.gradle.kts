// SPDX-License-Identifier: LicenseRef-Mocha-1.0
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "com.mocharealm.bell.core.playback"
        compileSdk = 37
        minSdk = 33
    }
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:model"))
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
        }
        jvmTest.dependencies { implementation(kotlin("test")) }
    }
}
