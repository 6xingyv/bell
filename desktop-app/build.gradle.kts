// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import com.mocharealm.licenser.registerDistributionLicenses
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    id("com.mocharealm.licenser") apply false
}

apply(from = "mac-media-session.gradle.kts")

val desktopJavaVersion = 21
kotlin { jvmToolchain(desktopJavaVersion) }

dependencies {
    constraints {
        implementation("top.yukonga.miuix.kmp:miuix-shader-desktop:0.9.4") {
            because("Miuix 0.9.3 calls the old Matrix33 ABI removed in Compose 1.12.2's Skiko")
        }
        implementation("top.yukonga.miuix.kmp:miuix-squircle-desktop:0.9.4") {
            because("Use the same inline Matrix33 ABI as the desktop shader and Skiko")
        }
    }
    implementation(project(":shared"))
    implementation(project(":core:data"))
    implementation("io.github.neoruaa.glasmio.desktop:glasmio-window:0.1.0")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.components.resources)
    implementation(libs.koin.core)
    implementation(libs.coroutines.swing)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)
    testImplementation(kotlin("test-junit"))
}

val releaseVersion = providers.gradleProperty("bellVersionName").get()

val audioDir = rootProject.file(
    providers.gradleProperty("desktopAudioDir").getOrElse("vendor/foundation-audio")
)
val windowsHost = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
val windowsResources = layout.buildDirectory.dir("desktop-audio-resources")
val windowsChrome = windowsResources.map { it.dir("windows-x64/bell-window") }
val windowsChromeEnabled = windowsHost && System.getProperty("os.arch") in setOf("amd64", "x86_64") &&
    providers.gradleProperty("bell.windowsNative").getOrElse("true") != "false" &&
    providers.gradleProperty("glasmio.windows.native").getOrElse("auto") != "false"

val windowsAppWindowDependencies = configurations.dependencyScope("windowsAppWindowDependencies")
val windowsAppWindow = configurations.resolvable("windowsAppWindow") {
    extendsFrom(windowsAppWindowDependencies.get())
    attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named<Usage>("glasmio-windows-appwindow-native"))
}
if (windowsChromeEnabled) {
    dependencies.add(windowsAppWindowDependencies.name, "io.github.neoruaa.glasmio.desktop:glasmio-window:0.1.0")
}

val stageWindowsDesktopChrome by tasks.registering(Sync::class) {
    // Consume the native artifact from Glasmio's included build, preserving the
    // same app-local layout for direct Gradle runs and Compose app images.
    into(windowsChrome)
    if (windowsChromeEnabled) {
        from(windowsAppWindow)
        from(rootProject.file("vendor/skiko/LICENSE")) { into("Skiko"); rename { "Skiko-LICENSE.txt" } }
        from(rootProject.file("vendor/skiko/NOTICE")) { into("Skiko"); rename { "Skiko-NOTICE.txt" } }
        from(rootProject.file("patches/skiko/third-party")) { into("Skiko") }
    }
}

val windowsAudio = windowsResources.map { it.dir("windows-x64/bell-audio") }
val windowsEngine = audioDir.resolve("zig-out/bin/foundation_audio.dll")
val windowsFfmpeg = audioDir.resolve("ffmpeg-windows-shared/bin")
val separatorLibrary = providers.gradleProperty("desktopSeparatorLibrary").orNull
    ?.let { rootProject.file(it) }
    ?: if (windowsHost && System.getProperty("os.arch") in setOf("amd64", "x86_64") &&
        !windowsFfmpeg.resolve("tensorflowlite_c.dll").isFile
    ) {
        audioDir.resolve("zig-out/bin/libLiteRt.dll").takeIf(File::isFile)
    } else null

val verifyWindowsDesktopAudio by tasks.registering {
    onlyIf { windowsHost }
    doLast {
        check(System.getProperty("os.arch") in setOf("amd64", "x86_64")) {
            "Use an x64 JDK with Bell's x64 foundation.audio Windows binary."
        }
        check(windowsEngine.isFile) {
            "Missing ${windowsEngine.absolutePath}. Build foundation.audio first (docs/desktop-audio.md)."
        }
        val dlls = windowsFfmpeg.listFiles().orEmpty().filter { it.isFile }.map { it.name }
        val missing = listOf("avutil", "avformat", "avcodec", "swresample").filter { lib ->
            dlls.none { it.startsWith("$lib-") && it.endsWith(".dll") }
        }
        check(missing.isEmpty()) {
            "Missing FFmpeg DLLs (${missing.joinToString()}) in ${windowsFfmpeg.absolutePath}. " +
                "Build the linked FFmpeg prefix first (docs/desktop-audio.md)."
        }
        if (separatorLibrary != null) check(separatorLibrary.isFile) {
            "Desktop separator runtime not found: ${separatorLibrary.absolutePath}"
        }
    }
}

