// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

internal expect class BellNavigationTab<T>
internal expect val LocalBellContactActive: ProvidableCompositionLocal<() -> Boolean>
internal expect val BellCompactDockIconSize: Dp
internal expect val BellCompactDockSize: Dp
internal expect val BellDockHeight: Dp

@Composable
internal expect fun BellDockTabStrip(
    tabs: List<BellNavigationTab<String>>,
    selected: String,
    onSelected: (String) -> Unit,
    onExpand: () -> Unit,
    compactProgress: State<Float>,
    compactSize: Dp,
    backdrop: BellBackdrop,
    modifier: Modifier,
)

@Composable
internal expect fun BellDockSearchSurface(
    modifier: Modifier,
    backdrop: BellBackdrop,
    onClick: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit,
)

@Composable
internal expect fun BellDockSearchIcon(
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    nativeCompact: Boolean = false,
)
