// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import com.mocharealm.bell.resources.*
import com.mocharealm.bell.ui.screen.settings.settingsRouteTitle
import org.jetbrains.compose.resources.stringResource

@Composable
fun routeTitle(route: String, displayLocaleTag: String = "system"): String =
    when (route) {
        Routes.DownloadedFavoriteSongs -> stringResource(Res.string.favorite_songs)
        Routes.Downloaded -> stringResource(Res.string.downloaded)
        Routes.DownloadedAlbums -> stringResource(Res.string.albums)
        Routes.DownloadedArtists -> stringResource(Res.string.artists)
        Routes.DownloadedPlaylists -> stringResource(Res.string.playlists)
        Routes.DownloadedSongs -> stringResource(Res.string.songs)
        Routes.Home -> stringResource(Res.string.home)
        Routes.Library -> stringResource(Res.string.library)
        Routes.Search -> stringResource(Res.string.search)
        Routes.Albums -> stringResource(Res.string.albums)
        Routes.Playlists -> stringResource(Res.string.playlists)
        Routes.Artists -> stringResource(Res.string.artists)
        Routes.Songs -> stringResource(Res.string.songs)
        Routes.Favorites -> stringResource(Res.string.favorites)
        Routes.FavoriteSongs -> stringResource(Res.string.favorite_songs)
        Routes.Settings -> stringResource(Res.string.settings)
        Routes.SettingsAccount -> stringResource(Res.string.account)
        Routes.SettingsPersonalInformation ->
            stringResource(Res.string.settings_personal_information)
        Routes.SettingsAudio -> stringResource(Res.string.settings_audio)
        Routes.SettingsData -> stringResource(Res.string.settings_data)
        Routes.SettingsGeneral -> stringResource(Res.string.settings_general)
        Routes.SettingsNowPlaying -> stringResource(Res.string.settings_now_playing)
        Routes.SettingsSoundCheck -> stringResource(Res.string.sound_check)
        Routes.SettingsAbout -> stringResource(Res.string.about_bell)
        Routes.Recent -> stringResource(Res.string.recent)
        else -> settingsRouteTitle(route, displayLocaleTag) ?: route
    }
