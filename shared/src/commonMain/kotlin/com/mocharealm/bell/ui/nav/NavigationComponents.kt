// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.glass.BellBackdrop
import com.mocharealm.bell.ui.glass.BellNavigationTab
import com.mocharealm.bell.ui.glass.BellSearchTransition

internal expect class NavigationChrome {
    val topTabs: Boolean
    val sidebarVisible: Boolean
    val transitionId: Long
    val idle: Boolean
    val compactProgress: State<Float>
    val scrollHintProgress: State<Float>
    val nestedScrollConnection: NestedScrollConnection
    val navigationBackdrop: BellBackdrop
    val sharedBackdrop: BellBackdrop
    val playerBackdrop: BellBackdrop
    fun toggleSidebar()
    fun expand()
}

@Composable
internal expect fun rememberNavigationChrome(
    initial: String,
    tabletMode: Boolean,
    list: LazyListState,
    scrollEnabled: Boolean,
): NavigationChrome

@Composable
internal expect fun rememberBellSearchTransition(active: Boolean): BellSearchTransition

internal expect fun Modifier.bellNavigationScrollHint(progress: State<Float>): Modifier

@Composable
internal expect fun bellNavigationTabs(selectedTab: String, rootTabIconsSelected: Boolean): List<BellNavigationTab<String>>

@Composable
internal expect fun NavigationChrome.AdaptiveScaffold(
    sidebar: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
)

@Composable
internal expect fun NavigationChrome.NavigationScaffold(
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
)

@Composable
internal expect fun NavigationChrome.Display(
    backStack: List<String>,
    onBack: () -> Unit,
    cardChange: (Any?, Any?) -> Boolean,
    content: @Composable (String, AnimatedVisibilityScope) -> Unit,
)

@Composable
internal expect fun BellPageBackdrop(
    modifier: Modifier,
    sampledContent: @Composable () -> Unit,
    overlayContent: @Composable () -> Unit,
)

@Composable
internal expect fun BellPageTitle(key: String)
