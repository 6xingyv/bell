// SPDX-License-Identifier: LicenseRef-Mocha-1.0
pluginManagement {
    includeBuild("vendor/licenser")

    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        if (providers.gradleProperty("localMavenRepo").isPresent) {
            maven {
                url = uri(providers.gradleProperty("localMavenRepo").get())
                content { includeGroupByRegex("com\\.mocharealm.*") }
            }
        }
        google()
        mavenCentral()
    }
}

// The shared rule also runs in the independent Glasmio Desktop build.
apply(from = "gradle/windows-desktop/source-build.settings.gradle")

rootProject.name = "Bell"

// The Windows desktop path already built JetBrains Compose from its source.
// A desktop-only Gradle invocation need not configure Google's AndroidX build as well.
val includesAndroidTasks = gradle.startParameter.taskNames.any { request ->
    request.contains("android", ignoreCase = true) ||
        request.trimStart(':').lowercase() in setOf("assemble", "build", "bundle", "check")
}
val usePublishedAndroidCompose = providers.gradleProperty("bell.usePublishedComposeUi")
    .map(String::toBoolean)
    .getOrElse(extra.has("windowsSourceDependenciesApplied") && !includesAndroidTasks)
if (!usePublishedAndroidCompose) {
    includeBuild("vendor/androidx") {
        dependencySubstitution {
            listOf("ui", "ui-graphics").forEach { artifact ->
                substitute(module("androidx.compose.ui:$artifact"))
                    .using(project(":compose:ui:$artifact"))
                substitute(module("androidx.compose.ui:$artifact-android"))
                    .using(project(":compose:ui:$artifact"))
            }
        }
    }
}

include(":core:domain", ":core:data", ":core:playback")

project(":core:domain").projectDir = file("core/domain")

project(":core:data").projectDir = file("core/data")

project(":core:playback").projectDir = file("core/playback")

include(":shared", ":android-app", ":desktop-app")

// Optional preview/test checkout. Normal builds continue to use the submodule,
// and this property never updates its working tree or gitlink.
val glasmioDir = providers.gradleProperty("bell.glasmioDir")
    .map { file(it) }
    .getOrElse(file("vendor/Glasmio"))
listOf("core", "glass", "icons", "ui", "scaffold").forEach {
    include(":glasmio-$it")
    project(":glasmio-$it").projectDir = glasmioDir.resolve("glasmio-$it")
}


// The desktop modules are an isolated, pure-JVM build. Distinct coordinates keep Android
// project dependencies above on the Android variants and permit desktop integration tests.
includeBuild(glasmioDir.resolve("desktop")) {
    name = "glasmio-desktop"
    dependencySubstitution {
        substitute(module("io.github.neoruaa.glasmio.desktop:glasmio-scaffold"))
            .using(project(":glasmio-scaffold"))
        substitute(module("io.github.neoruaa.glasmio.desktop:glasmio-window"))
            .using(project(":glasmio-window"))
    }
}

// Optional local lyrics-ui checkout. Published dependencies remain the default.
providers.gradleProperty("bell.lyricsUiDir").orNull?.let { path ->
    val lyricsUi = file(path)
    require(lyricsUi.resolve("settings.gradle.kts").isFile) {
        "-Pbell.lyricsUiDir must point to an accompanist lyrics-ui checkout"
    }
    includeBuild(lyricsUi) {
        name = "accompanist-lyrics-ui-local"
        dependencySubstitution {
            substitute(module("com.mocharealm.accompanist:lyrics-ui"))
                .using(project(":src"))
        }
    }
}
