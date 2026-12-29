// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import com.mocharealm.bell.ui.screen.home.composables.HomeRailHover

internal expect fun PointerEvent.isHighResolutionRailWheel(): Boolean

/** Recovers an original hover event when a desktop backend emits Unknown for its deduplication. */
internal expect fun PointerEvent.homeRailNativeHoverKind(): PointerEventType?

/** Observe rail hover through the platform window or Compose pointer dispatch. */
@Composable
internal expect fun Modifier.syncHomeRailHover(
    hover: HomeRailHover,
    source: State<HomeRailPointerSource>,
): Modifier
