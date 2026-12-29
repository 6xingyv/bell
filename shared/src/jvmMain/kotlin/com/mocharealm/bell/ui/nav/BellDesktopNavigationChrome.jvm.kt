// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.github.neoruaa.glasmio.scaffold.GlasmioDesktopCaptionContentInsets
import io.github.neoruaa.glasmio.scaffold.LocalGlasmioDesktopCaptionContentInsets
import io.github.neoruaa.glasmio.scaffold.LocalGlasmioDesktopNativeSidebarMaterial
import io.github.neoruaa.glasmio.scaffold.LocalGlasmioSidebarSamplesPrivateWindowOptics

@Composable
internal actual fun BellDesktopNavigationChrome(
    caption: BellDesktopCaptionInsets,
    nativeSidebar: Boolean,
    usePrivateSidebarOptics: Boolean,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalBellDesktopCaptionInsets provides caption,
        LocalGlasmioDesktopCaptionContentInsets provides GlasmioDesktopCaptionContentInsets(
            left = caption.topBarLeft,
            right = caption.topBarRight,
            bottom = caption.appWindowButtonBottom ?: caption.topBarHeight,
            onControlBounds = caption.onAppWindowControlBounds,
        ),
        LocalGlasmioDesktopNativeSidebarMaterial provides nativeSidebar,
        LocalGlasmioSidebarSamplesPrivateWindowOptics provides usePrivateSidebarOptics,
        content = content,
    )
}
