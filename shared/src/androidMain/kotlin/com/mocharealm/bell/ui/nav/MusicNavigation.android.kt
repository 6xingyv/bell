// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.navigation3.scene.Scene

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
