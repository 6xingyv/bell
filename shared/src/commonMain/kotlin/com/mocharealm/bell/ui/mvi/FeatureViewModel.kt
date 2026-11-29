// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.mvi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Lifecycle helper only. Each feature owns and exposes its own read-only UI state. */
abstract class FeatureViewModel<I> {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    abstract fun accept(intent: I)

    open fun close() {
        scope.cancel()
    }
}

@Composable
internal fun <T : FeatureViewModel<*>> rememberFeatureViewModel(key: Any, create: () -> T): T {
    val viewModel = remember(key) { create() }
    DisposableEffect(viewModel) { onDispose { viewModel.close() } }
    return viewModel
}
