// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.home
import com.mocharealm.bell.resources.library
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.glass.BellBackdrop
import com.mocharealm.bell.ui.glass.BellNavigationTab
import com.mocharealm.bell.ui.glass.BellSearchTransition
import com.mocharealm.bell.ui.glass.rememberBellWindowOpticsBehind
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import io.github.neoruaa.glasmio.glass.rememberSharedGlassBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.LayerBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.scaffold.GlasmioAdaptiveNavigationScaffold
import io.github.neoruaa.glasmio.scaffold.GlasmioAdaptiveNavigationState
import io.github.neoruaa.glasmio.scaffold.GlasmioNavigationLayout
import io.github.neoruaa.glasmio.scaffold.GlasmioNavigationOperation
import io.github.neoruaa.glasmio.scaffold.GlasmioNavigationPhase
import io.github.neoruaa.glasmio.scaffold.GlasmioNavigationScaffold
import io.github.neoruaa.glasmio.scaffold.GlasmioNavigationScrollState
import io.github.neoruaa.glasmio.scaffold.GlasmioPageTitle
import io.github.neoruaa.glasmio.scaffold.GlasmioSidebarTransition
import io.github.neoruaa.glasmio.scaffold.glasmioNavigationLayout
import io.github.neoruaa.glasmio.scaffold.glasmioNavigationScrollHint
import io.github.neoruaa.glasmio.scaffold.navigation.GlasmioNavDisplay
import io.github.neoruaa.glasmio.scaffold.navigation.GlasmioNavHeaderMotion
import io.github.neoruaa.glasmio.scaffold.navigation.iosPopTransitionSpec
import io.github.neoruaa.glasmio.scaffold.navigation.iosPredictivePopTransitionSpec
import io.github.neoruaa.glasmio.scaffold.navigation.iosTransitionSpec
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioAdaptiveNavigationState
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioNavigationScrollState
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioSearchTransition
import io.github.neoruaa.glasmio.ui.GlasmioTabBar
import io.github.neoruaa.glasmio.ui.GlasmioTabBarDefaults
import io.github.neoruaa.glasmio.ui.GlasmioTabItem
import org.jetbrains.compose.resources.stringResource

internal actual class NavigationChrome(
    val motion: GlasmioNavHeaderMotion,
    val adaptive: GlasmioAdaptiveNavigationState,
    val layout: GlasmioNavigationLayout,
    val scroll: GlasmioNavigationScrollState,
    val layer: LayerBackdrop,
    actual val sharedBackdrop: BellBackdrop,
    actual val playerBackdrop: BellBackdrop,
) {
    actual val topTabs: Boolean get() = layout == GlasmioNavigationLayout.TopTabs
    actual val sidebarVisible: Boolean get() = topTabs && adaptive.sidebarExpanded
    actual val transitionId: Long get() = motion.frame.value.transitionId
    actual val idle: Boolean get() = motion.frame.value.phase == GlasmioNavigationPhase.Idle
    actual val compactProgress: State<Float> get() = scroll.compactProgress
    actual val scrollHintProgress: State<Float> get() = scroll.scrollHintProgress
    actual val nestedScrollConnection: NestedScrollConnection get() = scroll.nestedScrollConnection
    actual val navigationBackdrop: BellBackdrop get() = layer
    actual fun toggleSidebar() = adaptive.toggleSidebar()
    actual fun expand() = scroll.expand()
}

@Composable
internal actual fun rememberNavigationChrome(
    initial: String,
    tabletMode: Boolean,
    list: LazyListState,
    scrollEnabled: Boolean,
): NavigationChrome {
    val motion = remember {
        GlasmioNavHeaderMotion(initial) { from, to, pop ->
            if (bellChangesRootTab(from, to, pop))
                GlasmioNavigationOperation.Tab
            else if (pop) GlasmioNavigationOperation.Pop else GlasmioNavigationOperation.Push
        }
    }
    val adaptive = rememberGlasmioAdaptiveNavigationState(initiallyExpanded = bellStartsWithExpandedSidebar())
    val layout = if (tabletMode) GlasmioNavigationLayout.TopTabs else glasmioNavigationLayout()
    val scroll = rememberGlasmioNavigationScrollState(list, enabled = !tabletMode && scrollEnabled)
    val navigationBackdrop = rememberLayerBackdrop()
    val sharedBackdrop = rememberBellWindowOpticsBehind(rememberSharedGlassBackdrop(navigationBackdrop, navigationBackdrop))
    // The diagnostic bypasses the shared half-rate raster only for the player; the
    // other navigation glass consumers still reuse the existing shared recording.
    val transitionBackdrop =
        if (useFullResolutionPlayerGlass) rememberBellWindowOpticsBehind(navigationBackdrop) else sharedBackdrop
    return remember(motion, adaptive, layout, scroll, navigationBackdrop, sharedBackdrop, transitionBackdrop) {
        NavigationChrome(motion, adaptive, layout, scroll, navigationBackdrop, sharedBackdrop, transitionBackdrop)
    }
}

