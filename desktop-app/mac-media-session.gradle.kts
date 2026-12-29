// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import java.util.Locale
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.SourceSetContainer

if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
    val macArch = when (val arch = System.getProperty("os.arch").lowercase(Locale.ROOT)) {
        "aarch64", "arm64" -> "arm64"
        "amd64", "x86_64" -> "x86_64"
        else -> error("Unsupported macOS JVM architecture: $arch")
    }
    val root = layout.buildDirectory.dir("generated/bellMacMediaSession")
    val binary = root.map { it.file("bell-native/macos/$macArch/libBellMediaSession.dylib") }
    val src = layout.projectDirectory.file("src/main/native/macos/BellMacMediaSession.m")
    val jni = file(System.getProperty("java.home")).resolve("include")
    val buildBellMacMediaSession = tasks.register<Exec>("buildBellMacMediaSession") {
        inputs.file(src)
        inputs.property("arch", macArch)
        outputs.file(binary)
        executable("xcrun")
        args(
            "--sdk", "macosx", "clang",
            "-arch", macArch, "-mmacosx-version-min=10.15",
            "-std=gnu11", "-fobjc-arc", "-fblocks", "-dynamiclib",
            "-I", jni.path, "-I", jni.resolve("darwin").path,
            "-framework", "AppKit", "-framework", "MediaPlayer",
            src.asFile.path, "-o", binary.get().asFile.path,
        )
        doFirst { binary.get().asFile.parentFile.mkdirs() }
    }
    extensions.getByType<SourceSetContainer>().named("main") {
        resources.srcDir(root)
    }
    tasks.named("processResources") {
        dependsOn(buildBellMacMediaSession)
    }
}
