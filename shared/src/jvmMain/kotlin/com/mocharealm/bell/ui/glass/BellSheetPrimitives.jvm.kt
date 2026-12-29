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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import com.mocharealm.bell.ui.composables.RequireMusicMenuRecording
import io.github.neoruaa.glasmio.core.GlassColors
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlassSurfaceStyle
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.render.Backdrop
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioHeaderScrollEdge
import io.github.neoruaa.glasmio.ui.GlasmioBottomSheet
import io.github.neoruaa.glasmio.ui.GlasmioIconButton
import io.github.neoruaa.glasmio.ui.GlasmioSheetState
import io.github.neoruaa.glasmio.ui.GlasmioSheetToolbarButton
import io.github.neoruaa.glasmio.ui.GlasmioSheetTopToolbar
import io.github.neoruaa.glasmio.ui.GlasmioSheetValue
import io.github.neoruaa.glasmio.ui.LocalGlasmioSheetContentPadding
import io.github.neoruaa.glasmio.ui.rememberGlasmioSheetState
import androidx.compose.runtime.remember

internal actual typealias BellBackdrop = Backdrop
internal actual typealias BellGlassColors = GlassColors

internal actual val LocalBellGlassColors: ProvidableCompositionLocal<BellGlassColors> get() = LocalGlassColors
internal actual val LocalBellBlurBackdrop: ProvidableCompositionLocal<BellBackdrop> get() = LocalBlurBackdrop
internal actual val LocalBellSheetPadding: ProvidableCompositionLocal<PaddingValues> get() = LocalGlasmioSheetContentPadding

internal actual fun bellGlassColors(dark: Boolean, accent: Color): BellGlassColors = defaultGlassColors(dark, accent)
internal actual fun BellGlassColors.withElevatedGroupBackground(): BellGlassColors = copy(groupedBackground = elevatedBackground)

internal actual class BellSheetState internal constructor(internal val native: GlasmioSheetState) {
    actual val isLarge: Boolean get() = native.currentValue == GlasmioSheetValue.Large
    actual suspend fun expand() { native.expand() }
}

@Composable
internal actual fun rememberBellSheetState(skipPartiallyExpanded: Boolean): BellSheetState {
    val native = rememberGlasmioSheetState(skipPartiallyExpanded)
    return remember(native) { BellSheetState(native) }
}

@Composable
internal actual fun bellSheetScrollEdge(state: LazyListState): Float = rememberGlasmioHeaderScrollEdge(state)

@Composable
internal actual fun BellSheet(
    title: String,
    onDismissRequest: () -> Unit,
    visible: Boolean,
    skipPartiallyExpanded: Boolean,
    backdrop: BellBackdrop?,
    sheetState: BellSheetState?,
    contentWindowInsets: (@Composable () -> WindowInsets)?,
    windowOverlay: (@Composable BoxScope.() -> Unit)?,
    topBarBlurProgress: Float,
    contentBackground: (@Composable BoxScope.() -> Unit)?,
    topBar: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlasmioBottomSheet(
        title = title,
        onDismissRequest = onDismissRequest,
        visible = visible,
        skipPartiallyExpanded = skipPartiallyExpanded,
        backdrop = backdrop ?: LocalBlurBackdrop.current,
        sheetState = sheetState?.native ?: rememberGlasmioSheetState(skipPartiallyExpanded),
        contentWindowInsets = contentWindowInsets ?: { WindowInsets.statusBars.union(WindowInsets.ime) },
        windowOverlay = windowOverlay,
        topBarBlurProgress = topBarBlurProgress,
        contentBackground = contentBackground,
        topBar = topBar,
        content = content,
    )
}

@Composable
internal actual fun BellSheetTopBar(title: String, navigation: (@Composable () -> Unit)?, actions: @Composable RowScope.() -> Unit) {
    GlasmioSheetTopToolbar(title, navigation = navigation, actions = actions)
}

@Composable
internal actual fun BellSheetToolbarButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    navigationSurfaceColor: Color?,
    content: @Composable BoxScope.() -> Unit,
) {
    if (navigationSurfaceColor == null)
        GlasmioSheetToolbarButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    else
        GlasmioIconButton(onClick = onClick, modifier = modifier, enabled = enabled,
            style = GlassSurfaceStyle.Navigation, navigationSurfaceColor = navigationSurfaceColor, content = content)
}

@Composable
internal actual fun bellKeepMenuRecording(backdrop: BellBackdrop?) {
    RequireMusicMenuRecording(backdrop ?: LocalBlurBackdrop.current)
}
