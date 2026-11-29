// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import com.mocharealm.bell.domain.model.Item
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Stable navigation identity with typed seed data for item-detail routes. */
class RouteKey(
    val value: String,
    val itemSeed: Item? = null,
    val offline: Boolean = false,
) {
    override fun equals(other: Any?): Boolean = other is RouteKey && value == other.value

    override fun hashCode(): Int = value.hashCode()
}

data class NavigationState(
    val tab: RouteKey = RouteKey(Routes.Library),
    val backStack: List<RouteKey> = listOf(RouteKey(Routes.Library)),
    val revision: Long = 0,
) {
    val route: String
        get() = backStack.last().value
}

sealed interface NavigationIntent {
    data class Navigate(val route: String) : NavigationIntent

    data class SelectTab(val route: String) : NavigationIntent

    data class PopTo(val route: String) : NavigationIntent

    data class ShowDetail(val route: String, val item: Item, val offline: Boolean) :
        NavigationIntent

    data object Back : NavigationIntent
}

class NavigationViewModel(initialRoute: String = Routes.Library) {
    private val mutable =
        MutableStateFlow(
            NavigationState(
                tab = RouteKey(initialRoute),
                backStack = listOf(RouteKey(initialRoute)),
            )
        )
    val state = mutable.asStateFlow()

    fun accept(intent: NavigationIntent) {
        mutable.update {
            when (intent) {
                is NavigationIntent.Navigate -> {
                    val key = RouteKey(intent.route)
                    if (it.backStack.lastOrNull() == key) it
                    else it.copy(backStack = it.backStack + key)
                }
                is NavigationIntent.SelectTab ->
                    NavigationState(RouteKey(intent.route), listOf(RouteKey(intent.route)))
                is NavigationIntent.PopTo -> {
                    val index = it.backStack.indexOfLast { entry -> entry.value == intent.route }
                    if (index in 0 until it.backStack.lastIndex)
                        it.copy(backStack = it.backStack.take(index + 1))
                    else it
                }
                is NavigationIntent.ShowDetail -> {
                    val key = RouteKey(intent.route, intent.item, intent.offline)
                    when {
                        it.backStack.lastOrNull() == key ->
                            it.copy(
                                backStack = it.backStack.dropLast(1) + key,
                                revision = it.revision + 1,
                            )
                        it.backStack.contains(key) -> {
                            val index = it.backStack.indexOf(key)
                            it.copy(backStack = it.backStack.take(index) + key)
                        }
                        else -> it.copy(backStack = it.backStack + key)
                    }
                }
                NavigationIntent.Back ->
                    if (it.backStack.size > 1) it.copy(backStack = it.backStack.dropLast(1)) else it
            }
        }
    }
}
