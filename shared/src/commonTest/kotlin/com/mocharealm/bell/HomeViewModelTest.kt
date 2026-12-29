// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicMix
import com.mocharealm.bell.ui.screen.home.HomeActions
import com.mocharealm.bell.ui.screen.home.HomeIntent
import com.mocharealm.bell.ui.screen.home.HomeState
import com.mocharealm.bell.ui.screen.home.HomeViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @Test
    fun homeStateAndActionsAreScopedToTheFeature() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val item = Item("item")
        val mix = MusicMix(item, listOf(item))
        val openedItems = mutableListOf<Pair<Item, Boolean>>()
        val openedMixes = mutableListOf<MusicMix>()
        var refreshed = false
        val initialState =
            HomeState(
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                false,
                false,
            )
        val viewModel =
            HomeViewModel(
                MutableStateFlow(initialState),
                HomeActions(
                    openItem = { value, remember -> openedItems += value to remember },
                    startArtistStation = { _, _ -> error("Unexpected station start") },
                    openMix = { openedMixes += it },
                    refresh = { refreshed = true },
                    loadArtwork = { _, _, _ -> null },
                ),
            )

        try {
            viewModel.accept(HomeIntent.OpenItem(item, rememberSearch = true))
            viewModel.accept(HomeIntent.OpenMix(mix))
            viewModel.accept(HomeIntent.Refresh)

            assertEquals(listOf(item to true), openedItems)
            assertEquals(listOf(mix), openedMixes)
            assertEquals(true, refreshed)
            assertEquals(initialState, viewModel.state.value)
        } finally {
            viewModel.close()
            Dispatchers.resetMain()
        }
    }
}
