// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.mocharealm.bell.di.DeviceIdentity
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.playback.MediaLibraryLifecycle
import com.mocharealm.bell.domain.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.domain.playback.PlaybackLyricsController
import com.mocharealm.bell.domain.playback.PlaybackNavigationController
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.usecase.AccountSessionCoordinator
import com.mocharealm.bell.domain.usecase.LoadArtwork
import com.mocharealm.bell.domain.usecase.ManageServerConnections
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.nav.RouteKey
import com.mocharealm.bell.ui.screen.album.AlbumDetailContentState
import com.mocharealm.bell.ui.screen.album.AlbumDetailStateHolder
import com.mocharealm.bell.ui.screen.album.AlbumViewModel
import com.mocharealm.bell.ui.screen.artist.ArtistViewModel
import com.mocharealm.bell.ui.screen.artists.ArtistsViewModel
import com.mocharealm.bell.ui.screen.credits.CreditsState
import com.mocharealm.bell.ui.screen.credits.CreditsViewModel
import com.mocharealm.bell.ui.screen.downloaded.DownloadState
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.home.HomeViewModel
import com.mocharealm.bell.ui.screen.library.FavoriteViewModel
import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.library.LibraryDialogActions
import com.mocharealm.bell.ui.screen.library.LibraryDialogState
import com.mocharealm.bell.ui.screen.library.LibraryDialogStateHolder
import com.mocharealm.bell.ui.screen.library.LibraryFeatureState
import com.mocharealm.bell.ui.screen.library.LibraryMenuActions
import com.mocharealm.bell.ui.screen.library.LibraryMenuState
import com.mocharealm.bell.ui.screen.library.LibraryPreferencesUiState
import com.mocharealm.bell.ui.screen.library.LibraryScreenState
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.library.StationPlaybackViewModel
import com.mocharealm.bell.ui.screen.login.LoginViewModel
import com.mocharealm.bell.ui.screen.player.PlaybackUiState
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
import com.mocharealm.bell.ui.screen.playlists.PlaylistEditingViewModel
import com.mocharealm.bell.ui.screen.playlists.PlaylistsViewModel
import com.mocharealm.bell.ui.screen.search.SearchViewModel
import com.mocharealm.bell.ui.screen.settings.SettingsScreenActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** Owns the application-shell wiring from shared state to feature-local state and actions. */
internal data class BellAppFeatures(
    val login: LoginViewModel,
    val libraryState: StateFlow<LibraryScreenState>,
    val catalogState: StateFlow<LibraryFeatureState>,
    val downloadState: StateFlow<DownloadState>,
    val createAlbumDetail: (RouteKey) -> AlbumDetailStateHolder,
    val detailNavigation: DetailRouteDispatcher,
    val libraryActions: LibraryActions,
    val libraryDialogState: StateFlow<LibraryDialogState>,
    val libraryDialogActions: LibraryDialogActions,
    val libraryMenuActions: LibraryMenuActions,
    val settingsActions: SettingsScreenActions,
    val accountAvatar: (Session, String?) -> String,
    val refreshServerName: () -> Unit,
    val nextQueueNotice: StateFlow<Int>,
    val home: HomeViewModel,
    val player: PlayerViewModel,
    val album: AlbumViewModel,
    val artists: ArtistsViewModel,
    val playlists: PlaylistsViewModel,
    val artist: ArtistViewModel,
    val credits: CreditsViewModel,
    val creditsState: StateFlow<CreditsState>,
    val search: SearchViewModel,
)

