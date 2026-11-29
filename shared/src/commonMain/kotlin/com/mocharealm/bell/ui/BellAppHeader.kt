// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.account
import com.mocharealm.bell.resources.more
import com.mocharealm.bell.resources.settings
import com.mocharealm.bell.resources.share
import com.mocharealm.bell.resources.show_credits
import com.mocharealm.bell.resources.shuffle
import com.mocharealm.bell.resources.songs
import com.mocharealm.bell.resources.sort
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.composables.MusicHeaderAction
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.composables.collectionMenu
import com.mocharealm.bell.ui.composables.songMenu
import com.mocharealm.bell.ui.nav.RouteKey
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.screen.album.AlbumDetailContentState
import com.mocharealm.bell.ui.screen.album.AlbumDetailStateHolder
import com.mocharealm.bell.ui.screen.artists.ArtistsIntent
import com.mocharealm.bell.ui.screen.credits.CreditsState
import com.mocharealm.bell.ui.screen.downloaded.DownloadState
import com.mocharealm.bell.ui.screen.library.LibraryEditing
import com.mocharealm.bell.ui.screen.library.LibraryFeatureState
import com.mocharealm.bell.ui.screen.library.LibraryPreferencesUiState
import com.mocharealm.bell.ui.screen.player.PlayerIntent
import com.mocharealm.bell.ui.screen.settings.settingsLocalePickerTitle
import com.mocharealm.bell.ui.utils.BellStrings
import com.mocharealm.bell.ui.utils.downloadedLibraryPreferences
import com.mocharealm.bell.ui.utils.formatBellString

internal data class BellAppHeaderContext(
    val catalogState: LibraryFeatureState,
    val downloadState: DownloadState,
    val session: Session?,
    val libraryPreferences: LibraryPreferencesUiState,
    val detailOwners: Map<RouteKey, AlbumDetailStateHolder>,
    val creditsSnapshots: Map<RouteKey, CreditsState>,
    val routeTitles: Map<String, String>,
    val collectionMenus: Map<String, List<MusicMenuAction>>,
    val libraryEditing: LibraryEditing,
    val appFeatures: BellAppFeatures,
    val menuStrings: BellStrings,
    val share: (String) -> Unit,
    val navigate: (String) -> Unit,
    val displayLocaleTag: String,
    val creditsDark: Boolean,
    val strings: BellAppHeaderStrings,
)

internal data class BellAppHeaderStrings(
    val mixTitle: String,
    val account: String,
    val createPlaylist: String,
    val createStation: String,
    val editPins: String,
    val editSections: String,
    val doneEditing: String,
    val favoriteArtist: String,
    val more: String,
    val nameAscending: String,
    val nameDescending: String,
    val playAll: String,
    val refreshLibrary: String,
    val resetLyricsStyle: String,
    val settings: String,
    val share: String,
    val shareArtist: String,
    val shuffle: String,
    val songs: String,
    val sort: String,
    val suggestLess: String,
)

