// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.GlassSurfaceStyle
import io.github.neoruaa.glasmio.glass.LocalBottomControlContactMemberActive
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.ui.CompactBottomControlIconSize
import io.github.neoruaa.glasmio.ui.CompactBottomControlSize
import io.github.neoruaa.glasmio.ui.GlasmioNavigationBar
import io.github.neoruaa.glasmio.ui.GlasmioTabItem
import io.github.neoruaa.glasmio.ui.NavigationBarSurfaceHeight

internal actual typealias BellNavigationTab<T> = GlasmioTabItem<T>
internal actual val LocalBellContactActive: ProvidableCompositionLocal<() -> Boolean>
    get() = LocalBottomControlContactMemberActive
internal actual val BellCompactDockIconSize: Dp get() = CompactBottomControlIconSize
internal actual val BellCompactDockSize: Dp get() = CompactBottomControlSize
internal actual val BellDockHeight: Dp get() = NavigationBarSurfaceHeight

@Composable
internal actual fun BellDockTabStrip(
    tabs: List<BellNavigationTab<String>>,
    selected: String,
    onSelected: (String) -> Unit,
    onExpand: () -> Unit,
    compactProgress: State<Float>,
    compactSize: Dp,
    backdrop: BellBackdrop,
    modifier: Modifier,
) {
    GlasmioNavigationBar(tabs, selected, onSelected, onExpand, compactProgress, compactSize,
        backdrop = backdrop, modifier = modifier, keepCompactAccent = true)
}

@Composable
internal actual fun BellDockSearchSurface(
    modifier: Modifier,
    backdrop: BellBackdrop,
    onClick: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit,
) {
    GlassSurface(
        modifier = modifier, backdrop = backdrop, shape = Capsule(), style = GlassSurfaceStyle.Navigation,
        nativeNavigationFlex = true, onClick = onClick, content = content,
    )
}

@Composable
internal actual fun BellDockSearchIcon(tint: Color, size: Dp, modifier: Modifier, nativeCompact: Boolean) {
    if (nativeCompact)
        SfIcon(SfSymbol.Search, null, modifier, tint = tint, size = size,
            fontSize = 18.sp, weight = FontWeight.Medium, fitGlyphToBounds = false)
    else SfIcon(SfSymbol.Search, null, modifier, tint = tint, size = size)
}
