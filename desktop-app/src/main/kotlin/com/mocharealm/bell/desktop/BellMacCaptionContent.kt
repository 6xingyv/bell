// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import com.mocharealm.bell.ui.nav.LocalBellDesktopCaptionInsets
import io.github.neoruaa.glasmio.window.MacTrafficLightBounds
import io.github.neoruaa.glasmio.window.rememberMacTrafficLightBounds

/** Only the original decorated main Window extends under the native macOS caption. */
@Composable
internal fun FrameWindowScope.BellMacCaptionContent(content: @Composable () -> Unit) {
    BellMacCaptionInsetsProvider(rememberMacTrafficLightBounds(extendContent = true), content)
}

@Composable
internal fun BellMacCaptionInsetsProvider(bounds: MacTrafficLightBounds?, content: @Composable () -> Unit) {
    val current = LocalBellDesktopCaptionInsets.current
    val spacing = 8.dp // breathing room outside the measured native hit rectangles
    val insets = if (bounds == null) current else current.copy(
        sidebarLeft = bounds.right + spacing,
        sidebarTop = bounds.bottom + spacing,
    )
    // Keep the same subtree across native fullscreen, Zoom and Restore.
    // Replacing the provider with a bare content() call would dispose and rebuild
    // BellApp, losing its scroll position and any open player transition.
    CompositionLocalProvider(LocalBellDesktopCaptionInsets provides insets, content = content)
}
