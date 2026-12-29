// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.nav.BellDesktopCaptionInsets
import com.mocharealm.bell.ui.nav.LocalBellDesktopCaptionInsets
import io.github.neoruaa.glasmio.window.MacTrafficLightBounds
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

class BellMacCaptionContentTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun nativeZoomFullscreenAndRestoreKeepTheSameContent() {
        SwingUtilities.invokeAndWait {
            val floating = MacTrafficLightBounds(12.dp, 12.dp, 72.dp, 28.dp)
            val zoomed = MacTrafficLightBounds(16.dp, 12.dp, 78.dp, 28.dp)
            val geometry = mutableStateOf<MacTrafficLightBounds?>(null)
            val inherited = BellDesktopCaptionInsets(topBarRight = 120.dp)
            var current = inherited
            var attached = 0
            var detached = 0
            val scene = ImageComposeScene(width = 160, height = 160) {
                CompositionLocalProvider(LocalBellDesktopCaptionInsets provides inherited) {
                    BellMacCaptionInsetsProvider(geometry.value) {
                        val observed = LocalBellDesktopCaptionInsets.current
                        SideEffect { current = observed }
                        DisposableEffect(Unit) {
                            attached++
                            onDispose { detached++ }
                        }
                    }
                }
            }
            try {
                val poses = listOf(
                    null to inherited,
                    floating to inherited.copy(sidebarLeft = 80.dp, sidebarTop = 36.dp),
                    zoomed to inherited.copy(sidebarLeft = 86.dp, sidebarTop = 36.dp),
                    null to inherited,
                    zoomed to inherited.copy(sidebarLeft = 86.dp, sidebarTop = 36.dp),
                    floating to inherited.copy(sidebarLeft = 80.dp, sidebarTop = 36.dp),
                )
                poses.forEachIndexed { i, (bounds, expected) ->
                    geometry.value = bounds
                    scene.render(i * 16_666_667L).close()
                    assertEquals(expected, current)
                    assertEquals(1, attached)
                    assertEquals(0, detached)
                }
            } finally {
                scene.close()
            }
            assertEquals(1, detached)
        }
    }
}
