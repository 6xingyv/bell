// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val rootPages = setOf(Routes.Home, Routes.Library, Routes.Search)

internal fun bellAlbumContainer(route: Any?, origin: (String) -> String?): String? {
    if (route !is String || !route.startsWith("album:")) return null
    return origin(route.removePrefix("album:").removeSuffix(":offline"))
        ?.takeIf { it.startsWith("container:") }
}

internal fun bellChangesRootTab(from: Any, to: Any, isPop: Boolean) =
    (from is String && to is String && from in rootPages && to in rootPages) || to == Routes.Search || (isPop && from == Routes.Search)

internal fun bellMusicGridColumns(available: Dp): Int =
    ((available - 40.dp + 12.dp) / 176.dp).toInt().coerceAtLeast(2)

internal class BellCardNavigation(initialStack: List<String>) {
    private var previousStack = initialStack
    private val sources = mutableMapOf<String, String>()

    fun update(stack: List<String>, container: (Any?) -> String?) {
        val previous = previousStack.lastOrNull()
        val current = stack.lastOrNull()
        if (current != null && current != previous && current !in previousStack && container(current) != null)
            sources[current] = previous.orEmpty()
        previousStack = stack
    }

    fun changes(from: Any?, to: Any?, container: (Any?) -> String?): Boolean =
        (to is String && container(to) != null && sources[to] == from) ||
            (from is String && container(from) != null && sources[from] == to)
}

internal class BellNavigationBack {
    private var transitionId = -1L
    var pendingTarget by mutableStateOf<String?>(null)
        private set

    fun request(stack: List<String>, currentTransitionId: Long): String? {
        if (pendingTarget != null || transitionId >= 0L || stack.size < 2) return null
        return stack[stack.lastIndex - 1].also {
            pendingTarget = it
            transitionId = currentTransitionId + 1
        }
    }

    fun onTransition(id: Long, idle: Boolean) {
        if (transitionId >= 0L && id >= transitionId && idle) transitionId = -1L
    }

    fun onRoute(route: String) {
        if (route == pendingTarget) pendingTarget = null
    }
}
