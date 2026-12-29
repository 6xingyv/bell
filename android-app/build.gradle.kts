// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import com.mocharealm.licenser.GenerateTask
import com.mocharealm.licenser.registerDistributionLicenses
import java.util.Properties
import org.gradle.api.artifacts.component.ProjectComponentIdentifier

plugins {
    id("com.android.application")
    kotlin("plugin.compose")
    id("com.mocharealm.licenser") apply false
}

val signingProperties =
    Properties().apply {
        val propertiesFile = file("${System.getProperty("user.home")}/.gradle/gradle.properties")
        if (propertiesFile.isFile) propertiesFile.inputStream().use(::load)
    }

fun getSecretProperty(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(key) as? String)?.takeIf { it.isNotBlank() }
        ?: signingProperties.getProperty(key)

val audioDir =
    rootProject.file(
        providers.gradleProperty("foundationAudioDir").getOrElse("vendor/foundation-audio")
    )
val bellVersionName = providers.gradleProperty("bellVersionName").get()
val bellVersionCode = providers.gradleProperty("bellVersionCode").get().toInt()
val bellAndroidAbis = providers.gradleProperty("bell.abis")
    .orElse("arm64-v8a,armeabi-v7a,x86_64").map { it.split(",") }

check(Regex("\\d+\\.\\d+\\.\\d+").matches(bellVersionName)) {
    "bellVersionName must be a stable major.minor.patch version: $bellVersionName"
}

check(bellVersionCode in 1..2_100_000_000) {
    "bellVersionCode must be between 1 and 2100000000: $bellVersionCode"
}

android {
    namespace = "com.mocharealm.bell"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "com.mocharealm.bell"
        minSdk = 33
        targetSdk = 37
        versionCode = bellVersionCode
        versionName = bellVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += bellAndroidAbis.get()
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
    buildTypes {
        getByName("debug") {
            matchingFallbacks += listOf("release")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("performance") {
            initWith(getByName("release"))
            isDebuggable = false
            matchingFallbacks += listOf("release")
        }
    }
    sourceSets["main"].apply {
        jniLibs.srcDir(audioDir.resolve("jniLibs"))
        assets.srcDir(audioDir.resolve("build/generated/audioAssets"))
    }
    androidResources { noCompress += listOf("lpd", "tflite") }
    packaging {
        jniLibs.useLegacyPackaging = false
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warning += "MissingTranslation"
    }

    signingConfigs {
        val sFile = getSecretProperty("RELEASE_STORE_FILE")
        val sPassword = getSecretProperty("RELEASE_STORE_PASSWORD")
        val kAlias = getSecretProperty("RELEASE_KEY_ALIAS")
        val kPassword = getSecretProperty("RELEASE_KEY_PASSWORD")

        if (sFile != null && sPassword != null && kAlias != null && kPassword != null) {
            val releaseSigning =
                create("release") {
                    val keystoreFile = rootProject.file(sFile)
                    if (keystoreFile.exists()) {
                        storeFile = keystoreFile
                        storePassword = sPassword
                        keyAlias = kAlias
                        keyPassword = kPassword
                    } else {
                        logger.warn("Keystore file not found at: ${keystoreFile.absolutePath}")
                    }
                    enableV1Signing = true
                    enableV2Signing = true
                    enableV3Signing = true
                    enableV4Signing = true
                }
            buildTypes.getByName("release").signingConfig = releaseSigning
            buildTypes.getByName("debug").signingConfig = releaseSigning
            buildTypes.getByName("performance").signingConfig = releaseSigning
        }
    }
}

tasks.register("writeBellVersionMetadata") {
    val metadataFile = layout.buildDirectory.file("outputs/bell-version.properties")
    val buildCommit = providers.gradleProperty("bellBuildCommit").orElse("unknown")
    inputs.property("versionName", bellVersionName)
    inputs.property("versionCode", bellVersionCode)
    inputs.property("commit", buildCommit)
    outputs.file(metadataFile)
    doLast {
        val output = metadataFile.get().asFile
        output.parentFile.mkdirs()
        output.writeText(
            "versionName=$bellVersionName\n" +
                "versionCode=$bellVersionCode\n" +
                "commit=${buildCommit.get()}\n"
        )
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":core:data"))
    implementation(project(":glasmio-scaffold"))
    implementation(libs.androidx.activity.compose)
    implementation("androidx.window:window:1.5.0")
    implementation(libs.androidx.core.ktx)
    implementation(libs.coroutines.android)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.koin.core)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(libs.ktor.client.okhttp)
    androidTestImplementation(libs.ktor.client.mock)
    androidTestImplementation(libs.coroutines.android)
}