@Composable
internal fun rememberBellAppFeatures(scope: CoroutineScope, session: Session?): BellAppFeatures {
    val koin = remember { GlobalContext.get() }
    remember(koin) {
        koin.get<PlaybackApplicationLifecycle>()
        koin.get<MediaLibraryLifecycle>()
    }
    val repositories = koin.get<BellRepositories>()
    val media = koin.get<LocalMediaLibrary>()
    val sessionRepository = koin.get<ActiveSessionRepository>()
    val clientPreferencesRepository = koin.get<ClientPreferencesRepository>()
    val diagnostics = koin.get<DiagnosticReporter>()
    val deviceId = koin.get<DeviceIdentity>().id
    val errorMapper = koin.get<MusicErrorMapper>()
    val libraryFeature = koin.get<LibraryViewModel>()
    val downloadFeature = koin.get<DownloadViewModel>()
    // Dialogs, searches, and navigation belong to this task. Playback/catalog stay process-wide.
    val libraryDialogStateHolder = remember { LibraryDialogStateHolder() }
    LaunchedEffect(session?.protocol, session?.storageServer, session?.user?.id) {
        libraryDialogStateHolder.show(null)
    }
    val playbackQueue = koin.get<PlaybackQueueController>()
    val playbackSession = koin.get<PlaybackSessionController>()
    val playbackRuntime = koin.get<PlaybackRuntimeController>()
    val playbackNavigation = koin.get<PlaybackNavigationController>()
    val playbackLyricsController = koin.get<PlaybackLyricsController>()
    val syncPlayCoordinator = koin.get<SyncPlayPlaybackCoordinator>()
    val accountSessionCoordinator = koin.get<AccountSessionCoordinator>()
    val playbackState =
        rememberPlaybackUiState(
            scope,
            playbackSession,
            playbackQueue,
            playbackRuntime,
            syncPlayCoordinator,
        )
    val detailNavigation = remember { DetailRouteDispatcher() }
    val loadArtwork = remember {
        LoadArtwork(
            repositories.catalog,
            media,
            sessionRepository,
        )
    }
    fun openItem(item: Item, rememberSearch: Boolean = false, offline: Boolean = false) {
        if (rememberSearch) libraryFeature.rememberSearch(item)
        if (item.type == "Audio") playbackSession.play(listOf(item))
        else detailNavigation.open(item, offline)
    }
    fun openMix(mix: com.mocharealm.bell.domain.model.MusicMix) {
        detailNavigation.open(
            mix.seed.copy(
                id = "jellify-mix:${mix.seed.id}",
                name = mix.seed.name,
                type = "Mix",
            ),
            false,
        )
    }
    fun openArtistByName(item: Item, offline: Boolean) = scope.launch {
        val session = sessionRepository.current.value ?: return@launch
        try {
            val artists =
                if (offline) downloadFeature.state.value.library?.artists.orEmpty()
                else libraryFeature.state.value.artists
            val artist =
                item.artistItems.firstOrNull()?.let { named ->
                    artists.firstOrNull { it.id == named.id }
                        ?: Item(named.id, named.name, "MusicArtist")
                }
                    ?: artists.firstOrNull { it.name in item.artists }
                    ?: if (offline) null
                    else
                        repositories.search
                            .search(
                                session,
                                item.artists.firstOrNull() ?: item.artist.orEmpty(),
                                false,
                            )
                            .firstOrNull { it.type == "MusicArtist" }
            musicRequire(artist != null, MusicErrorKind.MissingArtist)
            if (sessionRepository.current.value == session)
                detailNavigation.open(requireNotNull(artist), offline)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            libraryFeature.reportError(error)
        }
    }
    val accountFeatures =
        rememberBellAppAccountFeatures(
            scope = scope,
            repositories = repositories,
            media = media,
            sessions = sessionRepository,
            clientPreferences = clientPreferencesRepository,
            diagnostics = diagnostics,
            deviceId = deviceId,
            errorMapper = errorMapper,
            playback = playbackSession,
            runtime = playbackRuntime,
            playbackState = playbackState,
            remotePlayback = koin.get<RemotePlaybackController>(),
            connections = koin.get<ManageServerConnections>(),
            accountSession = accountSessionCoordinator,
            onAvatarChanged = { libraryFeature.requestReload(force = true) },
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )
    val clientPreferencesFeature = accountFeatures.preferences
    val settingsActions = accountFeatures.settingsActions
    val accountAvatar = accountFeatures.accountAvatar
    val credits = accountFeatures.credits
    val refreshServerName = accountFeatures.refreshServerName
    val artworkSessionRevision = accountFeatures.artworkSessionRevision
    val login = accountFeatures.login
    val libraryFeatures =
        rememberBellAppLibraryFeatures(
            scope = scope,
            sessions = sessionRepository,
            library = libraryFeature,
            downloads = downloadFeature,
            dialogHolder = libraryDialogStateHolder,
            artworkSessionRevision = artworkSessionRevision,
            openItem = { item, offline -> openItem(item, offline = offline) },
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )
    val libraryState = libraryFeatures.screen
    val libraryActions = libraryFeatures.actions
    val libraryDialogState = libraryFeatures.dialog
    val playlistEditing =
        rememberFeatureViewModel(sessionRepository) {
            PlaylistEditingViewModel(
                repositories.playlists,
                sessionRepository.current,
                libraryFeature,
                detailNavigation,
                libraryDialogStateHolder,
                errorMapper::map,
            )
        }
    val favoriteViewModel =
        rememberFeatureViewModel(sessionRepository) {
            FavoriteViewModel(
                repositories.userData,
                sessionRepository.current,
                libraryFeature,
                detailNavigation,
                playbackQueue::updateFavorite,
                errorMapper::map,
            )
        }
    val libraryDialogActions =
        remember(playlistEditing) {
            LibraryDialogActions(
                dismiss = { libraryDialogStateHolder.show(null) },
                show = libraryDialogStateHolder::show,
                delete = playlistEditing::delete,
                enqueue = { playbackQueue.enqueue(it) },
                addToPlaylist = playlistEditing::addToPlaylist,
                createPlaylist = playlistEditing::createPlaylist,
                renamePlaylist = playlistEditing::renamePlaylist,
                loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
            )
        }
    val stationPlayback =
        rememberFeatureViewModel(sessionRepository) {
            StationPlaybackViewModel(
                repositories.catalog,
                sessionRepository.current,
                playbackSession::prepareStation,
                libraryFeature::reportError,
                errorMapper,
            )
        }
    val libraryMenuActions = remember {
        LibraryMenuActions(
            download = downloadFeature::download,
            favorite = favoriteViewModel::favorite,
            pin = libraryFeature::pin,
            showDialog = libraryDialogStateHolder::show,
            station = stationPlayback::start,
            credits = credits::open,
            removeDownload = downloadFeature::removeDownload,
            suggestLess = libraryFeature::suggestLess,
            openAlbum = { item, offline -> detailNavigation.open(item, offline) },
            openArtist = { artist, offline ->
                if (artist.id.isNotBlank())
                    detailNavigation.open(
                        Item(artist.id, artist.name, "MusicArtist"),
                        offline = offline,
                    )
                else
                    openArtistByName(
                        Item("artist-name:${artist.name}", artists = listOf(artist.name)),
                        offline,
                    )
            },
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )
    }

    val home =
        rememberBellAppHomeFeature(
            scope = scope,
            sessions = sessionRepository,
            library = libraryFeature,
            artworkSessionRevision = artworkSessionRevision,
            openItem = { item, rememberSearch -> openItem(item, rememberSearch) },
            openMix = ::openMix,
            startArtistStation = stationPlayback::startDiscoveryArtist,
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )

    val playbackFeatures =
        rememberBellAppPlaybackFeatures(
            scope = scope,
            state = playbackState,
            sessions = sessionRepository,
            repositories = repositories,
            preferences = clientPreferencesRepository,
            library = libraryFeature,
            playback = playbackSession,
            queue = playbackQueue,
            runtime = playbackRuntime,
            navigation = playbackNavigation,
            lyrics = playbackLyricsController,
            syncPlay = syncPlayCoordinator,
            remotePlayback = koin.get<RemotePlaybackController>(),
            favorite = favoriteViewModel,
            clientPreferences = clientPreferencesFeature,
            artworkSessionRevision = artworkSessionRevision,
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )
    val player = playbackFeatures.player

    val album =
        rememberBellAppAlbumFeature(
            scope = scope,
            sessions = sessionRepository,
            repositories = repositories,
            library = libraryFeature,
            downloads = downloadFeature,
            playbackState = playbackState,
            artworkSessionRevision = artworkSessionRevision,
            playback = playbackSession,
            queue = playbackQueue,
            dialogs = libraryDialogStateHolder,
            details = detailNavigation,
            openArtistByName = ::openArtistByName,
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
            loadLyrics = playbackLyricsController::load,
        )

    val artists =
        rememberBellAppArtistsFeature(
            scope = scope,
            sessions = sessionRepository,
            library = libraryFeature,
            artworkSessionRevision = artworkSessionRevision,
            details = detailNavigation,
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )

    val playlists =
        rememberBellAppPlaylistsFeature(
            scope = scope,
            sessions = sessionRepository,
            library = libraryFeature,
            artworkSessionRevision = artworkSessionRevision,
            details = detailNavigation,
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )

    val artist =
        rememberBellAppArtistFeature(
            scope = scope,
            sessions = sessionRepository,
            library = libraryFeature,
            downloads = downloadFeature,
            favorite = favoriteViewModel,
            artworkSessionRevision = artworkSessionRevision,
            details = detailNavigation,
            play = { items, index -> playbackSession.play(items, index) },
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
            loadArtistImage = { item, type, width, offline ->
                loadArtwork(item, type, width, offline)
            },
        )

    val creditsUiState =
        rememberBellAppCreditsState(
            scope,
            credits,
            playbackState,
            libraryFeature,
            sessionRepository,
            artworkSessionRevision,
        )
    val search =
        rememberBellAppSearchFeature(
            scope = scope,
            repositories = repositories,
            sessions = sessionRepository,
            library = libraryFeature,
            downloads = downloadFeature,
            favorite = favoriteViewModel,
            queue = playbackQueue,
            openItem = { item, rememberSearch -> openItem(item, rememberSearch) },
            loadArtwork = { item, width, offline -> loadArtwork(item, width, offline) },
        )

    return BellAppFeatures(
        login = login,
        libraryState = libraryState,
        catalogState = libraryFeature.state,
        downloadState = downloadFeature.state,
        createAlbumDetail = { key ->
            AlbumDetailStateHolder(
                sessionRepository.current,
                repositories,
                media,
                libraryFeature.state,
                key.itemSeed,
                key.offline,
            )
        },
        detailNavigation = detailNavigation,
        libraryActions = libraryActions,
        libraryDialogState = libraryDialogState,
        libraryDialogActions = libraryDialogActions,
        libraryMenuActions = libraryMenuActions,
        settingsActions = settingsActions,
        accountAvatar = accountAvatar,
        refreshServerName = refreshServerName,
        nextQueueNotice = playbackFeatures.nextQueueNotice,
        home = home,
        player = player,
        album = album,
        artists = artists,
        playlists = playlists,
        artist = artist,
        credits = credits,
        creditsState = creditsUiState,
        search = search,
    )
}

