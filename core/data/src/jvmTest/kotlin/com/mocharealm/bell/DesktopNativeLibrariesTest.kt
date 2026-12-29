// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.platform.DesktopNativeLibraries
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesktopNativeLibrariesTest {
    @Test fun windowsPrefersExplicitThenPackagedAbsolutePaths() {
        val dir = Files.createTempDirectory("Bell Windows DLL 路径").toFile()
        try {
            val resources = dir.resolve("resources")
            val packaged = resources.resolve("bell-audio/foundation_audio.dll")
            val explicit = dir.resolve("built/foundation_audio.dll")
            for (file in listOf(explicit, packaged)) {
                file.parentFile.mkdirs()
                file.createNewFile()
            }
            assertEquals(explicit.absolutePath,
                DesktopNativeLibraries.foundationTarget(explicit.path, resources.path, null, windows = true))
            assertEquals(packaged.absolutePath,
                DesktopNativeLibraries.foundationTarget(null, resources.path, explicit.parent, windows = true))
            assertEquals(explicit.absolutePath,
                DesktopNativeLibraries.foundationTarget(null, null, explicit.parent, windows = true))
            assertFailsWith<IllegalStateException> {
                DesktopNativeLibraries.foundationTarget(dir.resolve("missing.dll").path, resources.path, null, windows = true)
            }
            assertFailsWith<IllegalStateException> {
                DesktopNativeLibraries.foundationTarget(null, null, ".", windows = true)
            }
            assertEquals("foundation_audio",
                DesktopNativeLibraries.foundationTarget(null, null, null, windows = false))
        } finally {
            dir.deleteRecursively()
        }
    }
}
