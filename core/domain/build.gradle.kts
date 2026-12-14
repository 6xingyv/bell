// SPDX-License-Identifier: LicenseRef-Mocha-1.0
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "com.mocharealm.bell.core.domain"
        compileSdk = 37
        minSdk = 33
    }
    jvm()

    sourceSets {
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
        commonMain.dependencies {
            api(libs.coroutines.core)
            implementation(libs.serialization.core)
        }
    }
}
