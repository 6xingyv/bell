// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf

private val compatibility = mutableStateOf(HomeRailPointerSource.Compatibility)

@Composable
internal actual fun rememberHomeRailPointerSource(): State<HomeRailPointerSource> =
    compatibility