val stageWindowsDesktopAudio by tasks.registering(Sync::class) {
    onlyIf { windowsHost }
    dependsOn(verifyWindowsDesktopAudio)
    into(windowsAudio)
    from(windowsEngine)
    from(windowsFfmpeg) {
        include("*.dll")
        if (separatorLibrary != null) exclude("tensorflowlite_c.dll")
    }
    from(audioDir.resolve("ffmpeg-windows-shared/licenses")) { into("ffmpeg-licenses") }
    if (separatorLibrary != null) {
        from(separatorLibrary) { rename { "tensorflowlite_c.dll" } }
    }
    duplicatesStrategy = DuplicatesStrategy.FAIL
}


// currentOs resolves the Skiko runtime for this host; runRelease and packaging use this same JVM graph.
val desktopLicensePlatform = when {
    windowsHost -> "windows"
    System.getProperty("os.name").startsWith("Mac", ignoreCase = true) -> "macos"
    else -> "linux"
}
val desktopLicenseArch = when (val arch = System.getProperty("os.arch").lowercase(Locale.ROOT)) {
    "amd64", "x86_64" -> "x64"
    "aarch64", "arm64" -> "arm64"
    else -> arch
}
val desktopLicenseResources = registerDistributionLicenses(
    taskName = "generateDesktopDistributionLicenses",
    runtime = configurations.getByName("runtimeClasspath"),
    distributionLabel = "desktop-$desktopLicensePlatform-$desktopLicenseArch",
    productResourcesPrefix = "bell-licenses",
) { metadata, _ ->
    val glasmio = rootProject.file(providers.gradleProperty("bell.glasmioDir").getOrElse("vendor/Glasmio"))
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

        if (windowsHost) {
            val ffmpeg = audioDir.resolve("ffmpeg-windows-shared/licenses")
            val truehd = audioDir.resolve("zig/src/decode/truehd")
            val openjoc = audioDir.resolve("zig/src/decode/eac3_joc")
            val sadie = audioDir.resolve("zig-out/share/licenses/foundation-audio/sadie-ii-model")

            register("ffmpeg") {
                name = "FFmpeg"
                version = ffmpeg.resolve("source-commit.txt").readText().trim()
                    .also { require(it.matches(Regex("[0-9a-f]{40}"))) { "Missing packaged FFmpeg provenance" } }
                repository = "https://github.com/FFmpeg/FFmpeg"
                license("LGPL-2.1-or-later")
                licenseFile = ffmpeg.resolve("COPYING.LGPLv2.1")
                noticeFile(ffmpeg.resolve("LICENSE.md"))
                noticeFile(audioDir.resolve("zig/FFMPEG-NOTICE.txt"))
            }
            register("miniaudio") {
                name = "miniaudio"
                version = audioDir.resolve("zig/vendor/miniaudio.h").useLines { lines ->
                    lines.filter { it.startsWith("#define MA_VERSION_") }.take(3)
                        .joinToString(".") { it.trim().substringAfterLast(' ') }
                }
                repository = "https://github.com/mackron/miniaudio"
                license("MIT-0 OR Unlicense")
                licenseFile = audioDir.resolve("zig/vendor/MINIAUDIO-LICENSE")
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

            register("windows-skiko-notices") {
                include("org.jetbrains.skiko:skiko-awt-runtime-windows-x64")
                name = "Skiko"
                repository = "https://github.com/JetBrains/skiko"
                license("Apache-2.0")
                licenseFile = rootProject.file("vendor/skiko/LICENSE")
                noticeFile(rootProject.file("vendor/skiko/NOTICE"))
                noticeFile(rootProject.file("patches/skiko/third-party/Skia-LICENSE.txt"))
                noticeFile(rootProject.file("patches/skiko/third-party/ICU-LICENSE.txt"))
            }
            val separator = separatorLibrary ?: windowsFfmpeg.resolve("tensorflowlite_c.dll").takeIf(File::isFile)
            if (separator != null) register("desktop-separator-runtime") {
                val digest = MessageDigest.getInstance("SHA-256")
                separator.inputStream().use { input ->
                    val bytes = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(bytes)
                        if (count < 0) break
                        digest.update(bytes, 0, count)
                    }
                }
                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                name = "Desktop separator runtime (${separator.name})"
                version = providers.gradleProperty("desktopSeparatorVersion").getOrElse("sha256:$sha256")
                val spdx = providers.gradleProperty("desktopSeparatorSpdx").orNull
                val text = providers.gradleProperty("desktopSeparatorLicense").orNull
                check((spdx == null) == (text == null)) { "Supply both desktopSeparatorSpdx and desktopSeparatorLicense" }
                if (spdx != null && text != null) {
                    license(spdx)
                    licenseFile = rootProject.file(text)
                }
                providers.gradleProperty("desktopSeparatorNotice").orNull?.let { noticeFile(rootProject.file(it)) }
            }
        }
        // Linux/macOS currently load externally supplied Foundation audio through jna.library.path.
        // Do not label those external libraries as part of this Gradle distribution.
    }
}
if (windowsHost) desktopLicenseResources.configure { dependsOn(stageWindowsDesktopAudio) }
sourceSets.named("main") {
    resources.srcDir(desktopLicenseResources.flatMap { it.noticesDirectory })
}

