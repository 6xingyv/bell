// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Dp
import io.github.neoruaa.glasmio.scaffold.navigation.LocalGlasmioWindowTransitionCornerRadius

/** Provides the single Glasmio corner value without exporting a duplicate Bell local. */
@Composable
fun BellWindowTransitionCorners(radius: Dp, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGlasmioWindowTransitionCornerRadius provides radius, content = content)
}

@Composable
internal actual fun playerWindowCorners(): PlayerWindowCorners =
    musicCorners(LocalGlasmioWindowTransitionCornerRadius.current)

internal actual val usePlayerCanvasClip: Boolean = false

// Opt-in Windows/JVM diagnostic. Affects only the in-flight player glass.
internal val useFullResolutionPlayerGlass: Boolean =
    System.getenv("BELL_PLAYER_GLASS_FULL_RES") == "1"