// Scope both license resources to the application variant that consumes these artifacts.
androidComponents.onVariants { variant ->
    val variantName = variant.name
    val nativeNotices = audioDir.resolve("build/generated/audioAssets/licenses")
    val generator = registerDistributionLicenses(
        taskName = "generate${variantName.replaceFirstChar { it.uppercaseChar() }}DistributionLicenses",
        runtime = variant.runtimeConfiguration,
        distributionLabel = "android-$variantName",
        productResourcesPrefix = "bell-licenses",
    ) { metadata, runtime ->
        val glasmio = rootProject.file(providers.gradleProperty("bell.glasmioDir").getOrElse("vendor/Glasmio"))
        val ffmpeg = nativeNotices.resolve("ffmpeg")
        val openjoc = nativeNotices.resolve("openjoc")
        val truehd = nativeNotices.resolve("truehd")
        val sadie = nativeNotices.resolve("sadie-ii-model")
        metadata.projects {

            register("androidx") {
                include("androidx.*:*")
                name = "AndroidX"
                repository = "https://android.googlesource.com/platform/frameworks/support"
            }
            register("compose-multiplatform") {
                include("org.jetbrains.compose:*")
                include("org.jetbrains.compose.*:*")
                include("org.jetbrains.androidx.*:*")
                name = "Compose Multiplatform"
                repository = "https://github.com/JetBrains/compose-multiplatform"
            }
            register("glasmio") {
                name = "Glasmio"
                version = glasmio.resolve("gradle.properties").useLines { lines ->
                    lines.first { it.startsWith("VERSION_NAME=") }.substringAfter('=')
                }
                repository = "https://github.com/NEORUAA/Glasmio"
                license("Apache-2.0")
                licenseFile = glasmio.resolve("LICENSE")
                noticeFile(glasmio.resolve("THIRD_PARTY_NOTICES.md"))
            }

            if (runtime.incoming.resolutionResult.allComponents.any {
                    val id = it.id as? ProjectComponentIdentifier
                    id != null && id.build.buildPath == ":androidx" &&
                        id.projectPath in setOf(":compose:ui:ui", ":compose:ui:ui-graphics")
                }
            ) {
                val source = rootProject.file("vendor/androidx")
                register("patched-compose-ui") {
                    name = "AndroidX Compose UI (Bell patch)"
                    version = source.resolve("libraryversions.toml").useLines { lines ->
                        lines.first { it.startsWith("COMPOSE = ") }.substringAfter('"').substringBefore('"')
                    }
                    repository = "https://github.com/6xingyv/androidx"
                    license("Apache-2.0")
                    licenseFile = source.resolve("LICENSE.txt")
                }
            }
            val packagesFoundationAudio = bellAndroidAbis.get().any { abi ->
                audioDir.resolve("jniLibs/$abi/libjni_bridge.so").isFile
            }
            if (packagesFoundationAudio) {
                // These same raw files are packaged from Foundation's audioAssets source.

                register("ffmpeg") {
                    name = "FFmpeg"
                    version = ffmpeg.resolve("source-commit.txt").readText().trim()
                        .also { require(it.matches(Regex("[0-9a-f]{40}"))) { "Missing packaged FFmpeg provenance" } }
                    repository = "https://github.com/FFmpeg/FFmpeg"
                    license("LGPL-2.1-or-later")
                    licenseFile = ffmpeg.resolve("COPYING.LGPLv2.1")
                    noticeFile(ffmpeg.resolve("LICENSE.md"))
                    noticeFile(ffmpeg.resolve("FFMPEG-NOTICE.txt"))
                }
                register("miniaudio") {
                    name = "miniaudio"
                    version = audioDir.resolve("zig/vendor/miniaudio.h").useLines { lines ->
                        lines.filter { it.startsWith("#define MA_VERSION_") }.take(3)
                            .joinToString(".") { it.trim().substringAfterLast(' ') }
                    }
                    repository = "https://github.com/mackron/miniaudio"
                    license("MIT-0 OR Unlicense")
                    licenseFile = nativeNotices.resolve("miniaudio/MINIAUDIO-LICENSE")
                }
                register("openjoc") {
                    name = "OpenJOC"
                    version = "366fc10a744cb4244b66611d295758832ec3fa19"
                    repository = "https://github.com/chyinan/OpenJOC"
                    license("Apache-2.0")
                    licenseFile = openjoc.resolve("LICENSE-OpenJOC.txt")
                    noticeFile(openjoc.resolve("NOTICE"))
                }
                register("truehd") {
                    name = "TrueHD / OAMD decoder"
                    version = "Bundled"
                    repository = "https://github.com/truehdd/truehdd"
                    license("Apache-2.0")
                    license("MIT")
                    licenseFile = truehd.resolve("LICENSE-APACHE")
                    noticeFile(truehd.resolve("LICENSE-LIBTRUEHD"))
                    noticeFile(truehd.resolve("NOTICE"))
                }
                register("sadie-ii-model") {
                    name = "SADIE II D1 / KU100"
                    version = "D1"
                    repository = "https://www.york.ac.uk/sadie-project/database.html"
                    license("Apache-2.0")
                    licenseFile = sadie.resolve("LICENSE")
                    noticeFile(sadie.resolve("NOTICE"))
                }
            }

        }
    }
    checkNotNull(variant.sources.assets).addGeneratedSourceDirectory(generator, GenerateTask::noticesDirectory)
}
