// SPDX-License-Identifier: LicenseRef-Mocha-1.0
plugins {
    kotlin("multiplatform")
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
            api(project(":core:domain"))
            implementation(libs.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}
