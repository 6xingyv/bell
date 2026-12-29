// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable

@Composable
internal actual fun BellDesktopNavigationChrome(
    caption: BellDesktopCaptionInsets,
    nativeSidebar: Boolean,
    usePrivateSidebarOptics: Boolean,
    content: @Composable () -> Unit,
) = content()
