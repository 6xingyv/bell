// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** Bell screen content owns spacing and state; supported hosts own the actual glass and window. */
internal expect interface BellBackdrop

internal expect class BellGlassColors {
    val isDark: Boolean
    val content: Color
    val secondaryContent: Color
    val tertiaryContent: Color
    val accent: Color
    val groupedBackground: Color
    val elevatedBackground: Color
}

internal expect val LocalBellGlassColors: ProvidableCompositionLocal<BellGlassColors>
internal expect val LocalBellBlurBackdrop: ProvidableCompositionLocal<BellBackdrop>
internal expect val LocalBellSheetPadding: ProvidableCompositionLocal<PaddingValues>

internal expect fun bellGlassColors(dark: Boolean, accent: Color): BellGlassColors
internal expect fun BellGlassColors.withElevatedGroupBackground(): BellGlassColors

internal expect class BellSheetState {
    val isLarge: Boolean
    suspend fun expand()
}

@Composable
internal expect fun rememberBellSheetState(skipPartiallyExpanded: Boolean = true): BellSheetState

@Composable
internal expect fun bellSheetScrollEdge(state: LazyListState): Float

@Composable
internal expect fun BellSheet(
    title: String,
    onDismissRequest: () -> Unit,
    visible: Boolean = true,
    skipPartiallyExpanded: Boolean = true,
    backdrop: BellBackdrop? = null,
    sheetState: BellSheetState? = null,
    contentWindowInsets: (@Composable () -> WindowInsets)? = null,
    windowOverlay: (@Composable BoxScope.() -> Unit)? = null,
    topBarBlurProgress: Float = 0f,
    contentBackground: (@Composable BoxScope.() -> Unit)? = null,
    topBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
)

@Composable
internal expect fun BellSheetTopBar(
    title: String,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
)

@Composable
internal expect fun BellSheetToolbarButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    navigationSurfaceColor: Color? = null,
    content: @Composable BoxScope.() -> Unit,
)

@Composable
internal expect fun bellKeepMenuRecording(backdrop: BellBackdrop? = null)
