// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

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
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.glass.BellHeaderScrollState
import com.mocharealm.bell.ui.glass.BellMenuAnchor


internal class NativeMusicMenu(val anchor: BellMenuAnchor) {
    var expanded by mutableStateOf(false)
    var items: List<MusicMenuAction> = emptyList()
    var dark: Boolean = false
}

internal class NativeMusicEntry {
    var animation: AnimatedVisibilityScope? = null
    val list = LazyListState()
    var scroll by mutableStateOf<BellHeaderScrollState?>(null)
    val menus = mutableStateMapOf<String, NativeMusicMenu>()
}

internal val LocalNativeMusicEntry = staticCompositionLocalOf<NativeMusicEntry?> { null }
internal val LocalNativeMusicPadding = staticCompositionLocalOf { PaddingValues() }
internal val LocalNativeMusicBackground = staticCompositionLocalOf<@Composable () -> Unit> { {} }
internal val LocalNativeMusicBottom = staticCompositionLocalOf { 164.dp }
