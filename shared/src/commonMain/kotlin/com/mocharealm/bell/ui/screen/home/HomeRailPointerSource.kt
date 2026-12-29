// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State

// Compatibility is a platform without Windows physical-source support in this
// code path. Unknown is a Windows HWND whose latest source isn't identifiable.
internal enum class HomeRailPointerSource {
    Compatibility, Unknown, Mouse, NonMouse,
}

@Composable
internal expect fun rememberHomeRailPointerSource(): State<HomeRailPointerSource>
