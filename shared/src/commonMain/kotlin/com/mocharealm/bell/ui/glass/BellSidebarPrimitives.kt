// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.nav.SidebarMaterialForeground

internal expect fun BellGlassColors.withSidebarForeground(foreground: SidebarMaterialForeground): BellGlassColors
internal expect fun bellSidebarButtonSpring(): FiniteAnimationSpec<Float>
internal expect val bellSidebarToolbarControlHeight: Dp

@Composable
internal expect fun bellGlassBodyStyle(): TextStyle

@Composable
internal expect fun BellSidebarScaffold(
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
)

@Composable
internal expect fun BellSidebarToolbar(
    leading: @Composable RowScope.() -> Unit,
    trailing: @Composable RowScope.() -> Unit,
)

@Composable
internal expect fun BellSidebarSurface(
    modifier: Modifier,
    onClick: (() -> Unit)?,
    morphProgress: State<Float>? = null,
    morphCaptureWidth: Dp = Dp.Unspecified,
    content: @Composable BoxScope.() -> Unit,
)

@Composable
internal expect fun BellSidebarRow(
    title: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit = {},
    leadingControl: @Composable () -> Unit = {},
    contentIndent: Dp = 0.dp,
)

@Composable
internal expect fun BellSidebarToggleIcon()

@Composable
internal expect fun BellSidebarDisclosure(color: Color, modifier: Modifier)

@Composable
internal expect fun BellSidebarHomeIcon(color: Color)