internal fun BellAppHeader(key: String, context: BellAppHeaderContext): MusicHeader {
    val catalogState = context.catalogState
    val downloadState = context.downloadState
    val session = context.session
    val libraryPreferences = context.libraryPreferences
    val detailOwners = context.detailOwners
    val creditsSnapshots = context.creditsSnapshots
    val routeTitles = context.routeTitles
    val collectionMenus = context.collectionMenus
    val libraryEditing = context.libraryEditing
    val appFeatures = context.appFeatures
    val menuStrings = context.menuStrings
    val share = context.share
    val navigate = context.navigate
    val displayLocaleTag = context.displayLocaleTag
    val creditsDark = context.creditsDark
    val strings = context.strings
    val libraryActions = appFeatures.libraryActions
    val playerViewModel = appFeatures.player
    val artistsViewModel = appFeatures.artists
    val mixTitle = strings.mixTitle
    val text_account = strings.account
    val text_create_playlist = strings.createPlaylist
    val text_create_station = strings.createStation
    val editPins = strings.editPins
    val editSections = strings.editSections
    val doneEditing = strings.doneEditing
    val text_favorite_artist = strings.favoriteArtist
    val text_more = strings.more
    val text_name_ascending = strings.nameAscending
    val text_name_descending = strings.nameDescending
    val text_play_all = strings.playAll
    val text_refresh_library = strings.refreshLibrary
    val text_reset = strings.resetLyricsStyle
    val text_settings = strings.settings
    val text_share = strings.share
    val text_share_artist = strings.shareArtist
    val text_shuffle = strings.shuffle
    val text_songs = strings.songs
    val text_sort = strings.sort
    val text_suggest_less = strings.suggestLess
    val routeDetailState = detailOwners[RouteKey(key)]?.state?.value ?: AlbumDetailContentState()
    val offline = Routes.isDownloaded(key) || routeDetailState.offline
    val snapshot =
        appFeatures.album.state.value.copy(
            album = routeDetailState.album,
            albumSongs = routeDetailState.tracks,
            downloading = downloadState.downloading,
            downloaded = downloadState.downloaded,
            downloadedCollections = downloadState.collections,
        )
    val artistSnapshot =
        appFeatures.artist.state.value.copy(
            artist = routeDetailState.album,
            albums = routeDetailState.artistAlbums,
            songs = routeDetailState.tracks,
            downloaded = downloadState.downloaded,
        )
    val catalog =
        if (offline) com.mocharealm.bell.ui.utils.downloadedCatalog(downloadState, catalogState)
        else
            com.mocharealm.bell.domain.repository.SavedLibrary(
                albums = catalogState.albums,
                songs = catalogState.songs,
                playlists = catalogState.playlists,
                artists = catalogState.artists,
                latest = catalogState.latest,
            )
    val snapshotPreferences =
        if (offline) downloadedLibraryPreferences(libraryPreferences, downloadState, catalogState)
        else libraryPreferences
    val credit = creditsSnapshots[RouteKey(key)]?.item.takeIf { key.startsWith("credits:") }
    val album =
        (snapshot.album ?: artistSnapshot.artist ?: routeDetailState.album).takeIf {
            key.startsWith("album:")
        }
    val tracks =
        when {
            Routes.isFavoriteSongs(key) ->
                catalog.songs.filter {
                    it.userData.favorite
                }
            key.startsWith(Routes.ArtistPrefix) ->
                catalog.songs.filter {
                    key.removePrefix(Routes.ArtistPrefix) in it.artists
                }
            else -> artistSnapshot.songs.ifEmpty { snapshot.songs }.ifEmpty { catalog.songs }
        }
    val menu =
        collectionMenus[key]
            ?: if (key == Routes.Library)
                listOf(
                    MusicMenuAction(
                        editPins,
                        "pin",
                        enabled = libraryPreferences.pins.isNotEmpty(),
                    ) {
                        libraryEditing.editPins(libraryPreferences.pins.map { it.id })
                    },
                    MusicMenuAction(
                        editSections,
                        "checklist",
                    ) {
                        libraryEditing.editSections(libraryPreferences.sections)
                    },
                )
            else if (
                key == Routes.Songs ||
                    key == Routes.DownloadedSongs ||
                    Routes.isFavoriteSongs(key) ||
                    key.startsWith(Routes.ArtistPrefix)
            )
                listOf(
                    MusicMenuAction(text_play_all, "play") {
                        playerViewModel.accept(PlayerIntent.Play(tracks))
                    },
                    MusicMenuAction(
                        text_shuffle,
                        "shuffle",
                    ) {
                        playerViewModel.accept(PlayerIntent.Play(tracks.shuffled()))
                    },
                )
            else
                listOf(
                    MusicMenuAction(
                        text_refresh_library,
                        "repeat",
                    ) {
                        libraryActions.refresh(offline)
                    },
                    MusicMenuAction(text_songs, "songs") {
                        navigate(if (offline) Routes.DownloadedSongs else Routes.Songs)
                    },
                    MusicMenuAction(
                        text_account,
                        "artist",
                    ) {
                        navigate(Routes.Settings)
                    },
                )
    return MusicHeader(
        title =
            credit?.name
                ?: album?.let {
                    if (it.type == "Mix") formatBellString(mixTitle, it.name) else it.name
                }
                ?: if (key.removePrefix(Routes.ArtistPrefix) == Routes.Settings) {
                    text_settings
                } else {
                    val route = key.removePrefix(Routes.ArtistPrefix)
                    routeTitles[route]
                        ?: settingsLocalePickerTitle(
                            route,
                            displayLocaleTag,
                        )
                        ?: route
                },
        root =
            key in
                listOf(
                    Routes.Home,
                    Routes.Library,
                    Routes.Search,
                ),
        dark =
            creditsDark ||
                Routes.isFavoriteSongs(key) ||
                (album != null && album.type != "MusicArtist"),
        largeTitle = album == null && credit == null && !Routes.isFavoriteSongs(key),
        actions =
            if (credit != null)
                listOf(
                    MusicHeaderAction(
                        "more",
                        "ellipsis",
                        text_more,
                        menu =
                            songMenu(
                                    menuStrings,
                                    catalogState.libraryMenuState(
                                        session,
                                        snapshotPreferences,
                                        catalogState,
                                        downloadState,
                                    ),
                                    appFeatures.libraryMenuActions,
                                    credit,
                                    share,
                                )
                                .filterNot {
                                    it.title == menuStrings[Res.string.show_credits]
                                },
                    )
                )
            else if (album?.type == "MusicArtist")
                listOf(
                    MusicHeaderAction(
                        "favorite",
                        if (album.userData.favorite) "star.fill" else "star",
                        text_favorite_artist,
                        {
                            appFeatures.libraryMenuActions.favorite(album)
                        },
                    ),
                    MusicHeaderAction(
                        "more",
                        "ellipsis",
                        text_more,
                        menu =
                            listOf(
                                MusicMenuAction(
                                    text_create_station,
                                    "radio",
                                ) {
                                    appFeatures.libraryMenuActions.station(album)
                                },
                                MusicMenuAction(
                                    text_share_artist,
                                    "share",
                                ) {
                                    share("${session?.server}/web/#/details?id=${album.id}")
                                },
                                MusicMenuAction(
                                    text_suggest_less,
                                    "dislike",
                                ) {
                                    appFeatures.libraryMenuActions.suggestLess(album)
                                },
                            ),
                    ),
                )
            else if (album != null)
                listOf(
                    MusicHeaderAction(
                        "share",
                        "share",
                        text_share,
                        {
                            share("${session?.server}/web/#/details?id=${album.id}")
                        },
                    ),
                    MusicHeaderAction(
                        "more",
                        "ellipsis",
                        text_more,
                        menu =
                            collectionMenu(
                                menuStrings,
                                catalogState.libraryMenuState(
                                    session,
                                    libraryPreferences,
                                    catalogState,
                                    downloadState,
                                ),
                                appFeatures.libraryMenuActions,
                                album,
                                snapshot?.albumSongs ?: artistSnapshot?.songs.orEmpty(),
                                share,
                            ),
                    ),
                )
            else if (key == Routes.Artists || key == Routes.DownloadedArtists)
                listOf(
                    MusicHeaderAction(
                        "sort",
                        "sort",
                        text_sort,
                        menu =
                            listOf(
                                MusicMenuAction(
                                    text_name_ascending,
                                    if (!appFeatures.catalogState.value.artistDescending) "check"
                                    else "sort",
                                ) {
                                    artistsViewModel.accept(ArtistsIntent.SetSort(false))
                                },
                                MusicMenuAction(
                                    text_name_descending,
                                    if (appFeatures.catalogState.value.artistDescending) "check"
                                    else "sort",
                                ) {
                                    artistsViewModel.accept(ArtistsIntent.SetSort(true))
                                },
                            ),
                    )
                )
            else if (key == Routes.Library && libraryEditing.mode != null)
                listOf(
                    MusicHeaderAction(
                        "done",
                        "checkmark",
                        doneEditing,
                        {
                            libraryEditing.finish(libraryActions)
                        },
                    )
                )
            else if (Routes.settingsPreferenceKey(key) == "lyrics.style")
                listOf(
                    MusicHeaderAction(
                        "reset-lyrics-style",
                        "arrow.counterclockwise",
                        text_reset,
                        {
                            playerViewModel.accept(PlayerIntent.ResetLyricsStyle)
                        },
                    )
                )
            else if (key == Routes.Settings || key.startsWith("route:settings/")) emptyList()
            else
                listOfNotNull(
                    if (key == Routes.Playlists)
                        MusicHeaderAction(
                            "add",
                            "plus",
                            text_create_playlist,
                            {
                                appFeatures.libraryDialogActions.show(
                                    LibraryDialog.CreatePlaylist()
                                )
                            },
                        )
                    else null,
                    if (
                        key !in
                            listOf(
                                Routes.Home,
                                Routes.Search,
                            )
                    )
                        MusicHeaderAction(
                            "more",
                            "ellipsis",
                            text_more,
                            menu = menu,
                        )
                    else null,
                    if (
                        key in
                            listOf(
                                Routes.Library,
                                Routes.Home,
                                Routes.Search,
                            )
                    )
                        MusicHeaderAction(
                            "account",
                            "artist",
                            text_account,
                            { navigate(Routes.Settings) },
                            group = "account",
                            avatarUrl =
                                session?.let {
                                    appFeatures.accountAvatar(
                                        it,
                                        catalogState.userImageTag,
                                    )
                                },
                            avatarInitial = session?.user?.name?.take(1).orEmpty(),
                        )
                    else null,
                ),
    )
}
