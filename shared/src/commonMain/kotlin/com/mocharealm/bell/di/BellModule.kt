// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.di

import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.model.defaultMusicError
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.LAST_SONG_TRANSITION_STYLE
import com.mocharealm.bell.domain.playback.ListeningCommand
import com.mocharealm.bell.domain.playback.ListeningCommandState
import com.mocharealm.bell.domain.playback.MediaLibraryLifecycle
import com.mocharealm.bell.domain.playback.NoopPlaybackCheckpointStore
import com.mocharealm.bell.domain.playback.PinnedMedia
import com.mocharealm.bell.domain.playback.PlaybackApplicationLifecycle
import com.mocharealm.bell.domain.playback.PlaybackCheckpointCoordinator
import com.mocharealm.bell.domain.playback.PlaybackCheckpointState
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.playback.PlaybackLyricsController
import com.mocharealm.bell.domain.playback.PlaybackNavigationController
import com.mocharealm.bell.domain.playback.PlaybackNavigationOptions
import com.mocharealm.bell.domain.playback.PlaybackPlanningOptions
import com.mocharealm.bell.domain.playback.PlaybackQueueCommandPort
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackRecoveryCoordinator
import com.mocharealm.bell.domain.playback.PlaybackReportController
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackServiceController
import com.mocharealm.bell.domain.playback.SystemMediaPlaybackController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.playback.PlaybackSessionState
import com.mocharealm.bell.domain.playback.PlaybackSessionStateHolder
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.SONG_TRANSITION
import com.mocharealm.bell.domain.playback.SongTransition
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.playback.songTransition
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.LyricsRepository
import com.mocharealm.bell.domain.repository.NoLocalMediaLibrary
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.domain.repository.StreamRepository
import com.mocharealm.bell.domain.repository.TrackAnalysisRepository
import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.UserDataRepository
import com.mocharealm.bell.domain.usecase.AccountSessionCoordinator
import com.mocharealm.bell.domain.usecase.LoadArtwork
import com.mocharealm.bell.domain.usecase.LoadMusicLibrary
import com.mocharealm.bell.domain.usecase.ManageServerConnections
import com.mocharealm.bell.domain.usecase.ResolveListeningItems
import com.mocharealm.bell.ui.composables.DeviceVolume
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.koin.core.context.startKoin
import org.koin.dsl.module

class BellAppVisibility(val started: StateFlow<Boolean>)

fun startBell(
    repositories: BellRepositories,
    sessions: ActiveSessionRepository,
    clientPreferences: ClientPreferencesRepository,
    deviceId: String,
    player: AudioPlayer,
    media: LocalMediaLibrary = NoLocalMediaLibrary,
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    networkChanges: Flow<Unit> = emptyFlow(),
    deviceVolume: DeviceVolume? = null,
    errorMapper: MusicErrorMapper = MusicErrorMapper(::defaultMusicError),
    deviceName: () -> String = { "Bell" },
    deviceAppearance: Flow<DeviceAppearance> = emptyFlow(),
    foreground: StateFlow<Boolean> = MutableStateFlow(true),
) = startKoin {
    modules(
        bellModule(
            repositories,
            sessions,
            clientPreferences,
            deviceId,
            player,
            media,
            diagnostics,
            scope,
            networkChanges,
            deviceVolume,
            errorMapper,
            deviceName,
            deviceAppearance,
            foreground,
        )
    )
}

