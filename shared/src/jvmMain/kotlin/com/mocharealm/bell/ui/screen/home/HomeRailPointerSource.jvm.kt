// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.LocalAwtWindow
import io.github.neoruaa.glasmio.window.WindowsPointerSource
import io.github.neoruaa.glasmio.window.rememberWindowsPointerSource

private val compatibility = mutableStateOf(HomeRailPointerSource.Compatibility)
private val windows = System.getProperty("os.name").startsWith("Windows")

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun rememberHomeRailPointerSource(): State<HomeRailPointerSource> {
    if (!windows) return compatibility
    val source = rememberWindowsPointerSource(LocalAwtWindow.current)
    return remember(source) {
        derivedStateOf {
            when (source.value) {
                WindowsPointerSource.Unknown -> HomeRailPointerSource.Unknown
                WindowsPointerSource.Mouse -> HomeRailPointerSource.Mouse
                WindowsPointerSource.Touch,
                WindowsPointerSource.Touchpad,
                WindowsPointerSource.Pen -> HomeRailPointerSource.NonMouse
            }
        }
    }
}
