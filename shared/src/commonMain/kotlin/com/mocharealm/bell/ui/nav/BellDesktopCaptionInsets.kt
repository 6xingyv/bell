// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Native control exclusion in client-space dp, in physical (not locale) directions.
 * Zero is the normal decorated-window, fullscreen and unrecognized-backend fallback.
 * These values are only for inner controls, never for padding the application window.
 */
@Immutable
data class BellDesktopCaptionInsets(
    val topBarRight: Dp = 0.dp,
    val sidebarLeft: Dp = 0.dp,
    val sidebarTop: Dp = 0.dp,
    val topBarLeft: Dp = 0.dp,
    val topBarHeight: Dp = 0.dp,
    /** Standalone desktop title strip outside sidebar mode; for navigation only. */
    val navigationTop: Dp = 0.dp,
    val onAppWindowControlBounds: ((Any, Rect?) -> Unit)? = null,
    /** Actual native button bottom, used for horizontal exclusion only. */
    val appWindowButtonBottom: Dp? = null,
)

val LocalBellDesktopCaptionInsets = staticCompositionLocalOf { BellDesktopCaptionInsets() }

/** State reported by a desktop host that can apply native material to the window. */
@Immutable
data class BellDesktopSidebarMaterial(
    val active: Boolean = false,
    val onSidebarVisibleChanged: (Boolean) -> Unit = {},
)

val LocalBellDesktopSidebarMaterial = staticCompositionLocalOf { BellDesktopSidebarMaterial() }

/** Only a supported desktop host can replace the app's default window fills. */
val LocalBellDefaultWindowBackdrop = staticCompositionLocalOf { false }


private fun Dp.validCaptionExtent(): Dp = takeIf { it.value.isFinite() && it > 0.dp } ?: 0.dp

/** Rows below the macOS caption are not indented. When space is tight, move only the toolbar down. */
internal fun BellDesktopCaptionInsets.sidebarToolbarExclusion(
    width: Dp,
    overlapsNativeControls: Boolean,
): PaddingValues.Absolute {
    if (!overlapsNativeControls) return PaddingValues.Absolute()
    val left = sidebarLeft.validCaptionExtent()
    val top = sidebarTop.validCaptionExtent()
    return if (left > 0.dp && width >= left + 132.dp)
        PaddingValues.Absolute(left = left)
    else PaddingValues.Absolute(top = top)
}

/** All foreground controls can clear one top band; the player glass does not consume it. */
internal fun BellDesktopCaptionInsets.playerForegroundTop(windowHeight: Dp): Dp =
    maxOf(topBarHeight.validCaptionExtent(), sidebarTop.validCaptionExtent())
        .coerceAtMost(windowHeight.validCaptionExtent() / 3)

@Composable
internal expect fun BellDesktopNavigationChrome(
    caption: BellDesktopCaptionInsets,
    nativeSidebar: Boolean,
    usePrivateSidebarOptics: Boolean,
    content: @Composable () -> Unit,
)

@Composable
internal fun bellAppWindowCaptionControl(): Modifier {
    val publish = LocalBellDesktopCaptionInsets.current.onAppWindowControlBounds ?: return Modifier
    val key = remember { Any() }
    DisposableEffect(publish, key) { onDispose { publish(key, null) } }
    return Modifier.onGloballyPositioned { publish(key, it.boundsInRoot()) }
}
