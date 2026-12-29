// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Session

@Composable
internal actual fun bellUsesTabletNavigation(): Boolean {
    val client = LocalWindowInfo.current.containerDpSize
    val shortest = minOf(client.width, client.height)
    val windows = remember { System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true) }
    if (!windows) return shortest >= 600.dp

    var lastValidMode by remember { mutableStateOf<Boolean?>(null) }
    val measured = client.width.value.isFinite() && client.height.value.isFinite() &&
        client.width > 0.dp && client.height > 0.dp
    val tablet = when {
        !measured -> lastValidMode ?: false
        lastValidMode == null -> shortest >= 600.dp
        shortest < 598.dp -> false
        shortest >= 600.dp -> true
        else -> lastValidMode == true
    }
    SideEffect { if (measured && lastValidMode != tablet) lastValidMode = tablet }
    return tablet
}

@Composable
internal actual fun bellPlayerCaptionClearance(): Dp = 0.dp

@Composable
internal actual fun rememberBellTaskNavigation(initialRoute: String, session: Session?): NavigationViewModel =
    remember { NavigationViewModel(initialRoute) }

internal actual fun bellStartsWithExpandedSidebar(): Boolean = true

@Composable
internal actual fun rememberBellVoiceSearch(onResult: (String) -> Unit): (() -> Unit)? = null