fun bellModule(
    repositories: BellRepositories,
    sessions: ActiveSessionRepository,
    clientPreferences: ClientPreferencesRepository,
    deviceId: String,
    player: AudioPlayer,
    media: LocalMediaLibrary = NoLocalMediaLibrary,
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    networkChanges: Flow<Unit> = emptyFlow(),
    deviceVolume: DeviceVolume? = null,
    errorMapper: MusicErrorMapper = MusicErrorMapper(::defaultMusicError),
    deviceName: () -> String = { "Bell" },
    deviceAppearance: Flow<DeviceAppearance> = emptyFlow(),
    foreground: StateFlow<Boolean> = MutableStateFlow(true),
) = module {
    val connectivity = networkChanges.shareIn(scope, SharingStarted.WhileSubscribed(1_000L))
    val playbackDeviceEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    single { BellAppVisibility(foreground) }
    single<BellRepositories> { repositories }
    single<AccountRepository> { repositories.account }
    single<CatalogRepository> { repositories.catalog }
    single<SearchRepository> { repositories.search }
    single<LyricsRepository> { repositories.lyrics }
    single<PlaylistRepository> { repositories.playlists }
    single<LibraryPreferencesRepository> { repositories.preferences }
    single<UserDataRepository> { repositories.userData }
    single<PlaybackRepository> { repositories.playback }
    single<StreamRepository> { repositories.streams }
    single<TrackAnalysisRepository> {
        media as? TrackAnalysisRepository
            ?: repositories.streams as? TrackAnalysisRepository
            ?: TrackAnalysisRepository { _, _ -> null }
    }
    single<ArtworkRepository> { repositories.artwork }
    single<SyncPlayRepository> { repositories.syncPlay }
    single<PlaybackCheckpointStore> {
        media as? PlaybackCheckpointStore ?: NoopPlaybackCheckpointStore
    }
    single { DeviceIdentity(deviceId, deviceName, deviceAppearance) }
    single<ActiveSessionRepository> { sessions }
    single<ClientPreferencesRepository> { clientPreferences }
    single<MusicErrorMapper> { errorMapper }
    single<AudioPlayer> { player }
    single<LocalMediaLibrary> { media }
    single<DiagnosticReporter> { diagnostics }
    single<CoroutineScope> { scope }
    single {
        PlaybackSessionStateHolder(
            PlaybackSessionState(
                autoMix = clientPreferences.values.value.songTransition() == SongTransition.AutoMix,
            )
        )
    }
    single { PlaybackQueueController().also { it.bindCommands(get()) } }
    single<PlaybackQueueCommandPort> {
        val session = lazy { get<PlaybackSessionController>() }
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val syncPlay = lazy { get<SyncPlayPlaybackCoordinator>() }
        val checkpoints = lazy { get<PlaybackCheckpointCoordinator>() }
        val remote = lazy { get<RemotePlaybackController>() }
        object : PlaybackQueueCommandPort {
            override fun routeListeningCommand(command: ListeningCommand) =
                syncPlay.value.route(command)

            override fun routeRemoteEnqueue(items: List<Item>, next: Boolean) =
                remote.value.play(items, mode = if (next) RemoteQueueMode.PlayNext else RemoteQueueMode.PlayLast)

            override fun play(items: List<Item>, index: Int) {
                session.value.playOwnedQueue(items, index)
            }

            override fun history() = session.value.state.value.history

            override fun shuffleEnabled() = session.value.state.value.shuffle

            override fun repeatEnabled() = session.value.state.value.repeat

            override fun repeatOneEnabled() = session.value.state.value.repeatOne

            override fun setPlaybackModes(
                shuffle: Boolean,
                repeat: Boolean,
                repeatOne: Boolean,
            ) {
                session.value.setPlaybackModes(shuffle, repeat, repeatOne)
            }

            override fun invalidatePlan() = session.value.invalidatePlan()

            override fun persistPlayback() = checkpoints.value.persistNow()

            override fun stopPlayback() = session.value.stopLocalPlayback()
        }
    }
    single<PlaybackRuntimeController> {
        val scope = get<CoroutineScope>()
        val stateHolder = get<PlaybackSessionStateHolder>()
        val sessionController = lazy { get<PlaybackSessionController>() }
        val navigationController = lazy { get<PlaybackNavigationController>() }
        val checkpointController = lazy { get<PlaybackCheckpointCoordinator>() }
        val artwork = LoadArtwork(get(), get(), get())
        PlaybackRuntimeController(
            scope = scope,
            preferences = get(),
            analysis = get<TrackAnalysisRepository>(),
            engine = get(),
            queue = get<PlaybackQueueController>().state,
            session = get<ActiveSessionRepository>().current,
            buffering =
                stateHolder.state
                    .map { it.buffering }
                    .distinctUntilChanged()
                    .stateIn(
                        scope,
                        SharingStarted.Eagerly,
                        stateHolder.state.value.buffering,
                    ),
            setPausedAction = { sessionController.value.setPaused(it) },
            parkLocalAction = { sessionController.value.setLocalPaused(true) },
            toggleAction = { sessionController.value.toggle() },
            nextAction = { navigationController.value.next() },
            previousAction = { navigationController.value.previous() },
            seekAction = { sessionController.value.seek(it) },
            persistAction = { checkpointController.value.persistNow() },
            artworkAction = { item, width, offline -> artwork(item, width, offline) },
        )
    }
    single<PlaybackCheckpointCoordinator> {
        val queue = get<PlaybackQueueController>()
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val state = get<PlaybackSessionStateHolder>().state
        PlaybackCheckpointCoordinator(
            scope = get(),
            sessions = get(),
            checkpointStore = get(),
            media = get(),
            diagnostics = get(),
            checkpointState = {
                val queued = queue.state.value
                val playback = state.value
                PlaybackCheckpointState(
                    queue = queued.items,
                    index = queued.currentIndex,
                    positionMs = runtime.value.playback.value.positionMs,
                    shuffle = playback.shuffle,
                    repeat = playback.repeat,
                    repeatOne = playback.repeatOne,
                    queueKeys = queued.keys,
                    history = playback.history,
                    manualQueueCount = queued.manualCount,
                    stationSeed = queued.stationSeed,
                    context = playback.queueContext,
                    autoPlay = playback.autoPlay,
                    autoMix = playback.autoMix,
                    unshuffledKeys = queue.shuffleOrder,
                )
            },
        )
    }
    single<PlaybackReportController> {
        PlaybackReportController(
            scope = get(),
            sessions = get(),
            playbackRepository = get(),
            queue = get(),
            runtime = get(),
            onTrackStarted = { item ->
                val library = get<LibraryViewModel>()
                library.state.value.albums
                    .firstOrNull { it.id == item.albumId }
                    ?.let(library::recordRecentlyPlayed)
            },
            deviceVolume = deviceVolume,
            handoffId = { get<RemotePlaybackController>().localHandoffId },
            listening = { get<SyncPlayPlaybackCoordinator>().state.value },
        )
    }
    single<PlaybackNavigationController> {
        val state = get<PlaybackSessionStateHolder>().state
        val session = lazy { get<PlaybackSessionController>() }
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val syncPlay = lazy { get<SyncPlayPlaybackCoordinator>() }
        val checkpoints = lazy { get<PlaybackCheckpointCoordinator>() }
        val reports = lazy { get<PlaybackReportController>() }
        PlaybackNavigationController(
            queue = get(),
            options = {
                PlaybackNavigationOptions(
                    state.value.repeat,
                    state.value.repeatOne,
                    state.value.autoPlay,
                )
            },
            routeListeningCommand = { syncPlay.value.route(it) },
            play = { items, index -> session.value.playOwnedQueue(items, index) },
            seek = { session.value.seek(it) },
            pauseEngine = { runtime.value.pauseEngine(it) },
            report = { reports.value.report(it) },
            persistPlayback = { checkpoints.value.persistNow() },
            continueQueue = { session.value.requestContinuation() },
            position = { runtime.value.playback.value.positionMs },
        )
    }
    single<PlaybackLyricsController> {
        val session = lazy { get<PlaybackSessionController>() }
        PlaybackLyricsController(
            scope = get(),
            media = get(),
            repository = get(),
            sessions = get(),
            queue = get(),
            revision = { session.value.revision },
            apply = { session.value.setLyrics(it) },
            foreground = foreground,
        )
    }
    single<PlaybackSessionController> {
        val queue = get<PlaybackQueueController>()
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val syncPlay = lazy { get<SyncPlayPlaybackCoordinator>() }
        val navigation = lazy { get<PlaybackNavigationController>() }
        val checkpoints = lazy { get<PlaybackCheckpointCoordinator>() }
        val reports = lazy { get<PlaybackReportController>() }
        val lyrics = lazy { get<PlaybackLyricsController>() }
        val state = get<PlaybackSessionStateHolder>().state
        val library = get<LibraryViewModel>()
        val catalog = get<CatalogRepository>()
        val media = get<LocalMediaLibrary>()
        val streams = get<StreamRepository>()
        val trackAnalysis = get<TrackAnalysisRepository>()
        PlaybackSessionController(
            scope = get(),
            queue = queue,
            runtime = get(),
            syncPlay = syncPlay.value,
            stateHolder = get(),
            session = { get<ActiveSessionRepository>().current.value },
            nextKey = queue::nextKey,
            contextForQueue = { items, index -> items[index].album },
            source = { session, item -> media.source(streams, session, item) },
            onQueueChanged = { sameQueue ->
                if (!sameQueue) queue.clearShuffleOrder()
            },
            onStarting = { library.clearError() },
            onLyricsRequested = { session, item, revision ->
                lyrics.value.fetch(session, item, revision)
            },
            onStarted = { _, _ -> },
            onFailed = { error, _ -> library.setError(errorMapper.map(error)) },
            onAudioChanged = { runtime.value.publish(it) },
            onNativeTransition = {},
            onRecoveryFailed = { stopped ->
                runtime.value.publish(stopped)
                library.setError(MusicError(MusicErrorKind.Connection))
            },
            autoPlay = { state.value.autoPlay },
            repeat = { state.value.repeat },
            continuationCandidates = { session, item ->
                try {
                    catalog.mix(session, item.id)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            },
            onQueueExtended = { checkpoints.value.persistNow() },
            onAccountChanged = {
                queue.clearShuffleOrder()
                library.clearError()
            },
            planningOptions = {
                val current = state.value
                PlaybackPlanningOptions(
                    autoPlay = current.autoPlay,
                    autoMix =
                        current.autoMix ||
                            clientPreferences.values.value.songTransition() == SongTransition.Crossfade,
                    repeat = current.repeat,
                    repeatOne = current.repeatOne,
                    shuffle = current.shuffle,
                    syncPlayActive = syncPlay.value.state.value.active,
                    mixSingleRepeat = current.autoMix,
                )
            },
            isBuffering = { state.value.buffering },
            prepareTransition = { session, item, key ->
                val playing = queue.state.value.let { it.items.getOrNull(it.currentIndex) }
                val singleRepeat = state.value.repeatOne && playing?.id == item.id
                val hints =
                    if (!state.value.autoMix) null
                    else try {
                        withTimeoutOrNull(2500) {
                            withContext(Dispatchers.Default) {
                                if (singleRepeat) {
                                    return@withContext AutoMixHints.forSingleRepeat(
                                        trackAnalysis.trackAnalysis(session, item.id),
                                        item.durationMs,
                                    )
                                }
                                val outgoing =
                                    async { playing?.let { trackAnalysis.trackAnalysis(session, it.id) } }
                                val incoming = async { trackAnalysis.trackAnalysis(session, item.id) }
                                AutoMixHints.select(
                                    outgoing.await(),
                                    incoming.await(),
                                    playing?.durationMs ?: 0,
                                    item.durationMs,
                                )
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                runtime.value.prepareTransition(
                    media.source(streams, session, item),
                    key,
                    item.durationMs,
                    hints ?: if (singleRepeat && state.value.autoMix)
                        AutoMixHints.forSingleRepeat(null, item.durationMs)
                    else null,
                )
            },
            onEngineSample = {},
            routeRemotePlay = { items, index, position ->
                get<RemotePlaybackController>().play(items, index, position)
            },
            captureRemoteStation = { get<RemotePlaybackController>().prepareStation(it) },
            hasRemoteContentTarget = { get<RemotePlaybackController>().hasContentTarget() },
            persistTransitionStyle = {
                clientPreferences.set(LAST_SONG_TRANSITION_STYLE, SongTransition.AutoMix.preference)
                clientPreferences.set(SONG_TRANSITION, it.preference)
            },
            automaticNext = { navigation.value.next(automatic = true) },
            report = { reports.value.report(it) },
            persistPlayback = { checkpoints.value.persistNow() },
            diagnostics = get(),
        )
    }
    single<PlaybackRecoveryCoordinator> {
        PlaybackRecoveryCoordinator(
            sessions = get(),
            checkpoints = get(),
            playback = get(),
            publishRecovery = { session, recovery ->
                get<LibraryViewModel>().applyRecovery(session, recovery.library)
                get<DownloadViewModel>()
                    .applyRecovery(
                        session,
                        recovery.offlineLibrary,
                        recovery.downloaded,
                        recovery.downloadedCollections,
                    )
            },
            clientPreferences = get<ClientPreferencesRepository>().values,
            fetchLyrics = get<PlaybackLyricsController>()::fetch,
            diagnostics = get(),
        )
    }
    single {
        val checkpoints = get<PlaybackCheckpointCoordinator>()
        val activity = get<PlaybackRuntimeController>().playback.map {
            !it.paused && !it.ended && !it.failed
        }.distinctUntilChanged()
        ManageServerConnections(repositories.account, get(), checkpoints::persist, connectivity, foreground, activity)
    }
    single<AccountSessionCoordinator> {
        val playback = get<PlaybackSessionController>()
        val syncPlay = get<SyncPlayPlaybackCoordinator>()
        val lyrics = get<PlaybackLyricsController>()
        val library = get<LibraryViewModel>()
        val downloads = get<DownloadViewModel>()
        val reports = get<PlaybackReportController>()
        val checkpoints = get<PlaybackCheckpointCoordinator>()
        AccountSessionCoordinator(
            scope = get(),
            sessions = get(),
            connections = get(),
            onIdentityChanged = { session ->
                checkpoints.beginRestore(session)
                playback.resetForAccountChange()
                lyrics.cancel()
                library.clearForAccountChange()
                downloads.clearForAccountChange()
            },
            connectListening = syncPlay::connect,
            onSessionReady = { session ->
                get<PlaybackRecoveryCoordinator>().restore(session)
                library.refresh(false)
            },
            beforeLogout = {
                if (syncPlay.state.value.active) {
                    try {
                        syncPlay.leave()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // Leave is best effort; logout must still clear local identity.
                    }
                }
                playback.cancelContinuation()
                reports.report("/Stopped")
                checkpoints.persist()
            },
        )
    }
    single {
        PlaybackApplicationLifecycle(
                scope = get(),
                preferences = get(),
                playback = get(),
                runtime = get(),
                queue = get(),
                syncPlay = get(),
                checkpoints = get(),
                reportError = get<LibraryViewModel>()::reportError,
                foreground = foreground,
            )
            .start()
    }
    single {
        val downloads = get<DownloadViewModel>()
        val library = get<LibraryViewModel>()
        MediaLibraryLifecycle(
                scope = get(),
                sessions = get(),
                media = get(),
                queue = get(),
                playback = get(),
                runtime = get(),
                pins = library.preferencesState.map { PinnedMedia(it.pinSession, it.pins) },
                currentPins = {
                    library.preferencesState.value.let { PinnedMedia(it.pinSession, it.pins) }
                },
                activeDownloads = { downloads.state.value.downloading },
                pinnedTracks = { item -> library.tracksForPin(item) },
                download = downloads::download,
                publishDownloads = downloads::publish,
                reportError = library::reportError,
                preferences = get(),
            )
            .start()
    }
    single<SyncPlayPlaybackCoordinator> {
        val queue = get<PlaybackQueueController>()
        val session = lazy { get<PlaybackSessionController>() }
        val runtime = lazy { get<PlaybackRuntimeController>() }
        val coordinator = lazy { get<SyncPlayPlaybackCoordinator>() }
        val library = get<LibraryViewModel>()
        val resolveItems =
            ResolveListeningItems(get<CatalogRepository>()) {
                library.state.value.songs + queue.state.value.items
            }
        SyncPlayPlaybackCoordinator(
            repository = get(),
            scope = get(),
            snapshot = {
                val listening = coordinator.value.state.value
                val playback = session.value.state.value
                val queued = queue.state.value
                ListeningCommandState(
                    active = listening.active,
                    entries = listening.entries,
                    queue = queued.items,
                    queueKeys = queued.keys,
                    queueIndex = queued.currentIndex,
                    history = playback.history,
                    paused = runtime.value.playback.value.paused,
                    shuffle = playback.shuffle,
                    repeat = playback.repeat,
                    repeatOne = playback.repeatOne,
                )
            },
            applyQueue = { entries, index, positionMs, changed ->
                session.value.applyRemoteQueue(
                    entries = entries,
                    index = index,
                    positionMs = positionMs,
                    changed = changed,
                    resolveItems = resolveItems::invoke,
                    onApplied = { active ->
                        if (active) {
                            session.value.setAutoPlay(false)
                            session.value.setAutoMix(false)
                        }
                        session.value.setBuffering(false)
                    },
                )
            },
            applyCommand = { command, positionMs ->
                session.value.applyRemoteCommand(command, positionMs) { audio ->
                    runtime.value.publish(audio)
                }
            },
            audioSnapshot = { runtime.value.playback.value },
            moveQueueLocally = queue::moveLocally,
            moveEntriesLocally = { from, to ->
                coordinator.value.moveEntriesLocally(from, to)
            },
            onError = { library.setError(errorMapper.map(it)) },
            onLibraryChanged = library::onLibraryChanged,
            networkChanges = connectivity,
            onPlaybackDevicesChanged = { playbackDeviceEvents.tryEmit(Unit) },
            onRemotePlayback = { session, command ->
                get<RemotePlaybackController>().receive(session, command)
            },
            diagnostics = get(),
        )
    }
    single {
        RemotePlaybackController(
            scope = get(),
            sessions = get(),
            repository = get(),
            catalog = repositories.catalog,
            playback = get(),
            runtime = get(),
            queue = get(),
            navigation = get(),
            listening = get<SyncPlayPlaybackCoordinator>().state,
            leaveListening = { get<SyncPlayPlaybackCoordinator>().leave(preservePlayback = true) },
            serverTime = get<SyncPlayRepository>()::serverTime,
            deviceVolume = deviceVolume,
            reportVolume = { get<PlaybackReportController>().report("/Progress") },
            foreground = foreground,
            discoveryEvents = merge(connectivity, playbackDeviceEvents),
        )
    }
    single {
        LoadMusicLibrary(get(), get(), get(), get())
    }
    single {
        LibraryViewModel(
            get(),
            get(),
            get<ActiveSessionRepository>().current,
            get(),
            errorMapper::map,
            catalogStarted = get<BellAppVisibility>().started,
        )
    }
    single {
        DownloadViewModel(
            get<ActiveSessionRepository>().current,
            get(),
            errorMapper::map,
        ) { error ->
            get<LibraryViewModel>().setError(error)
        }
    }
    single<PlaybackServiceController> { SystemMediaPlaybackController(get(), get(), get()) }
}

internal data class DeviceIdentity(
    val id: String,
    val name: () -> String,
    val appearance: Flow<DeviceAppearance>,
)
