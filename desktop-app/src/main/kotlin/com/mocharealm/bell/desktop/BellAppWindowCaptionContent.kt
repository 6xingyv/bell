// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import com.mocharealm.bell.ui.nav.LocalBellDesktopCaptionInsets
import io.github.neoruaa.glasmio.window.hasPackagedWindowsAppWindowCaption
import io.github.neoruaa.glasmio.window.rememberWindowsAppWindowCaption

internal fun desktopAppWindowCaptionOptIn(): Boolean =
    System.getProperty("os.name").startsWith("Windows") &&
        when (System.getenv("BELL_WINDOWS_APPWINDOW_CAPTION")) {
            "0" -> false
            "1" -> true
            else -> hasPackagedWindowsAppWindowCaption()
        }

@Composable
internal fun FrameWindowScope.BellAppWindowCaptionContent(
    darkAppearance: Boolean,
    content: @Composable (Boolean) -> Unit,
) {
    val controls = remember { mutableStateMapOf<Any, Rect>() }
    val placeControl: (Any, Rect?) -> Unit = remember {
        { key, bounds ->
            if (bounds == null) controls.remove(key)
            else if (controls[key] != bounds) controls[key] = bounds
            Unit
        }
    }
    val area = rememberWindowsAppWindowCaption(
        enabled = true,
        interactiveBounds = { controls.values.toList() },
        allowSynchronousLiveResize = true,
        darkAppearance = darkAppearance,
    )
    val base = LocalBellDesktopCaptionInsets.current
    val insets = if (area == null) base else with(LocalDensity.current) {
        base.copy(
            topBarLeft = area.leftPx.toDp(),
            topBarRight = area.rightPx.toDp(),
            // Keep the original player clearance. Tall only changes the system buttons.
            topBarHeight = 32.dp,
            appWindowButtonBottom = area.heightPx.toDp(),
            onAppWindowControlBounds = placeControl,
        )
    }
    // No heading or spacer: the app and its backgrounds paint from the client origin.
    CompositionLocalProvider(LocalBellDesktopCaptionInsets provides insets) { content(area != null) }
}
