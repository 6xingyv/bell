// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.sun.jna.Library
import com.sun.jna.Platform
import java.io.File

internal object DesktopNativeLibraries {
    const val FoundationProperty = "bell.foundation.library"
    const val AppResourcesProperty = "compose.application.resources.dir"

    // LoadLibraryExW: try dependencies next to the absolute-path DLL and in System32,
    // not in the current working directory or a Gradle daemon's inherited PATH.
    private const val WindowsSafeLoadFlags = 0x00000100 or 0x00000800

    fun foundationTarget(
        explicitPath: String? = System.getProperty(FoundationProperty),
        resources: String? = System.getProperty(AppResourcesProperty),
        searchPath: String? = System.getProperty("jna.library.path"),
        windows: Boolean = Platform.isWindows(),
    ): String {
        val explicit = explicitPath?.takeIf(String::isNotBlank)?.let(::File)
        val packaged =
            if (windows && !resources.isNullOrBlank())
                File(resources, "bell-audio/foundation_audio.dll").takeIf(File::isFile)
            else null
        val configured =
            if (windows) searchPath.orEmpty().split(File.pathSeparatorChar).asSequence()
                .filter(String::isNotBlank).map(::File).filter(File::isAbsolute)
                .map { it.resolve("foundation_audio.dll") }.firstOrNull(File::isFile)
            else null
        val candidate = explicit ?: packaged ?: configured
        if (candidate != null) {
            val path = candidate.toPath().toAbsolutePath().normalize().toFile()
            check(path.isFile) { "Native audio library not found: $path" }
            return path.path
        }
        check(!windows) { "Set -D$FoundationProperty to the absolute foundation_audio.dll path, or run via Gradle." }
        return "foundation_audio"
    }

    fun loadOptions(target: String): Map<String, Any> = buildMap {
        put(Library.OPTION_STRING_ENCODING, Charsets.UTF_8.name())
        if (Platform.isWindows() && File(target).isAbsolute)
            put(Library.OPTION_OPEN_FLAGS, WindowsSafeLoadFlags)
    }
}
