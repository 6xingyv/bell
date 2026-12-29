// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.nav.LocalMusicAnimatedScope
import com.mocharealm.bell.ui.nav.LocalMusicSharedScope
import io.github.neoruaa.glasmio.core.IosTypography
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.CrossWindowBackdrop
import io.github.neoruaa.glasmio.glass.GlasmioMenuAnchorState
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.LocalGlasmioSrcOverPageForeground
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.scaffold.GlasmioHeaderScrollState
import io.github.neoruaa.glasmio.scaffold.GlasmioPageBody
import io.github.neoruaa.glasmio.scaffold.GlasmioPullToRefreshBox
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioHeaderCollapseState
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioHeaderScrollEdgeState

private val windowsBoundedForeground = System.getProperty("os.name", "").startsWith("Windows")

internal actual typealias BellMenuAnchor = GlasmioMenuAnchorState
internal actual typealias BellHeaderScrollState = GlasmioHeaderScrollState
internal actual fun bellHeaderScroll(titleCollapse: () -> Float, edgeProgress: () -> Float): BellHeaderScrollState =
    GlasmioHeaderScrollState(titleCollapse, edgeProgress)

@Composable
internal actual fun bellHeaderCollapse(state: LazyListState): State<Float> = rememberGlasmioHeaderCollapseState(state)

@Composable
internal actual fun bellHeaderEdge(state: LazyListState): State<Float> = rememberGlasmioHeaderScrollEdgeState(state)

@Composable
internal actual fun bellNativeLargeTitle(): TextStyle = IosTypography.largeTitle

@Composable
internal actual fun BellPageBody(
    contentPadding: PaddingValues,
    modifier: Modifier,
    backgroundColor: Color,
    topBarBlurProgress: () -> Float,
    background: (@Composable BoxScope.() -> Unit)?,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val pageBackdrop = rememberLayerBackdrop()
    val modalConsumers = remember { mutableIntStateOf(0) }
    val modalBackdrop = remember(pageBackdrop, modalConsumers) {
        CrossWindowBackdrop(
            pageBackdrop,
            onObserveSource = {
                Snapshot.withoutReadObservation { modalConsumers.intValue++ }
                val release: () -> Unit = {
                    Snapshot.withoutReadObservation { modalConsumers.intValue-- }
                }
                release
            },
        )
    }
    val opticalModalBackdrop = rememberBellWindowOpticsBehind(modalBackdrop)
    val sourceOverForeground = windowsBoundedForeground && LocalBellSrcOverScrollForeground.current &&
        LocalMusicAnimatedScope.current?.transition?.isRunning != true &&
        LocalMusicSharedScope.current?.isTransitionActive != true
    CompositionLocalProvider(
        LocalBlurBackdrop provides opticalModalBackdrop,
        LocalGlasmioSrcOverPageForeground provides sourceOverForeground,
    ) {
        GlasmioPageBody(contentPadding, topBarBlurProgress, modifier, backgroundColor,
            backdrop = pageBackdrop, background = background,
            captureFullBackdrop = modalConsumers.intValue > 0, content = content)
    }
}

@Composable
internal actual fun BellPageRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier,
    indicatorPadding: PaddingValues,
    content: @Composable BoxScope.() -> Unit,
) {
    GlasmioPullToRefreshBox(
        isRefreshing = isRefreshing, onRefresh = onRefresh, modifier = modifier,
        indicatorPadding = indicatorPadding, content = content,
    )
}