internal fun LibraryFeatureState.musicArtworkState(
    sessionRevision: Long,
    session: Session?,
    currentId: String? = null,
    downloads: DownloadState = DownloadState(),
) =
    MusicArtworkState(
        sessionAvailable = session != null,
        currentId = currentId,
        playerSession = session,
        songs = songs,
        albums = albums,
        mediaRevision = downloads.mediaRevision,
        sessionRevision = sessionRevision,
    )

internal fun LibraryFeatureState.libraryMenuState(
    session: Session?,
    preferences: LibraryPreferencesUiState,
    catalog: LibraryFeatureState = this,
    downloads: DownloadState = DownloadState(),
    detail: AlbumDetailContentState = AlbumDetailContentState(),
) =
    LibraryMenuState(
        server = session?.server,
        userId = session?.user?.id,
        playlistInfo = detail.playlistInfo,
        pins = preferences.pins,
        downloading = downloads.downloading,
        downloaded = downloads.downloaded,
        downloadedCollections = downloads.collections,
        albums = catalog.albums,
        artists = catalog.artists,
        offlineAlbums = downloads.library?.albums.orEmpty(),
        offlineArtists = downloads.library?.artists.orEmpty(),
        deleteAllowed = policy.delete,
    )

internal fun PlaybackUiState.playerUiState(
    songs: List<Item>,
    session: Session?,
    artwork: MusicArtworkState,
) =
    PlayerState(
        current = current,
        queue = queue,
        queueIndex = queueIndex,
        audio = audio,
        lyrics = lyrics,
        shuffle = shuffle,
        repeat = repeat,
        repeatOne = repeatOne,
        buffering = buffering || audio.buffering,
        history = history,
        queueKeys = queueKeys,
        manualQueueCount = manualQueueCount,
        queueContext = queueContext,
        autoPlay = autoPlay,
        autoMix = autoMix,
        listening = listening,
        currentUserId = session?.user?.id,
        currentUserName = session?.user?.name,
        artwork = artwork,
        songs = songs,
    )
