// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import androidx.navigation3.scene.Scene
import com.mocharealm.bell.ui.composables.MusicMenuAction
import io.github.neoruaa.glasmio.glass.GlasmioMenuAnchorState
import io.github.neoruaa.glasmio.scaffold.GlasmioHeaderScrollState

internal val rootPages = setOf(Routes.Home, Routes.Library, Routes.Search)

internal class NativeMusicMenu(val anchor: GlasmioMenuAnchorState) {
    var expanded by mutableStateOf(false)
    var items: List<MusicMenuAction> = emptyList()
    var dark: Boolean = false
}

internal class NativeMusicEntry {
    var animation: AnimatedVisibilityScope? = null
    val list = LazyListState()
    var scroll by mutableStateOf<GlasmioHeaderScrollState?>(null)
    val menus = mutableStateMapOf<String, NativeMusicMenu>()
}

internal val LocalNativeMusicEntry = staticCompositionLocalOf<NativeMusicEntry?> { null }
internal val LocalNativeMusicPadding = staticCompositionLocalOf { PaddingValues() }
internal val LocalNativeMusicBackground = staticCompositionLocalOf<@Composable () -> Unit> { {} }
internal val LocalNativeMusicBottom = staticCompositionLocalOf { 164.dp }

/** Uses the same scaffold, NavDisplay, header clock and scroll adapter as Glasmio's sample. */
internal fun AnimatedContentTransitionScope<Scene<String>>.rootTabChange(
    searchReturn: Boolean = false
): Boolean {
    val from = initialState.entries.lastOrNull()?.contentKey
    val to = targetState.entries.lastOrNull()?.contentKey
    return (from in rootPages && to in rootPages) ||
        to == Routes.Search ||
        (searchReturn && from == Routes.Search)
}
