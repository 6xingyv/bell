// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.OnBackCompletedFallback
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.neoruaa.glasmio.ui.GlasmioInWindowPopupHost

/** Supplies the dispatcher that the shared Glasmio scaffold receives from Activity on Android. */
class BellDesktopNavigation internal constructor() {
    private var handled = false
    private val windowInput = DirectNavigationEventInput()
    internal val dispatcher =
        NavigationEventDispatcher(OnBackCompletedFallback { handled = false }).also {
            it.addInput(windowInput)
        }

    private val owner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = dispatcher
    }

    internal fun back(): Boolean {
        handled = true
        windowInput.backCompleted()
        return handled
    }

    fun onKeyEvent(event: KeyEvent): Boolean =
        event.type == KeyEventType.KeyUp &&
            (event.key == Key.Escape || (event.isAltPressed && event.key == Key.DirectionLeft)) &&
            back()

    @Composable
    fun Content(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
            GlasmioInWindowPopupHost(content)
        }
    }
}

@Composable
fun rememberBellDesktopNavigation(): BellDesktopNavigation {
    val navigation = remember { BellDesktopNavigation() }
    DisposableEffect(navigation) { onDispose { navigation.dispatcher.dispose() } }
    return navigation
}