@Composable
internal actual fun rememberBellSearchTransition(active: Boolean): BellSearchTransition =
    rememberGlasmioSearchTransition(active)

internal actual fun Modifier.bellNavigationScrollHint(progress: State<Float>): Modifier =
    glasmioNavigationScrollHint(progress)

@Composable
internal actual fun bellNavigationTabs(selectedTab: String, rootTabIconsSelected: Boolean): List<BellNavigationTab<String>> {
    val homeLabel = stringResource(Res.string.home)
    val libraryLabel = stringResource(Res.string.library)
    return listOf(
        GlasmioTabItem(
            Routes.Home,
            homeLabel,
            SfSymbol.PrivateHomeFilled,
        ),
        GlasmioTabItem(
            Routes.Library,
            libraryLabel,
            if (rootTabIconsSelected && selectedTab == Routes.Library)
                SfSymbol.SquareStackFilled
            else SfSymbol.SquareStack,
        ),
    )
}

@Composable
internal actual fun NavigationChrome.AdaptiveScaffold(
    sidebar: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    GlasmioAdaptiveNavigationScaffold(
        state = adaptive,
        layout = layout,
        sidebarTransition = GlasmioSidebarTransition.Automatic,
        contentBackdrop = layer,
        sidebar = sidebar,
        overlay = overlay,
        content = content,
    )
}

@Composable
internal actual fun NavigationChrome.NavigationScaffold(
    tabs: List<BellNavigationTab<String>>,
    selected: String,
    searchLabel: String,
    tabletMode: Boolean,
    searchFocused: Boolean,
    header: (String) -> MusicHeader,
    entry: (String) -> NativeMusicEntry,
    onBack: () -> Unit,
    onTab: (String) -> Unit,
    onSearch: () -> Unit,
    onSearchBounds: (Rect?) -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    GlasmioNavigationScaffold(
        motion = motion,
        contentBackdrop = layer,
        headerBackdrop = sharedBackdrop,
        topBarPreferredWidth =
            if (topTabs)
                GlasmioTabBarDefaults.preferredWidth(tabs, showsSidebar = true)
            else null,
        header = { key ->
            val name = key as String
            nativeMusicHeaderSpec(
                name = name,
                spec = header(name),
                page = entry(name),
                searchFocused = searchFocused,
                tabletMode = tabletMode,
                onBack = onBack,
            )
        },
        topBar =
            if (topTabs)
                ({ availableWidth ->
                    GlasmioTabBar(
                        tabs,
                        selected,
                        onTab,
                        onSearch,
                        searchLabel,
                        searchLabel = searchLabel,
                        onSidebarToggle = adaptive::toggleSidebar,
                        onSearchBoundsChanged = onSearchBounds,
                        modifier =
                            Modifier.widthIn(max = availableWidth)
                                .onGloballyPositioned {
                                    adaptive.tabBarBounds.value = it.boundsInWindow()
                                },
                    )
                })
            else null,
        content = content,
    )
}

@Composable
internal actual fun NavigationChrome.Display(
    backStack: List<String>,
    onBack: () -> Unit,
    cardChange: (Any?, Any?) -> Boolean,
    content: @Composable (String, AnimatedVisibilityScope) -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val density = LocalDensity.current.density
    fun AnimatedContentTransitionScope<Scene<String>>.transitionOverride(pop: Boolean) =
        when {
            cardChange(initialState.entries.lastOrNull()?.contentKey, targetState.entries.lastOrNull()?.contentKey) ->
                fadeIn(tween(AlbumNavigationDurationMillis), initialAlpha = 1f) togetherWith
                    fadeOut(tween(AlbumNavigationDurationMillis), targetAlpha = 1f)
            rootTabChange(searchReturn = pop) -> fadeIn() togetherWith fadeOut()
            else -> null
        }
    GlasmioNavDisplay(
        backStack = backStack,
        motion = motion,
        onBack = onBack,
        transitionSpec = { transitionOverride(false) ?: iosTransitionSpec<String>(direction, density).invoke(this) },
        popTransitionSpec = { transitionOverride(true) ?: iosPopTransitionSpec<String>(direction, density).invoke(this) },
        predictivePopTransitionSpec = { edge ->
            transitionOverride(true) ?: iosPredictivePopTransitionSpec<String>(direction, density).invoke(this, edge)
        },
        entryProvider = { key ->
            NavEntry(key = key, contentKey = key) { content(key, LocalNavAnimatedContentScope.current) }
        },
    )
}

@Composable
internal actual fun BellPageBackdrop(
    modifier: Modifier,
    sampledContent: @Composable () -> Unit,
    overlayContent: @Composable () -> Unit,
) {
    GlasmioBackdropHost(modifier, sampledContent = { sampledContent() }, overlayContent = { overlayContent() })
}

@Composable
internal actual fun BellPageTitle(key: String) = GlasmioPageTitle(key)
