// SPDX-License-Identifier: LicenseRef-Mocha-1.0
plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

room {
    schemaDirectory(layout.projectDirectory.dir("schemas").asFile.absolutePath)
}


val foundationAudioDir =
    rootProject.file(
        providers.gradleProperty("foundationAudioDir").getOrElse("vendor/foundation-audio")
    )

kotlin {
    jvmToolchain(21)

    android {
        namespace = "com.mocharealm.bell.core.data"
        compileSdk = 37
        minSdk = 33
    }
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(project(":core:domain"))
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.serialization.json)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            api(libs.room.runtime)
            implementation(libs.sqlite.bundled)
        }
        androidMain {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            kotlin.srcDir(
                foundationAudioDir.resolve(
                    "android/app/src/main/java/com/mocharealm/foundation/audio"
                )
            )
            kotlin.exclude("**/MusicAnalysis.kt")
            dependencies {
                implementation(libs.ktor.client.okhttp)
                implementation(libs.litert)
            }
        }
        jvmMain {
            kotlin.srcDir("src/jvmSharedMain/kotlin")
            resources.srcDir(rootProject.file("android-app/src/main/assets"))
            dependencies {
                implementation(libs.ktor.client.cio)
                implementation(libs.icu4j)
                implementation(libs.jna)
                implementation(libs.jna.platform)
            }
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.coroutines.test)
        }
    }
}

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspJvm", libs.room.compiler)
}