compose.desktop {
    application {
        mainClass = "com.mocharealm.bell.desktop.MainKt"
        buildTypes.release.proguard {
            configurationFiles.from(project.file("proguard-rules.pro"))
            if (windowsHost) {
                // Keep shrinking and JVM verification. ProGuard 7.8.0 still emits
                // invalid renderer frames when only its local-slot optimizations are disabled.
                optimize.set(false)
                configurationFiles.from(project.file("proguard-windows-rules.pro"))
            }
        }
        jvmArgs += listOf(
            "-Djellify.version=$releaseVersion",
            "-Xms64m",
            "-Xmx768m",
            "-XX:SoftMaxHeapSize=384m",
            "-XX:MinHeapFreeRatio=15",
            "-XX:MaxHeapFreeRatio=30",
            "-XX:G1PeriodicGCInterval=15000",
        )
        nativeDistributions {
            packageName = "Bell"
            packageVersion = releaseVersion
            windows {
                iconFile.set(project.file("icons/bell.ico"))
            }
            linux {
                iconFile.set(project.file("icons/bell.png"))
            }
        }
        if (windowsHost) {
            // Compose uses this JDK for ProGuard, the launcher and packaging. The daemon
            // may have no jmods, so use the complete JDK matching desktop bytecode instead.
            val home = project.extensions.getByType<JavaToolchainService>().compilerFor {
                languageVersion.set(JavaLanguageVersion.of(desktopJavaVersion))
            }.get().metadata.installationPath.asFile
            check(home.resolve("jmods/java.base.jmod").isFile) {
                "Bell Desktop requires a complete JDK $desktopJavaVersion with jmods: $home"
            }
            javaHome = home.absolutePath
            nativeDistributions {
                appResourcesRootDir.set(windowsResources)
            }
        }
    }
}

if (windowsHost) {
    // Compose reads appResourcesRootDir for both the run resources and the installed image.
    tasks.matching { it.name == "prepareAppResources" }.configureEach {
        dependsOn(stageWindowsDesktopAudio, stageWindowsDesktopChrome)
    }
}

tasks.withType<JavaExec>().configureEach {
    systemProperty("jellify.version", releaseVersion)
    if (windowsHost) {
        if ((name == "run" || name == "runRelease") &&
            providers.environmentVariable("BELL_UI_FONT_FILE").orNull.isNullOrBlank()
        ) {
            // Match the Android UI font in a local checkout without adding it to the desktop distribution.
            val uiFont = rootProject.layout.projectDirectory.file("android-app/src/main/assets/sf_pro.ttf").asFile
            if (uiFont.isFile && uiFont.canRead()) environment("BELL_UI_FONT_FILE", uiFont.absolutePath)
        }
        dependsOn(stageWindowsDesktopAudio, stageWindowsDesktopChrome)
        if (windowsChromeEnabled) {
            // createDistributable uses the Compose app resources path instead.
            systemProperty("bell.windows.nativeDir", windowsChrome.get().asFile.absolutePath)
        }
        systemProperty(
            "bell.foundation.library",
            windowsAudio.get().file("foundation_audio.dll").asFile.absolutePath,
        )
    } else {
        systemProperty(
            "jna.library.path",
            "${audioDir.resolve("zig-out/lib")}${File.pathSeparator}${audioDir.resolve("zig-out/bin")}",
        )
    }
}

// Resolve and display the two production artifacts without starting the application.
tasks.register("desktopRuntimeProvenance") {
    group = "verification"
    doLast {
        if (!System.getProperty("os.name").startsWith("Windows")) error("Windows runtime provenance requires Windows")
        val files = configurations.getByName("runtimeClasspath").resolve()
        val compose = files.single { it.name.matches(Regex("ui-desktop-[0-9].*[.]jar")) }
        val skiko = files.single { it.name.matches(Regex("skiko-awt-runtime-windows-x64-[0-9].*[.]jar")) }
        listOf(compose, skiko).forEach {
            check(it.canonicalPath.contains("windows-desktop-source")) { "Not a source-built Windows artifact: $it" }
            logger.lifecycle("Windows runtime: " + it.name + " (" + it.length() + " bytes)")
        }
    }
}
