// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import com.mocharealm.bell.ui.screen.home.composables.HomeRailHover
import com.mocharealm.bell.ui.screen.home.composables.observeHomeRailHover

internal actual fun PointerEvent.isHighResolutionRailWheel(): Boolean = false

internal actual fun PointerEvent.homeRailNativeHoverKind(): PointerEventType? = null

@Composable
internal actual fun Modifier.syncHomeRailHover(
    hover: HomeRailHover,
    source: State<HomeRailPointerSource>,
): Modifier = observeHomeRailHover(hover, source)
