// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.defaultMusicError
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.ui.screen.player.PlayerAudioUiState
import com.mocharealm.bell.ui.nav.NavigationIntent
import com.mocharealm.bell.ui.nav.NavigationViewModel
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.screen.login.LoginForm
import com.mocharealm.bell.ui.screen.login.LoginIntent
import com.mocharealm.bell.ui.screen.login.LoginViewModel
import com.mocharealm.bell.ui.screen.player.PlayerActions
import com.mocharealm.bell.ui.screen.player.PlayerIntent
import com.mocharealm.bell.ui.screen.player.PlayerPanel
import com.mocharealm.bell.ui.screen.player.PlayerPresentation
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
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
class MviViewModelTest {
    @Test
    fun detailRouteKeepsTypedSeedOfflineModeAndSharedBackStack() {
        val navigation = NavigationViewModel()
        val item = Item(id = "album-id", name = "Album", type = "MusicAlbum")
        navigation.accept(NavigationIntent.Navigate(Routes.Albums))
        navigation.accept(NavigationIntent.ShowDetail("album:album-id:offline", item, true))

        val detail = navigation.state.value.backStack.last()
        assertEquals("album:album-id:offline", detail.value)
        assertEquals(item, detail.itemSeed)
        assertEquals(true, detail.offline)

        val refreshed = item.copy(name = "Updated album metadata")
        navigation.accept(
            NavigationIntent.ShowDetail("album:album-id:offline", refreshed, offline = true)
        )
        assertEquals(3, navigation.state.value.backStack.size)
        assertEquals(refreshed, navigation.state.value.backStack.last().itemSeed)

        navigation.accept(NavigationIntent.Back)
        assertEquals(Routes.Albums, navigation.state.value.route)
    }

    @Test
    fun searchDoesNotReplaceTheSelectedRootTab() {
        val navigation = NavigationViewModel()
        navigation.accept(NavigationIntent.SelectTab(Routes.Home))
        navigation.accept(NavigationIntent.Navigate(Routes.Search))
        assertEquals(Routes.Home, navigation.state.value.tab.value)
        assertEquals(Routes.Search, navigation.state.value.route)
        navigation.accept(NavigationIntent.Back)
        assertEquals(Routes.Home, navigation.state.value.route)
        assertEquals(listOf(Routes.Home), navigation.state.value.backStack.map { it.value })
    }

    @Test
    fun switchingPlayerPanelsRevealsControlsAndSelectingAgainClosesThePanel() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel =
            PlayerViewModel(
                MutableStateFlow(
                    PlayerState(
                        null,
                        emptyList(),
                        -1,
                        PlayerAudioUiState(),
                        LyricDocument(),
                        false,
                        false,
                        false,
                        false,
                        emptyList(),
                    )
                ),
                PlayerActions(
                    clearHistory = {},
                    clearQueue = {},
                    ensureLyrics = {},
                    moveQueue = { _, _ -> },
                    playHistory = {},
                    toggleAutoPlay = {},
                    toggleAutoMix = {},
                    play = { _, _, _ -> },
                    toggle = {},
                    seek = {},
                    next = {},
                    previous = {},
                    shuffle = {},
                    repeat = {},
                    remove = {},
                    enqueue = {},
                ),
                playback = MutableStateFlow(AudioSnapshot()),
            )
        try {
            viewModel.accept(PlayerIntent.SelectPanel(PlayerPanel.Lyrics))
            viewModel.accept(PlayerIntent.HideControls)
            assertEquals(
                PlayerPresentation(PlayerPanel.Lyrics, false),
                viewModel.presentation.value,
            )
            viewModel.accept(PlayerIntent.SelectPanel(PlayerPanel.Queue))
            assertEquals(PlayerPresentation(PlayerPanel.Queue, true), viewModel.presentation.value)
            viewModel.accept(PlayerIntent.SelectPanel(PlayerPanel.Queue))
            assertEquals(PlayerPresentation(PlayerPanel.Cover, true), viewModel.presentation.value)
        } finally {
            viewModel.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun loginSubmitClearsThePasswordButRetainsTheServerAndUser() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var submitted: Triple<String, String, String>? = null
        val viewModel =
            LoginViewModel(
                login = { server, user, password ->
                    submitted = Triple(server, user, password)
                },
                mapError = ::defaultMusicError,
            )
        try {
            viewModel.accept(LoginIntent.ServerChanged("http://localhost"))
            viewModel.accept(LoginIntent.UserChanged("listener"))
            viewModel.accept(LoginIntent.PasswordChanged("temporary-password"))
            viewModel.accept(LoginIntent.Submit)
            testScheduler.advanceUntilIdle()
            assertEquals(LoginForm("http://localhost", "listener", ""), viewModel.form.value)
            assertEquals(Triple("http://localhost", "listener", "temporary-password"), submitted)
        } finally {
            viewModel.close()
            Dispatchers.resetMain()
        }
    }
}
