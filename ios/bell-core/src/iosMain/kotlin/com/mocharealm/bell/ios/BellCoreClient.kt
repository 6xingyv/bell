// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.mocharealm.bell.ios

import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.createServerApi
import com.mocharealm.bell.data.network.networkMusicError
import com.mocharealm.bell.data.network.plex.PlexApi
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.data.storage.PersistentClientPreferencesRepository
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.DeviceAppearanceV1
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.playback.DirectOverlapEndpoint
import com.mocharealm.bell.domain.playback.PresentedOverlap
import com.mocharealm.bell.domain.playback.RemoteOverlapVisualSample
import com.mocharealm.bell.domain.repository.RemoteOverlapMessage
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.playback.CROSSFADE_SECONDS
import com.mocharealm.bell.domain.playback.CROSSFADE_SECONDS_RANGE
import com.mocharealm.bell.domain.playback.LAST_SONG_TRANSITION_STYLE
import com.mocharealm.bell.domain.playback.SONG_TRANSITION
import com.mocharealm.bell.domain.playback.SongTransition
import com.mocharealm.bell.domain.playback.crossfadeSeconds
import com.mocharealm.bell.domain.playback.songTransition
import com.mocharealm.bell.domain.playback.ListeningCommand
import com.mocharealm.bell.domain.playback.ListeningCommandRouter
import com.mocharealm.bell.domain.playback.ListeningCommandState
import com.mocharealm.bell.domain.playback.ListeningSession
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackQueueEditor
import com.mocharealm.bell.domain.playback.PlaybackQueueState
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemoteFollowSignal
import com.mocharealm.bell.domain.repository.RemoteHandoffOptions
import com.mocharealm.bell.domain.repository.RemoteOutputFollow
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.sameRemotePlaybackOwner
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.domain.time.monotonicMillis
import com.mocharealm.bell.domain.usecase.LoadMusicLibrary
import com.mocharealm.bell.domain.usecase.MusicLibrarySnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSData
import platform.Foundation.NSLog
import platform.Foundation.NSUUID
import platform.Foundation.NSURL
import platform.posix.memcpy

internal class CoreError(val code: String) : Exception()

/** Main-actor API. No Ktor, Session, Coroutines Flow or audio-buffer type is exported to Swift. */
class BellCoreClient(deviceName: String) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val httpClient = HttpClient(Darwin) {
        configureClient(this)
        // Do not redirect any credentials to a different origin, including a server-supplied URL.
        followRedirects = false
    }
    private val store = AppleSessionStore()
    private val preferenceStore = AppleClientPreferences()
    private val preferences = PersistentClientPreferencesRepository(preferenceStore)
    private val deviceIconUrls = MutableSharedFlow<String>(replay = 1)
    private val networkChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val nativeHandoffAvailability = MutableStateFlow(false)
    private var nativeHandoffAvailable: Boolean
        get() = nativeHandoffAvailability.value
        set(value) { nativeHandoffAvailability.value = value }
    private val serverApi = createServerApi(httpClient, deviceName = { deviceName },
        preferencesStorage = preferenceStore, deviceIconUrls = deviceIconUrls, platformName = "iOS", supportsVolumeControl = true,
        supportsBellHandoff = { nativeHandoffAvailable }, handoffState = nativeHandoffAvailability)
    private val repos = serverApi.repositories()
    private val plex = ApplePlexLogin(PlexApi(httpClient, clientIdentifier = store.deviceId,
        platformName = "iOS", deviceName = { deviceName }, preferencesStorage = preferenceStore), store.deviceId)
    private var plexChooser: Pair<Long, Map<String, Session>>? = null
    private var plexAttempt = 0L
    private var savedChooser: Map<String, Session> = emptyMap()
    private val media = AppleMediaLibrary(httpClient)
    private val mediaAdmission = Mutex()
    private data class LocalMediaLease(val owner: Session, val itemId: String, val streamCache: Boolean = false, val cachePath: String? = null)
    private var proposedLocalMedia: LocalMediaLease? = null
    private var retainedLocalMedia = emptySet<LocalMediaLease>()
    private val retiringLocalMedia = mutableMapOf<Long, Set<LocalMediaLease>>()
    private val accountMediaOperations = mutableSetOf<Job>()
    private val lyricsLoader = AppleLyricsLoader(media, repos.lyrics)
    private val librarySettingsSerial = Mutex()
    private val libraryChoices = AppleLibraryChoices(repos.preferences, librarySettingsSerial)
    private var networkMetered: Boolean? = null
    private var networkConnected = true
    private var warmLyricsJob: Job? = null
    private var warmLyricsKey: Pair<Long, List<String>>? = null
    private val libraryLoader = LoadMusicLibrary(repos.catalog, repos.preferences, repos.account, media)
    private val accountSerial = Mutex()
    private val serverNameSerial = Mutex()
    // Metadata only: the live Session reference remains the transport owner.
    private var accountMayDelete = false
    private var resolvedAccountServerName = ""
    private var serverNameAttemptAt = Long.MIN_VALUE
    private val catalogSerial = Mutex()
    private val recoverySerial = Mutex()
    private val reports = Mutex()
    private val mutable = MutableStateFlow(BellCoreState())
    private val remoteState = MutableStateFlow(BellRemoteState())
    private val remote: AppleRemotePlayback by lazy {
        AppleRemotePlayback(scope, repos.syncPlay, repos.catalog,
            { !isPaused || pendingPlayback != null }, { listening.state.value.active || listening.state.value.busy },
            ::publishRemote)
    }
    private var directEndpoint: DirectOverlapEndpoint? = null
    private var directJob: Job? = null
    private var directOwner: Session? = null
    private var directRoute: String? = null
    private var directObserved = MutableStateFlow<RemoteOverlapVisualSample?>(null)
    private var nativeOverlap: PresentedOverlap? = null
    private var directRenderStamp = Long.MIN_VALUE
    private var remoteProjectionMode: Pair<Boolean, Boolean>? = null
    private val handoffSerial = Mutex()
    private var transferBusy = false
    private data class ExistingHandoff(val owner: Session, val target: String, val id: String)
    private var outgoingHandoff: ExistingHandoff? = null
    private data class HandoffProbe(val owner: Session, val body: RemoteOutputFollow, val generation: Long,
        val entry: Long?, val expires: Long)
    private var incomingProbe: HandoffProbe? = null
    private data class IncomingHandoff(val owner: Session, val id: String, val previous: PlaybackCheckpoint?,
        val initiallyPaused: Boolean, val generation: Long, val transportRevision: Long, val occurrence: Long,
        val follow: RemoteOutputFollow?, val proposedStart: Long, val expires: Long)
    private var incomingHandoff: IncomingHandoff? = null
    private data class FollowSource(val owner: Session, val body: RemoteOutputFollow, val generation: Long,
        val transport: Long, val occurrence: Long, val expires: Long)
    private var sourceFollow: FollowSource? = null
    private var followSourceJob: Job? = null
    private data class FollowChallenge(val body: RemoteOutputFollow, val nonce: String,
        val answer: CompletableDeferred<Unit>)
    private var followChallenge: FollowChallenge? = null
    private class FollowController(val owner: Session, val body: RemoteOutputFollow) {
        val replies = MutableStateFlow(emptySet<RemoteFollowSignal.Phase>())
    }
    private var followController: FollowController? = null
    private var readyTakeover: FollowSource? = null
    private val followedProofs = linkedSetOf<String>()
    private val listeningState = MutableStateFlow(BellListeningState())
    private val nativeInstructions = Channel<BellNativePlaybackIntent>(Channel.BUFFERED)
    private val nativeVolumeInstructions = Channel<BellNativeVolumeIntent>(Channel.CONFLATED)
    private var nativeVolumeRevision = 0L
    private var nativeObservedVolume: Int? = null
    private data class NativeDemand(val identity: Long, val generation: Long, val answer: CompletableDeferred<Boolean>)
    private val awaitNative = mutableMapOf<Long, NativeDemand>()
    private var nativeInstructionSequence = 0L
    private val listeningKeys = mutableMapOf<String, Long>()
    private val groupRequestSerial = Mutex()
    private data class GroupEOFKey(val groupId: String, val serverEntry: String, val generation: Long)
    private var reportedGroupEOF: GroupEOFKey? = null
    private var renderSampleAt = Long.MIN_VALUE
    private var renderEnded = false
    private var renderBuffering = false
    private var renderProcessingLatency = 0L
    private var renderSeekable: Boolean? = null
    private var renderRemote = false
    private var renderQuality: AudioQuality? = null
    private var renderBufferingEpoch = 0L
    private var renderBufferingTask: Job? = null
    private var notifiedGroupBuffering = false
    private var bufferingGroupId: String? = null
    private val listening: ListeningSession by lazy {
        ListeningSession(repos.syncPlay, scope, ::applyListeningQueue, ::applyListeningCommand,
            ::listeningAudio, error = { publish(BellFailure("ListeningPlayback")) },
            libraryChanged = { ++catalogInvalidation; scheduleVisibleCatalog() },
            diagnostics = object : DiagnosticReporter by NoopDiagnosticReporter {
                override fun record(code: DiagnosticCode, exceptionType: String?) {
                    // DiagnosticCode and exception class only; never log the
                    // server URL, token, response payload or media metadata.
                    NSLog("BellRemote: ${code.id} ${exceptionType.orEmpty()}")
                }
            },
            networkChanges = networkChanges,
            devicesChanged = { remote.wake() }, remotePlayback = ::receiveRemote)
    }
    private var accounts: PersistentActiveSessionRepository? = null
    private var account: Session? = null
    private var identityInitialized = false
    private var identityRevision = 0L
    private var isClosed = false
    private var pendingRecovery: LocalRecovery? = null
    private var recoveryFailure: BellFailure? = null

    private class LocalRecovery(val owner: Session, val queueIntent: Long) {
        var catalog = true
        var downloads = true
        var checkpoint = true
        fun pending() = catalog || downloads || checkpoint
    }
    private var queueIntent = 0L
    private var queue = PlaybackQueueState(emptyList(), emptyList(), -1, 0)
    private var shuffleEnabled = false
    private var repeatEnabled = false
    private var repeatOne = false
    private var autoPlayEnabled = false
    private var unshuffledKeys = emptyList<Long>()
    private var history = emptyList<PlaybackHistoryEntry>()
    private var historyProjection = emptyList<BellPlaybackHistoryEntry>()
    private var lastAudibleOccurrence: Pair<Long, Item>? = null
    private data class ContinuationKey(val ownerRevision: Long, val current: Long, val tail: Long)
    private val continuationSerial = Mutex()
    private var continuationJob: Job? = null
    private var attemptedContinuation: ContinuationKey? = null
    private var nativeTransitionsAvailable = false
    private var transitionGroupOperationOwner: Session? = null
    private var transitionSequence = 0L
    private val transitionPlanner = Mutex()
    private val transitionWithdrawals = Channel<BellTransitionWithdrawal>(Channel.BUFFERED)
    private data class TransitionPlanKey(val identity: Long, val generation: Long, val transportRevision: Long,
        val outgoing: Long, val incoming: Long, val style: SongTransition, val crossfadeSeconds: Int)
    private class TransitionLease(
        val key: TransitionPlanKey,
        val id: Long,
        val item: Item,
        val local: LocalMediaLease?,
        val quality: AudioQuality?,
    ) {
        var consumed = false
        var withdrawing = false
        val quiesced = CompletableDeferred<Unit>()
        var ticket: BellPreparedTransition? = null
    }
    private var transitionLease: TransitionLease? = null
    private var attemptedTransition: TransitionPlanKey? = null
    private var generation = 0L
    private var transportRevisionSequence = 0L
    private var activeTransportRevision = 0L
    private class PendingPlayback(
        val generation: Long,
        val revision: Long,
        val priorPositionBelongsToSelection: Boolean,
        val previousConfirmedCheckpoint: PlaybackCheckpoint?,
        val isRemote: Boolean,
        val quality: AudioQuality? = null,
        val clearsModesWhenPresented: Boolean = false,
        val pausedSeekTarget: Long? = null,
        val priorInPlaceTransport: Long? = null,
    ) {
        var consumed = false
    }
    private var pendingPlayback: PendingPlayback? = null
    private var entrySequence = 0L
    private var positionMs = 0L
    private var isPaused = true
    private var started = false
    private var lastReportAt = 0L
    private var lastCheckpointAt = 0L
    private var checkpointSequence = 0L
    private var lastCheckpoint: PlaybackCheckpoint? = null
    // Increment on a real catalog projection (refresh, disk hydration, local mutation), never for playback.
    private var catalogRevision = 0L
    private var catalogFetched = false
    private var catalog = BellLibrary()
        set(value) {
            field = value
            ++catalogRevision
        }
    private var queueEntries: List<BellQueueEntry> = emptyList()
    private var downloaded = emptyList<BellItem>()
    private var pendingWork = 0
    private val items = mutableMapOf<String, Item>()
    private val activeDownloads = mutableMapOf<String, Job>()
    private val downloadClaimSerial = Mutex()
    private var pinMaintenanceJob: Job? = null
    private var pinMaintenanceRevision = 0L
    private val suppressedPinDownloads = mutableSetOf<String>()
    private var optimizeJob: Job? = null
    private val downloadTokens = mutableMapOf<String, Any>()
    private var catalogInvalidation = 0L
    private var lastCatalogRefresh = 0L
    private var catalogForeground = false
    private var catalogVisible = false
    private var visibleCatalogTask: Job? = null
    private var visibleCatalogEpoch = 0L

    init {
        media.setAudioDelivery(appleDeliveryPolicy(preferences))
        scope.launch {
            listening.state.collect { value ->
                if (bufferingGroupId != value.group?.id) {
                    bufferingGroupId = value.group?.id
                    ++renderBufferingEpoch
                    renderBufferingTask?.cancel()
                    renderBufferingTask = null
                    notifiedGroupBuffering = false
                }
                if (listeningState.value.connected != value.connected)
                    NSLog("BellRemote: socket-connected=${value.connected}")
                listeningState.value = BellListeningState(account?.protocol == ServerProtocol.Jellyfin,
                    value.connected, value.busy, value.group?.bellGroup(), value.groups.map(ListeningGroup::bellGroup),
                    value.repeatMode.name, value.shuffle, value.confirmationEpoch, value.hasConfirmedQueue)
                publishRemote()
                publish()
            }
        }
    }

    fun snapshot(): BellCoreState = mutable.value

    fun observeState(): Flow<BellCoreState> =
        mutable.distinctUntilChangedBy { it.identityRevision }

    fun observeQueueStructure(): Flow<BellCoreState> =
        mutable.filter { it.account != null }
            .distinctUntilChangedBy { it.identityRevision to it.queueRevision }

    fun observeCatalog(): Flow<BellCoreState> =
        mutable.filter { it.account != null && (it.catalogFetched || it.library.isCached) }
            .distinctUntilChangedBy { it.identityRevision to it.catalogRevision }

    suspend fun restore(): Unit = action() {
        val owner = accountSerial.withLock {
            if (!identityInitialized) activateIdentity(repository().current.value)
            account
        }
        owner?.let { recoverLocal(it) }
    }

    suspend fun detectLoginProtocol(serverURL: String): String? =
        operation() { repos.account.detectServerProtocol(serverURL)?.name.orEmpty() }

    /** Password sign-in is currently enabled for Jellyfin, Emby and Subsonic. */
    suspend fun signIn(serverURL: String, username: String, password: String): Unit = signInProtocol(serverURL, username, password, "")

    /** Empty protocolName uses the canonical server probe; otherwise require the named dialect. */
    suspend fun signInProtocol(serverURL: String, username: String, password: String, protocolName: String): Unit = action(indicateWork = true) {
        val owner = accountSerial.withLock {
            val repository = repository()
            val found = if (protocolName.isBlank())
                repos.account.detectServerProtocol(serverURL) ?: throw CoreError("InvalidServer")
            else ServerProtocol.entries.firstOrNull { it.name.equals(protocolName, ignoreCase = true) }
                ?: throw CoreError("Unsupported")
            if (found == ServerProtocol.Plex) throw CoreError("PlexAuthorizationRequired")
            // Automatic setup can probe an address without credentials. Never run a
            // password authentication against a non-Plex server with an empty username.
            if (protocolName.isBlank() && username.isBlank()) throw CoreError("UsernameRequired")
            val authenticated = repos.account.login(serverURL, username, password, store.deviceId, found)
            commitIdentity(repository, authenticated)
            checkNotNull(account)
        }
        // Cache recovery is cancellable and does not hold the identity mutation lock.
        // An authenticated account remains valid if a local cache file is unavailable.
        currentCoroutineContext().ensureActive()
        recoverLocal(owner)
    }

    suspend fun signOutAtIdentity(expectedIdentity: Long): Unit = action() {
        accountSerial.withLock {
            if (identityRevision != expectedIdentity || account == null) throw CoreError("Stale")
            commitIdentity(repository(), null)
        }
    }

    /** Use when the user has entered a Plex server address. The canonical backend
     * proves that address corresponds to a resource from the approved account. */
    suspend fun authorizePlex(serverURL: String, openBrowser: (String) -> Unit): Unit = action(indicateWork = true) {
        val requestedIdentity = identityRevision
        val attempt = ++plexAttempt
        plexChooser = null
        val authenticated = plex.connectApprovedAddress(serverURL, openBrowser)
        val owner = accountSerial.withLock {
            if (identityRevision != requestedIdentity || plexAttempt != attempt) throw CoreError("Stale")
            commitIdentity(repository(), authenticated)
            checkNotNull(account)
        }
        recoverLocal(owner)
    }

    /** Use when no server address is known. A PIN approval offers only that account's real Plex resources. */
    suspend fun authorizePlexServers(openBrowser: (String) -> Unit): List<BellAccountChoice>? = operation() {
        val requestedIdentity = identityRevision
        val attempt = ++plexAttempt
        plexChooser = null
        val options = plex.authorize(openBrowser)
        if (identityRevision != requestedIdentity || plexAttempt != attempt || isClosed) throw CoreError("Stale")
        if (options.isEmpty()) throw CoreError("NoServers")
        val mapped = options.associateBy { NSUUID().UUIDString }
        plexChooser = (monotonicMillis() + 120_000L) to mapped
        mapped.map { (id, session) -> session.choice(id, isCurrent = false) }
    }

    suspend fun selectPlexServer(choiceId: String, address: String?): Unit = action(indicateWork = true) {
        val chooser = plexChooser?.takeIf { monotonicMillis() < it.first } ?: throw CoreError("Stale")
        val starting = chooser.second[choiceId] ?: throw CoreError("NotFound")
        val selected = plex.connect(starting, address?.ifBlank { null })
        val owner = accountSerial.withLock {
            if (plexChooser !== chooser || monotonicMillis() >= chooser.first) throw CoreError("Stale")
            commitIdentity(repository(), selected)
            checkNotNull(account)
        }
        recoverLocal(owner)
    }

    suspend fun savedAccounts(): List<BellAccountChoice>? =
        operation() {
            accountSerial.withLock {
                val repository = repository()
                val current = repository.current.value
                val candidates = (listOfNotNull(current) + repository.inactive.value).distinct()
                savedChooser = candidates.associateBy { NSUUID().UUIDString }
                savedChooser.map { (id, session) -> session.choice(id, session === current) }
            }
        }

    suspend fun selectSavedAccount(choiceId: String): Unit =
        action() {
            val owner = accountSerial.withLock {
                val selected = savedChooser[choiceId] ?: throw CoreError("Stale")
                val repository = repository()
                if (selected !in (listOfNotNull(repository.current.value) + repository.inactive.value))
                    throw CoreError("Stale")
                if (repository.current.value !== selected || account == null) commitIdentity(repository, selected)
                checkNotNull(account)
            }
            recoverLocal(owner)
        }

    fun serverConfiguration(): BellServerConfiguration? = accounts?.current?.value?.let {
        BellServerConfiguration(it.server, it.addresses, it.addressAssist)
    }

    suspend fun addServerAddress(address: String): Unit =
        action() {
            val owner = requireAccount()
            val original = checkNotNull(accounts?.current?.value)
            val verified = repos.account.changeServerAddress(owner, address)
            changeConnectionSettings(owner, original,
                original.copy(addresses = (original.addresses + verified.server).distinct(), serverId = verified.serverId))
        }

    suspend fun reorderServerAddresses(addresses: List<String>): Unit =
        action() {
            val owner = requireAccount()
            val original = checkNotNull(accounts?.current?.value)
            require(addresses.size == original.addresses.size && addresses.toSet() == original.addresses.toSet())
            changeConnectionSettings(owner, original, original.copy(addresses = addresses))
        }

    suspend fun setAddressAssist(enabled: Boolean): Unit =
        action() {
            val owner = requireAccount()
            val original = checkNotNull(accounts?.current?.value)
            changeConnectionSettings(owner, original, original.copy(addressAssist = enabled))
        }

    suspend fun selectServerAddress(address: String): Unit =
        action() {
            val owner = requireAccount()
            val original = checkNotNull(accounts?.current?.value)
            require(address in original.addresses)
            if (address != original.server) {
                val verified = repos.account.changeServerAddress(original, address)
                val attached = changeConnectionSettings(owner, original, verified)
                recoverLocal(attached)
            }
        }

    suspend fun removeServerAddress(address: String): Unit =
        action() {
            val owner = requireAccount()
            val original = checkNotNull(accounts?.current?.value)
            val remaining = original.addresses - address
            require(remaining.isNotEmpty())
            if (remaining == original.addresses) return@action
            val replacement = if (address == original.server) {
                var verified: Session? = null
                for (other in remaining) {
                    try {
                        verified = repos.account.changeServerAddress(original, other)
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Only explicitly saved and previously verified fallback addresses are tried.
                    }
                }
                (verified ?: throw CoreError("Connection")).copy(addresses = remaining)
            } else original.copy(addresses = remaining)
            val attached = changeConnectionSettings(owner, original, replacement)
            if (attached !== owner) recoverLocal(attached)
        }

    suspend fun accountServerName(): String? =
        operation() { resolveDisplayServerName(requireAccount()) }

    suspend fun refreshAccountServerName(): String? =
        operation() { resolveDisplayServerName(requireAccount(), refresh = true) }

    /**
     * Resolve just the server name, without querying a user profile or other
     * optional capabilities. Persist the same active credential record's
     * metadata, like changeConnectionSettings, without reactivating a Session.
     */
    private suspend fun resolveDisplayServerName(owner: Session, refresh: Boolean = false): String = serverNameSerial.withLock {
        requireCurrent(owner)
        if (!refresh && resolvedAccountServerName.isNotBlank()) return@withLock resolvedAccountServerName
        if (!networkConnected) return@withLock resolvedAccountServerName
        val now = monotonicMillis()
        if (serverNameAttemptAt != Long.MIN_VALUE && now - serverNameAttemptAt in 0L..30_000L)
            return@withLock resolvedAccountServerName
        serverNameAttemptAt = now
        val name = repos.account.serverName(owner).trim()
        requireCurrent(owner)
        if (name.isBlank()) return@withLock resolvedAccountServerName
        accountSerial.withLock {
            requireCurrent(owner)
            val repository = repository()
            val current = repository.current.value ?: throw CoreError("Stale")
            // Preserve alternate addresses, connection preferences and token
            // exactly as they currently are. A replaced credential record
            // cannot receive metadata resolved with an old owner's authority.
            if (current.protocol != owner.protocol || current.user.id != owner.user.id ||
                current.storageServer != owner.storageServer || current.server != owner.server ||
                current.token != owner.token) throw CoreError("Stale")
            val actual = name
            withContext(NonCancellable) {
                if (current.serverName != actual) {
                    try {
                        val updated = current.copy(serverName = actual)
                        withContext(Dispatchers.IO) { repository.setCurrent(updated) }
                        // Account screens may already hold opaque choices from
                        // savedAccounts(). Refresh only the exact metadata
                        // replacement, retaining all original IDs and every
                        // other account. Use the repository's own reference
                        // so choosing the already-active account cannot
                        // spuriously trigger a transport/identity restart.
                        val persisted = repository.current.value
                        if (persisted != null && persisted == updated) {
                            savedChooser = savedChooser.mapValues { (_, value) ->
                                if (value == current) persisted else value
                            }
                        }
                    } catch (_: Exception) {
                        // The name is still authenticated metadata even when
                        // optional persistence fails. Keep it only in memory;
                        // a subsequent session may retry the stored metadata.
                        // Existing choices remain valid against the repository.
                    }
                }
                resolvedAccountServerName = actual
                publish()
            }
            actual
        }
    }

    suspend fun accountProfile(): BellAccountProfile? =
        operation() {
            val owner = requireAccount()
            val profile = repos.account.profile(owner)
            requireCurrent(owner)
            accountMayDelete = profile.policy.delete
            val server = try { resolveDisplayServerName(owner) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { resolvedAccountServerName }
            requireCurrent(owner)
            val quick = owner.protocol == ServerProtocol.Jellyfin && repos.account.supportsQuickConnect(owner)
            requireCurrent(owner)
            val mediaBrowser = owner.protocol in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby)
            BellAccountProfile(BellAccount(owner.user.name, owner.server, owner.protocol.name, server.ifBlank { owner.serverName }), server,
                profile.policy.admin, profile.policy.delete, quick,
                mediaBrowser || owner.protocol == ServerProtocol.Subsonic && owner.server.startsWith("https://", true),
                mediaBrowser, mediaBrowser && profile.policy.admin)
        }

    suspend fun accountAvatar(): NSData? = operation() {
        val owner = requireAccount()
        val profile = repos.account.profile(owner)
        val link = repos.account.avatar(owner, profile.imageTag)
        if (link.isBlank()) throw CoreError("NotFound")
        val image = repos.artwork.load(link).asNSData()
        requireCurrent(owner)
        image
    }

    suspend fun updatePassword(current: String, replacement: String): Unit =
        action() {
            val owner = requireAccount()
            require(replacement.isNotEmpty())
            if (owner.protocol == ServerProtocol.Plex) throw CoreError("Unsupported")
            repos.account.updatePassword(owner, current, replacement)
            requireCurrent(owner)
            if (owner.protocol == ServerProtocol.Subsonic) {
                val renewed = repos.account.login(owner.server, owner.user.name, replacement, owner.deviceId, owner.protocol)
                val attached = accountSerial.withLock {
                    requireCurrent(owner)
                    val repository = repository()
                    val settings = checkNotNull(repository.current.value)
                    commitIdentity(repository, settings.copy(token = renewed.token))
                    checkNotNull(account)
                }
                recoverLocal(attached)
            }
        }

    suspend fun updateAccountAvatar(jpeg: NSData): Unit = action() {
        val owner = requireAccount()
        if (owner.protocol !in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby)) throw CoreError("Unsupported")
        require(jpeg.length in 1UL..(10UL * 1024UL * 1024UL))
        val data = ByteArray(jpeg.length.toInt()).apply {
            usePinned { memcpy(it.addressOf(0), jpeg.bytes, jpeg.length) }
        }
        repos.account.updateAvatar(owner, data)
        requireCurrent(owner)
    }

    /** Device path/foreground event hook; preference is opt-in. No process-wide idle health timer. */
    suspend fun reconnectAssistedAddress(): Unit =
        action() {
            val owner = requireAccount()
            val original = checkNotNull(accounts?.current?.value)
            if (!original.addressAssist || original.addresses.size < 2) return@action
            for (address in original.addresses) {
                val verified = try {
                    repos.account.changeServerAddress(original, address)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                requireCurrent(owner)
                val attached = changeConnectionSettings(owner, original, verified)
                if (attached !== owner) recoverLocal(attached)
                return@action
            }
            throw CoreError("Connection")
        }

    suspend fun accountDevices(): List<BellAccountDevice>? =
        operation() {
            val owner = requireAccount()
            val devices = repos.account.listDevices(owner)
            requireCurrent(owner)
            val appearances = remote.overlapDevices(owner).filter { it.deviceId.isNotBlank() }.groupBy { it.deviceId }
            devices.map {
                val glyph = appearances[it.id]?.singleOrNull()?.appearance?.glyph
                BellAccountDevice(it.id, it.name, it.appName, it.id == owner.deviceId, glyph?.name, glyph?.rotateDegrees ?: 0)
            }
        }

    suspend fun removeAccountDevice(deviceId: String): Unit =
        action() {
            val owner = requireAccount()
            require(deviceId.isNotBlank() && deviceId != owner.deviceId)
            val current = repos.account.listDevices(owner)
            requireCurrent(owner)
            require(current.any { it.id == deviceId })
            repos.account.removeDevice(owner, deviceId)
            requireCurrent(owner)
        }

    /** Authorizes another device's explicit user-entered Jellyfin Quick Connect code. */
    suspend fun authorizeQuickConnect(code: String): Unit =
        action() {
            val owner = requireAccount()
            if (owner.protocol != ServerProtocol.Jellyfin) throw CoreError("Unsupported")
            val trimmed = code.trim()
            require(trimmed.length in 4..12 && trimmed.all(Char::isDigit))
            if (!repos.account.quickConnectEnabled(owner)) throw CoreError("Unsupported")
            requireCurrent(owner)
            if (!repos.account.authorizeQuickConnect(owner, trimmed)) throw CoreError("Unauthorized")
            requireCurrent(owner)
        }

    fun remoteSnapshot(): BellRemoteState = remoteState.value

    fun observeRemoteState(): StateFlow<BellRemoteState> = remoteState.asStateFlow()

    fun setApplicationForeground(value: Boolean) {
        remote.setForeground(value)
        catalogForeground = value
        if (!value) nativeVolumeRevision++
        updateDirectOverlap()
        if (!value) {
            visibleCatalogTask?.cancel()
            pinMaintenanceJob?.cancel()
            warmLyricsJob?.cancel()
            warmLyricsKey = null
        } else {
            scheduleVisibleCatalog()
            prewarmLyrics()
            schedulePinMaintenance()
            scheduleDownloadOptimization()
        }
    }

    /** True only when a catalog page can actually present a library refresh. */
    fun setCatalogVisible(value: Boolean) {
        catalogVisible = value
        if (!value) visibleCatalogTask?.cancel() else scheduleVisibleCatalog()
    }

    private fun scheduleVisibleCatalog() {
        if (!catalogForeground || !catalogVisible || lastCatalogRefresh == catalogInvalidation ||
            visibleCatalogTask?.isActive == true || account == null) return
        val owner = account
        val epoch = ++visibleCatalogEpoch
        visibleCatalogTask = scope.launch {
            kotlinx.coroutines.delay(500L)
            if (account !== owner || !catalogForeground || !catalogVisible) return@launch
            var failure: BellFailure? = null
            try {
                refreshLibrary()
            } catch (error: BellRequestError) {
                failure = error.failure
            } finally {
                if (visibleCatalogEpoch == epoch) visibleCatalogTask = null
            }
            if (visibleCatalogEpoch == epoch && failure == null && account === owner && lastCatalogRefresh != catalogInvalidation)
                scheduleVisibleCatalog()
        }
    }

    fun setRemoteBrowserVisible(value: Boolean) { remote.setBrowserVisible(value) }

    fun reportNetworkPath(connected: Boolean, cellularOrExpensive: Boolean) {
        val changed = networkConnected != connected || networkMetered != cellularOrExpensive
        networkConnected = connected
        if (!connected) stopDirectOverlap()
        networkMetered = cellularOrExpensive
        media.observeNetworkPath(connected, cellularOrExpensive)
        if (changed) {
            if (connected) {
                networkPathChanged()
                account?.let { owner -> scope.launch {
                    try { if (account === owner) resolveDisplayServerName(owner, refresh = true) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { }
                } }
                schedulePinMaintenance()
                scheduleDownloadOptimization()
                warmLyricsKey = null
                prewarmLyrics()
            } else {
                warmLyricsJob?.cancel()
                pinMaintenanceJob?.cancel()
            }
        }
    }

    fun setNetworkMetered(value: Boolean) { reportNetworkPath(connected = true, cellularOrExpensive = value) }

    fun networkPathChanged() {
        stopDirectOverlap()
        updateDirectOverlap()
        networkChanges.tryEmit(Unit)
        remote.wake()
    }

    /** Swift supplies true hardware type and orientation, not a resizable window size. */
    fun updateDeviceAppearance(deviceType: String, rotationDegrees: Int) {
        val type = DeviceAppearance.Type.entries.firstOrNull { it.wire == deviceType }
            ?: DeviceAppearance.Type.Unknown
        val rotation = DeviceAppearance.Rotation.entries.firstOrNull { it.turns * 90 == rotationDegrees }
            .takeIf { type.rotates }
        val appearance = DeviceAppearance(type, rotation)
        // These are Bell-owned geometric fallback outlines. Bell readers decode
        // only the canonical state fragment and choose their own SF glyph.
        val body = if (type == DeviceAppearance.Type.Tablet)
            """<rect x="4" y="6" width="32" height="28" rx="4"/>"""
        else """<rect x="10" y="3" width="20" height="34" rx="4"/>"""
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40"><g fill="none" stroke="#111" stroke-width="2">$body</g></svg>"""
        DeviceAppearanceV1.iconUrl(appearance, svg)?.let { deviceIconUrls.tryEmit(it) }
    }

    suspend fun refreshRemoteDevices(): Unit = action() {
        remote.refresh(requireAccount())
    }

    private data class OutputSourceFence(
        val generation: Long, val revision: Long, val intent: Long, val pending: Long?,
        val occurrence: Long?, val paused: Boolean, val route: String?,
        val remoteItem: String?, val remoteOccurrence: String?, val remotePaused: Boolean?,
    )

    private fun outputSourceFence(): OutputSourceFence {
        val route = remote.routeIdentity()
        val target = if (isPaused) remote.snapshot().presentationTarget?.takeIf { it.id == route } else null
        return OutputSourceFence(generation, activeTransportRevision, queueIntent, pendingPlayback?.revision,
            queue.keys.getOrNull(queue.currentIndex), isPaused, route,
            target?.item?.id?.jellyfinItemIdentity(), target?.playingEntryId, target?.isPaused)
    }

    private fun requireOutputSource(expected: OutputSourceFence) {
        if (outputSourceFence() != expected) throw CoreError("Stale")
    }

    private fun requireRemoteOccurrence(expected: OutputSourceFence, device: RemotePlaybackDevice) {
        if (expected.route != device.id || expected.remoteOccurrence == null ||
            expected.remoteOccurrence != device.playingEntryId ||
            expected.remoteItem != device.item?.id?.jellyfinItemIdentity() ||
            expected.remotePaused != device.playback?.paused) throw CoreError("Stale")
    }

    suspend fun selectRemoteDevice(deviceId: String?): Unit = action() {
        val owner = requireAccount()
        withOutputRequest(owner) {
            if (listening.state.value.active || listening.state.value.busy) throw CoreError("ListeningGroupActive")
            // The entire selected source is captured before any suspend.
            // A different track, a seek/reopen or an observed device's
            // occurrence change during discovery invalidates this user action.
            val expected = outputSourceFence()
            if (expected.pending != null && deviceId != null) throw CoreError("HandoffUnavailable")
            if (owner.protocol == ServerProtocol.Jellyfin && nativeHandoffAvailable) {
                remote.refresh(owner, hydrate = false)
                requireHandoffOwner(owner)
                requireOutputSource(expected)
                val roster = remote.snapshot(handoffEnabled = true)
                val source = roster.outputs.firstOrNull { it.id == expected.route }
                val destination = roster.outputs.firstOrNull { it.id == deviceId }
                if (deviceId != null && destination == null) throw CoreError("RemoteOutputUnavailable")
                val liveRemote = isPaused && source != null && source.supportsBellHandoff &&
                    source.item != null && !source.isPaused
                val canMove = destination?.supportsBellHandoff == true &&
                    (!isPaused || (liveRemote && expected.route != deviceId))
                val canReturn = deviceId == null && isPaused &&
                    (outgoingHandoff?.owner === owner || liveRemote)
                if (canMove || canReturn) {
                    performOutputTransfer(owner, deviceId, expected)
                    return@withOutputRequest
                }
            }
            // A foreign client has no authenticated handoff receipt that can
            // prove it accepted this exact queue/position. Unlike Android's
            // generic PlayNow fallback we conservatively refuse an active
            // move instead of hiding the audible source behind an idle route.
            val activeLocalMove = !expected.paused && deviceId != null
            val activeRemoteMove = expected.paused && expected.remoteItem != null &&
                expected.remotePaused == false && deviceId != expected.route
            if (activeLocalMove || activeRemoteMove) throw CoreError("HandoffUnavailable")
            awaitTransitionQuiescence(owner)
            requireCurrent(owner)
            requireOutputSource(expected)
            remote.select(owner, deviceId)
        }
    }

    // Capture ownership before suspending and reject a second selection/move
    // rather than queueing a stale destination behind an in-flight transfer.
    private suspend fun withOutputRequest(owner: Session, work: suspend () -> Unit) {
        requireCurrent(owner)
        if (!handoffSerial.tryLock()) throw CoreError("HandoffBusy")
        try {
            requireCurrent(owner)
            work()
        } finally {
            handoffSerial.unlock()
        }
    }

    suspend fun remotePlay(deviceId: String, itemIds: List<String>, index: Int, positionMs: Long,
        mode: String): Unit = action() {
        val owner = requireAccount()
        val queueMode = RemoteQueueMode.entries.firstOrNull { it.name.equals(mode, ignoreCase = true) }
            ?: throw CoreError("Unsupported")
        val verified = resolveTracks(owner, itemIds)
        requireServerTracks(verified)
        remote.play(owner, deviceId, verified.map { it.id }, index, positionMs, queueMode)
    }

    suspend fun remoteTransport(deviceId: String, command: String, positionMs: Long): Unit = action() {
        val control = RemoteTransport.entries.firstOrNull { it.name.equals(command, ignoreCase = true) }
            ?: throw CoreError("Unsupported")
        remote.control(requireAccount(), deviceId, control, positionMs.takeIf { control == RemoteTransport.Seek })
    }

    /** A system command belongs to the device/occurrence displayed when the event was received. */
    fun remoteMediaSampleAge(sampledAtMs: Long): Long = if (sampledAtMs < 0L) -1L else (monotonicMillis() - sampledAtMs).coerceAtLeast(0L)

    /** App-only authorization for the current Swift NowPlaying extension lease.
     * Never expose saved/inactive accounts or emit this credential into presentation attributes. */
    fun remoteMediaAuthorization(deviceId: String, itemId: String, entryId: String?, expectedIdentity: Long): String? {
        val owner = account ?: return null
        if (isClosed || identityRevision != expectedIdentity || itemId.isEmpty() || transferBusy ||
            transitionGroupOperationOwner != null || listening.state.value.active || listening.state.value.busy ||
            remote.routeIdentity() != deviceId) return null
        val snapshot = remote.snapshot()
        val selected = snapshot.presentationTarget ?: return null
        if (snapshot.failure != null || selected.id != deviceId || selected.item?.id != itemId ||
            selected.playingEntryId != entryId) return null
        val live = remote.overlapDevices(owner).firstOrNull { it.id == deviceId } ?: return null
        if (live.item?.id != itemId || live.playingEntryId != entryId || live.playback == null) return null
        return appleJson.encodeToString(owner)
    }

    suspend fun remoteMediaTransport(deviceId: String, itemId: String, entryId: String?, expectedIdentity: Long,
        command: String, positionMs: Long): Unit = action() {
        if (expectedIdentity != identityRevision || itemId.isEmpty()) throw CoreError("Stale")
        val owner = requireAccount()
        val control = RemoteTransport.entries.firstOrNull { it.name.equals(command, ignoreCase = true) }
            ?: throw CoreError("Unsupported")
        withOutputRequest(owner) {
            remote.control(owner, deviceId, control, positionMs.takeIf { control == RemoteTransport.Seek },
                expectedItemId = itemId, expectedEntryId = entryId,
                current = { identityRevision == expectedIdentity && account === owner &&
                    !transferBusy && transitionGroupOperationOwner == null &&
                    remote.routeIdentity() == deviceId })
        }
    }

    suspend fun setRemoteVolume(deviceId: String, percent: Int): Unit =
        action() { remote.volume(requireAccount(), deviceId, percent) }

    suspend fun jumpRemoteQueue(deviceId: String, entryId: String): Unit =
        action() { remote.jump(requireAccount(), deviceId, entryId) }

    private fun stopDirectOverlap() {
        val previous = directJob
        directEndpoint?.revoke()
        directEndpoint = null
        directJob = null
        directOwner = null
        directRoute = null
        directObserved.value = null
        nativeOverlap = null
        directRenderStamp = Long.MIN_VALUE
        previous?.cancel()
    }

    private fun directAllowed(owner: Session): Boolean = !isClosed && account === owner &&
        owner.protocol == ServerProtocol.Jellyfin && nativeHandoffAvailable && networkConnected &&
        listening.state.value.connected && !listening.state.value.active && !listening.state.value.busy &&
        transitionGroupOperationOwner == null && !transferBusy && followController == null &&
        readyTakeover?.let { it.owner === owner && it.expires > monotonicMillis() } != true &&
        sourceFollow?.let { it.owner === owner && it.expires > monotonicMillis() } != true

    private fun reportedHandoff(owner: Session) = incomingHandoff?.takeIf {
        it.owner === owner && it.generation == generation && it.follow == null
    }?.id

    /** Sender identity must still own the actual outgoing entry at read time. */
    private fun directAudio(owner: Session): AudioSnapshot {
        val lease = transitionLease
        val overlap = nativeOverlap?.takeIf { p -> lease != null && lease.id == p.epoch && !lease.withdrawing &&
            matchesTransition(lease.id, generation, activeTransportRevision) === lease && lease.consumed &&
            lease.key.incoming == p.targetKey && queue.keys.getOrNull(queue.currentIndex) == lease.key.outgoing &&
            !lease.item.isLocalImport() && queue.items.getOrNull(queue.currentIndex)?.isLocalImport() == false }
        return AudioSnapshot(paused = !directAllowed(owner) || remote.routeIdentity() != null || !started || isPaused ||
            pendingPlayback != null, buffering = renderBuffering, ended = renderEnded, presentedOverlap = overlap)
    }

    /** Identity, WS, route, taking-over and group boundaries invalidate proof/nonces immediately. */
    private fun updateDirectOverlap() {
        val owner = account
        val route = remote.routeIdentity()
        if (owner == null || !directAllowed(owner) || (route != null && !catalogForeground)) {
            if (directEndpoint != null) stopDirectOverlap()
            return
        }
        if (directOwner !== owner || directRoute != route) {
            stopDirectOverlap()
            directOwner = owner
            directRoute = route
            val job = SupervisorJob(scope.coroutineContext[Job]); directJob = job
            val child = CoroutineScope(scope.coroutineContext + job)
            val endpoint = DirectOverlapEndpoint(child, owner, repos.syncPlay, { directAudio(owner) }, { queue },
                { reportedHandoff(owner) }, { !directAllowed(owner) || route != remote.routeIdentity() }, catalogForeground)
            directEndpoint = endpoint
            child.launch {
                var artKey: Triple<String, Long, String>? = null
                var artJob: Job? = null
                endpoint.observations.collect {
                    if (directEndpoint === endpoint) {
                        val point = endpoint.current()
                        directObserved.value = point
                        val entry = point?.sample?.incoming?.entryId
                        val key = if (point != null && entry != null) Triple(point.deviceId, point.sample.epoch, entry) else null
                        if (key != artKey) {
                            artKey = key
                            artJob?.cancel()
                            if (point != null && entry != null) artJob = child.launch {
                                remote.hydrateOverlapItem(owner, point.deviceId, entry, point.sample.incoming.id) {
                                    directEndpoint === endpoint && endpoint.current()?.let {
                                        it.deviceId == point.deviceId && it.sample.epoch == point.sample.epoch &&
                                            it.sample.incoming == point.sample.incoming
                                    } == true
                                }
                            }
                        }
                    }
                }
            }
        }
        val endpoint = directEndpoint ?: return
        endpoint.route(remote.overlapDevices(owner), route, remote.overlapSeek(owner), catalogForeground)
        directObserved.value = endpoint.current()
    }

    fun observeDirectOverlap(): Flow<Boolean> = directObserved.map { true }

    fun directOverlapSnapshot(): BellOverlapPoint? {
        val owner = account ?: return null
        if (!directAllowed(owner) || !catalogForeground || remote.routeIdentity() != directRoute) return null
        val point = directEndpoint?.current() ?: return null
        val s = point.sample
        val age = monotonicMillis() - point.sampledAt
        if (age !in 0L..600L || remote.overlapDevices(owner).none { it.id == point.deviceId }) return null
        return BellOverlapPoint(identityRevision, point.deviceId, s.epoch, s.outgoing.id, s.outgoing.entryId ?: return null,
            s.incoming.id, s.incoming.entryId ?: return null, s.outgoingMs, s.incomingMs, s.progress,
            s.mode == SongTransition.AutoMix.preference, 600L - age, point.sampledAt)
    }

    fun reportNativeOverlap(transitionId: Long, generation: Long, transportRevision: Long, renderStamp: Long,
        outgoingMs: Long, incomingMs: Long, progress: Float, autoMix: Boolean, offsetMs: Long) {
        val owner = account ?: return
        val lease = matchesTransition(transitionId, generation, transportRevision) ?: return
        if (!directAllowed(owner) || remote.routeIdentity() != null || !lease.consumed || lease.withdrawing ||
            isPaused || !started || renderEnded || renderBuffering || pendingPlayback != null ||
            queue.keys.getOrNull(queue.currentIndex) != lease.key.outgoing || lease.item.isLocalImport() ||
            queue.items.getOrNull(queue.currentIndex)?.isLocalImport() != false ||
            renderStamp <= directRenderStamp || renderStamp <= 0 || offsetMs !in -250L..250L ||
            !progress.isFinite() || progress <= 0f || progress > 1f || outgoingMs < 0 || incomingMs < 0 ||
            (autoMix && lease.key.style != SongTransition.AutoMix)) return
        directRenderStamp = renderStamp
        nativeOverlap = PresentedOverlap(lease.key.incoming, lease.id,
            if (autoMix) SongTransition.AutoMix else SongTransition.Crossfade, outgoingMs, incomingMs,
            progress, monotonicMillis() + offsetMs)
        directEndpoint?.audioChanged()
    }

    private fun publishRemote() {
        updateDirectOverlap()
        remoteState.value = remote.snapshot(transferBusy, outgoingHandoff?.let { it.owner === account } == true,
            handoffEnabled = nativeHandoffAvailable)
    }

    /** Enable only when the actual native Load/Pause/Stop observer is installed. */
    fun setNativeHandoffAvailable(available: Boolean) {
        if (nativeHandoffAvailable == available) return
        nativeHandoffAvailable = available
        if (!available) {
            incomingProbe = null
            incomingHandoff = null
            sourceFollow = null
            readyTakeover = null
            followSourceJob?.cancel()
        }
        if (account != null) networkChanges.tryEmit(Unit)
        publishRemote()
    }

    /** Explicit move uses the same serialized transaction as a capable device pick. */
    suspend fun transferListeningOutput(deviceId: String?): Unit = action() {
        val owner = requireAccount()
        withOutputRequest(owner) {
            performOutputTransfer(owner, deviceId)
        }
    }

    private suspend fun performOutputTransfer(owner: Session, deviceId: String?,
        expected: OutputSourceFence = outputSourceFence(),
    ) {
        requireHandoffOwner(owner)
        requireOutputSource(expected)
        transferBusy = true
        publishRemote()
        try {
            awaitTransitionQuiescence(owner)
            requireHandoffOwner(owner)
            requireOutputSource(expected)
            val source = remote.routeIdentity()
            when {
                deviceId == null && outgoingHandoff != null -> returnHandoff(owner, expected)
                deviceId == null && source != null && isPaused -> takeOverObserved(owner, source, expected)
                deviceId != null && source != null && source != deviceId && isPaused ->
                    moveBetweenDevices(owner, source, deviceId, expected)
                deviceId != null && !isPaused -> beginHandoff(owner, deviceId)
                else -> throw CoreError("HandoffUnavailable")
            }
        } finally {
            if (account === owner) { transferBusy = false; publishRemote() }
        }
    }

    private fun requireHandoffOwner(owner: Session) {
        requireCurrent(owner)
        if (!nativeHandoffAvailable || owner.protocol != ServerProtocol.Jellyfin)
            throw CoreError("Unsupported")
        if (listening.state.value.active || listening.state.value.busy) throw CoreError("ListeningGroupActive")
    }

    private suspend fun handoffDevice(owner: Session, id: String): RemotePlaybackDevice {
        requireHandoffOwner(owner)
        val devices = repos.syncPlay.playbackDevices(owner)
        requireHandoffOwner(owner)
        return devices.firstOrNull { it.id == id && it.controllable && it.reachable && it.supportsHandoff &&
            it.mediaTypes.any { type -> type.equals("audio", ignoreCase = true) } &&
            sameRemotePlaybackOwner(owner.user.id, it.ownerUserId) } ?: throw CoreError("RemoteOutputUnavailable")
    }

    private fun String.jellyfinItemIdentity() = replace("-", "").lowercase()

    private fun newFollowNonce() = NSUUID().UUIDString.lowercase()

    private fun RemotePlaybackDevice.matchesFollow(body: RemoteOutputFollow, afterMs: Long? = null) =
        id == body.to && supportsHandoff && !playingEntryId.isNullOrBlank() &&
            item?.id?.jellyfinItemIdentity() == body.itemId.jellyfinItemIdentity() &&
            playback?.let { !it.paused && (afterMs == null || (it.ticks ?: 0L) / 10_000L > afterMs) } == true

    private fun RemotePlaybackDevice.matchesFollowSource(body: RemoteOutputFollow) =
        id == body.from && supportsHandoff && playingEntryId == body.fromEntry &&
            item?.id?.jellyfinItemIdentity() == body.itemId.jellyfinItemIdentity() && playback?.paused == false

    private suspend fun followBody(owner: Session, from: RemotePlaybackDevice, destinationId: String?): RemoteOutputFollow {
        val self = repos.syncPlay.overlapSelfSessionId(owner) ?: throw CoreError("RemoteOutputUnavailable")
        requireHandoffOwner(owner)
        val item = from.item?.takeIf { it.type == "Audio" } ?: throw CoreError("RemoteQueueUnavailable")
        val key = from.playingEntryId ?: throw CoreError("RemoteQueueUnavailable")
        return RemoteOutputFollow(from.id, destinationId ?: self, self, newFollowNonce(), item.id, key)
            .takeIf { from.playback?.paused == false && it.isWellFormed() } ?: throw CoreError("HandoffUnavailable")
    }

    private fun remoteQueue(from: RemotePlaybackDevice, body: RemoteOutputFollow): Pair<List<String>, Int> {
        if (!from.matchesFollowSource(body)) throw CoreError("Stale")
        val index = from.queue.indexOfFirst { it.entryId == body.fromEntry &&
            it.id.jellyfinItemIdentity() == body.itemId.jellyfinItemIdentity() }
        if (index !in from.queue.indices || from.queue.size > 10_000) throw CoreError("RemoteQueueUnavailable")
        return from.queue.map(PlaybackQueueEntry::id) to index
    }

    private suspend fun awaitFollowReply(exchange: FollowController, phase: RemoteFollowSignal.Phase, timeout: Long): Boolean =
        withTimeoutOrNull(timeout) {
            exchange.replies.first { phase in it }
            followController === exchange && account === exchange.owner
        } == true

    private suspend fun moveBetweenDevices(owner: Session, fromId: String, toId: String, expected: OutputSourceFence) {
        if (fromId == toId) throw CoreError("HandoffUnavailable")
        val from = handoffDevice(owner, fromId)
        requireRemoteOccurrence(expected, from)
        val to = handoffDevice(owner, toId)
        requireOutputSource(expected)
        val body = followBody(owner, from, to.id)
        val exchange = FollowController(owner, body)
        val move = ExistingHandoff(owner, to.id, body.proof)
        var began = false
        var committed = false
        fun stillCurrent() = account === owner && followController === exchange && isPaused &&
            !listening.state.value.active && !listening.state.value.busy && remote.routeIdentity() == fromId
        followController = exchange
        try {
            if (!stillCurrent()) throw CoreError("Stale")
            repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.Probe, body))
            repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.SourceProbe, body))
            if (!awaitFollowReply(exchange, RemoteFollowSignal.Phase.ProbeAck, 2_500L) ||
                !awaitFollowReply(exchange, RemoteFollowSignal.Phase.SourceAck, 2_500L) || !stillCurrent())
                throw CoreError("HandoffNotConfirmed")
            val fresh = handoffDevice(owner, fromId)
            val (ids, index) = remoteQueue(fresh, body)
            val verified = resolveTracks(owner, ids)
            requireServerTracks(verified)
            val start = (fresh.playback?.ticks ?: 0L).coerceAtLeast(0L) / 10_000L
            if (!stillCurrent()) throw CoreError("Stale")
            began = true
            repos.syncPlay.handoff(owner, to.id, RemotePlaybackCommand.Handoff(body.proof, restore = false,
                RemotePlaybackCommand.Play(verified.map(Item::id), RemoteQueueMode.PlayNow, index, start),
                RemoteHandoffOptions(autoPlayEnabled, repeatEnabled, repeatOne), follow = body))
            if (!awaitFollowReply(exchange, RemoteFollowSignal.Phase.Ready, 12_000L) || !stillCurrent())
                throw CoreError("HandoffNotConfirmed")
            val destination = withTimeoutOrNull(7_000L) {
                while (stillCurrent()) {
                    val sample = handoffDevice(owner, to.id)
                    if (sample.matchesFollow(body, start)) return@withTimeoutOrNull sample
                    delay(1_000L)
                }
                null
            } ?: throw CoreError("HandoffNotConfirmed")
            val liveSource = handoffDevice(owner, fromId)
            val liveDestination = handoffDevice(owner, to.id)
            if (!liveSource.matchesFollowSource(body) || !liveDestination.matchesFollow(body, start) ||
                liveDestination.playingEntryId != destination.playingEntryId || !stillCurrent()) throw CoreError("Stale")
            committed = true
            repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.Commit, body))
            if (!awaitFollowReply(exchange, RemoteFollowSignal.Phase.Committed, 8_000L) || !stillCurrent())
                throw CoreError("HandoffNotConfirmed")
            outgoingHandoff = null
            remote.adoptVerifiedTransfer(owner, destination)
        } finally {
            if (followController === exchange) followController = null
            if (began && !committed && account === owner) rollbackRemoteHandoff(move)
        }
    }

    private suspend fun takeOverObserved(owner: Session, sourceId: String, expected: OutputSourceFence) {
        val source = handoffDevice(owner, sourceId)
        requireRemoteOccurrence(expected, source)
        requireOutputSource(expected)
        val body = followBody(owner, source, destinationId = null)
        val exchange = FollowController(owner, body)
        var local: BellPlaybackLoad? = null
        var commitRequested = false
        followController = exchange
        try {
            repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.SourceProbe, body))
            if (!awaitFollowReply(exchange, RemoteFollowSignal.Phase.SourceAck, 2_500L) ||
                remote.routeIdentity() != sourceId || !isPaused) throw CoreError("HandoffNotConfirmed")
            val fresh = handoffDevice(owner, sourceId)
            val (ids, index) = remoteQueue(fresh, body)
            val intent = ++queueIntent
            val tracks = resolveTracks(owner, ids)
            requireIntent(owner, intent)
            requireServerTracks(tracks)
            val start = (fresh.playback?.ticks ?: 0L).coerceAtLeast(0L) / 10_000L
            val ticket = openSelection(owner, intent, PlaybackQueueState(tracks, keys(tracks.size),
                index, tracks.lastIndex - index), start)
            local = ticket
            nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = true)
            if (!awaitHandoffPresentation(owner, ticket.generation, ticket.transportRevision, ticket.positionMs) ||
                !handoffDevice(owner, sourceId).matchesFollowSource(body)) throw CoreError("HandoffNotConfirmed")
            val key = queue.keys.getOrNull(queue.currentIndex) ?: throw CoreError("Stale")
            if (generation != ticket.generation || activeTransportRevision != ticket.transportRevision)
                throw CoreError("Stale")
            readyTakeover = FollowSource(owner, body, ticket.generation, ticket.transportRevision, key,
                monotonicMillis() + 8_000L)
            commitRequested = true
            repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.Commit, body))
            if (!awaitFollowReply(exchange, RemoteFollowSignal.Phase.Committed, 8_000L))
                throw CoreError("HandoffNotConfirmed")
            requireHandoffOwner(owner)
            if (generation != ticket.generation || activeTransportRevision != ticket.transportRevision)
                throw CoreError("Stale")
            remote.adoptVerifiedTransfer(owner, null)
        } finally {
            if (followController === exchange) followController = null
            if (readyTakeover?.body == body) readyTakeover = null
            val abandoned = local
            if (!commitRequested && abandoned != null && account === owner &&
                generation == abandoned.generation && activeTransportRevision == abandoned.transportRevision) {
                // No Commit means the proven source was not asked to pause; park only our own tentative audio.
                withContext(NonCancellable) {
                    withTimeoutOrNull(1_500L) {
                        try { nativePlayback(owner, "Pause") }
                        catch (_: Exception) { /* Exact local command lease remains authoritative. */ }
                    }
                }
            }
        }
    }

    private suspend fun beginHandoff(owner: Session, deviceId: String) {
        if (incomingHandoff?.let { it.follow != null && it.expires < monotonicMillis() } == true)
            incomingHandoff = null
        val previousIncoming = incomingHandoff
        // A completed legacy handoff is still the current audible queue and
        // remains tagged until this user's new move succeeds. A private proof
        // transaction still in progress must not be superseded.
        if (outgoingHandoff != null || previousIncoming?.follow != null || isPaused ||
            pendingPlayback != null || renderBuffering || activeTransportRevision <= 0L)
            throw CoreError("HandoffUnavailable")
        val item = queue.items.getOrNull(queue.currentIndex)?.takeUnless { it.isLocalImport() }
            ?: throw CoreError("LocalOnly")
        val entry = queue.keys[queue.currentIndex]
        val expectedGeneration = generation
        val expectedTransport = activeTransportRevision
        val expectedIntent = queueIntent
        fun stillCurrent() = account === owner && queueIntent == expectedIntent && generation == expectedGeneration &&
            activeTransportRevision == expectedTransport && queue.keys.getOrNull(queue.currentIndex) == entry &&
            pendingPlayback == null && !renderEnded && !listening.state.value.active && !listening.state.value.busy
        val target = handoffDevice(owner, deviceId)
        if (!stillCurrent() || isPaused || renderBuffering) throw CoreError("Stale")
        val playlist = queue.items.withIndex().filter { !it.value.isLocalImport() && it.value.type == "Audio" }
        val index = playlist.indexOfFirst { it.index == queue.currentIndex }
        if (index < 0 || playlist.size > 10_000) throw CoreError("LocalOnly")
        val start = positionMs
        val handoff = ExistingHandoff(owner, target.id, NSUUID().UUIDString.lowercase())
        var sent = false
        var pauseIssued = false
        var completed = false
        try {
            sent = true
            repos.syncPlay.handoff(owner, target.id, RemotePlaybackCommand.Handoff(handoff.id, restore = false,
                RemotePlaybackCommand.Play(playlist.map { it.value.id }, RemoteQueueMode.PlayNow, index, start),
                RemoteHandoffOptions(autoPlayEnabled, repeatEnabled, repeatOne)))
            // A native receiver may take 12s to load, then report its next
            // progressing presentation at a 10s server heartbeat. Leave a
            // bounded 3s for the two observation requests; retain exact
            // occurrence, item identity and positive advancement proof.
            val confirmed = withTimeoutOrNull(25_000L) {
                while (stillCurrent() && !isPaused && !renderBuffering) {
                    val current = handoffDevice(owner, target.id)
                    if (current.playingEntryId?.startsWith(handoff.id + "/") == true &&
                        current.item?.id?.jellyfinItemIdentity() == item.id.jellyfinItemIdentity() &&
                        current.playback?.let { !it.paused && (it.ticks ?: 0L) / 10_000L > start } == true)
                        return@withTimeoutOrNull current
                    delay(1_000L)
                }
                null
            } ?: throw CoreError("HandoffNotConfirmed")
            if (!stillCurrent() || isPaused || renderBuffering) throw CoreError("Stale")
            // If observing Pause fails, preserve the only *known* live destination and its return token.
            outgoingHandoff = handoff
            pauseIssued = true
            nativePlayback(owner, "Pause")
            val localPaused = withTimeoutOrNull(1_750L) {
                mutable.first { !stillCurrent() || isPaused }
                stillCurrent() && isPaused
            } == true
            if (!localPaused) throw CoreError("NativePlayback")
            remote.adoptVerifiedTransfer(owner, confirmed)
            // The newly chosen route now owns playback; old legacy Restore
            // receipts cannot replace a successfully moved local session.
            if (incomingHandoff === previousIncoming) incomingHandoff = null
            completed = true
        } finally {
            if (sent && !completed && !pauseIssued && account === owner) {
                rollbackRemoteHandoff(handoff)
            }
        }
    }

    private suspend fun rollbackRemoteHandoff(move: ExistingHandoff) = withContext(NonCancellable) {
        withTimeoutOrNull(1_500L) {
            if (account !== move.owner) return@withTimeoutOrNull
            try { repos.syncPlay.handoff(move.owner, move.target,
                RemotePlaybackCommand.Handoff(move.id, restore = true)) }
            catch (_: Exception) { /* Network/owner may already have changed. */ }
        }
    }

    private suspend fun returnHandoff(owner: Session, expectedSource: OutputSourceFence) {
        val move = outgoingHandoff?.takeIf { it.owner === owner } ?: throw CoreError("HandoffUnavailable")
        val fresh = handoffDevice(owner, move.target)
        requireRemoteOccurrence(expectedSource, fresh)
        requireOutputSource(expectedSource)
        val entry = fresh.playingEntryId?.takeIf { it.startsWith(move.id + "/") } ?: throw CoreError("Stale")
        val expected = fresh.item?.takeIf { it.type == "Audio" } ?: throw CoreError("Stale")
        val playing = fresh.playback?.takeIf { !it.paused } ?: throw CoreError("Unsupported")
        val ids = fresh.queue.map(PlaybackQueueEntry::id)
        val index = fresh.queue.indexOfFirst { it.entryId == entry && it.id.jellyfinItemIdentity() ==
            expected.id.jellyfinItemIdentity() }
        if (index !in ids.indices) throw CoreError("RemoteQueueUnavailable")
        val intent = ++queueIntent
        val tracks = resolveTracks(owner, ids)
        requireIntent(owner, intent)
        requireServerTracks(tracks)
        val start = (playing.ticks ?: 0L).coerceAtLeast(0L) / 10_000L
        val ticket = openSelection(owner, intent, PlaybackQueueState(tracks, keys(tracks.size),
            index, tracks.lastIndex - index), start)
        nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = true)
        if (!awaitHandoffPresentation(owner, ticket.generation, ticket.transportRevision, ticket.positionMs))
            throw CoreError("NativePlayback")
        val source = handoffDevice(owner, move.target)
        if (outgoingHandoff !== move || generation != ticket.generation || source.playingEntryId != entry ||
            source.item?.id?.jellyfinItemIdentity() != expected.id.jellyfinItemIdentity() ||
            source.playback?.paused != false) {
            if (account === owner && generation == ticket.generation &&
                activeTransportRevision == ticket.transportRevision) nativePlayback(owner, "Pause")
            throw CoreError("Stale")
        }
        repos.syncPlay.handoff(owner, move.target, RemotePlaybackCommand.Handoff(move.id, restore = true))
        requireHandoffOwner(owner)
        if (outgoingHandoff === move) outgoingHandoff = null
        remote.adoptVerifiedTransfer(owner, null)
    }

    private suspend fun awaitHandoffPresentation(owner: Session, generation: Long, revision: Long, start: Long): Boolean =
        withTimeoutOrNull(10_000L) {
            fun matches() = account === owner && this@BellCoreClient.generation == generation &&
                activeTransportRevision == revision
            fun ready() = pendingPlayback == null && !isPaused && !renderBuffering && positionMs > start
            mutable.first { !matches() || ready() }
            matches() && ready()
        } == true

    fun listeningSnapshot(): BellListeningState = listeningState.value

    fun observeListeningState(): StateFlow<BellListeningState> = listeningState.asStateFlow()

    fun observeNativePlaybackIntents(): Flow<BellNativePlaybackIntent> =
        flow {
            for (event in nativeInstructions) {
                val waiting = awaitNative[event.id]
                if (event.command == "Revoke") {
                    if (event.identityRevision == identityRevision) emit(event)
                } else if (waiting != null && waiting.identity == identityRevision && waiting.generation == generation) {
                    emit(event)
                }
            }
        }.flowOn(Dispatchers.Main.immediate).buffer(0)

    fun observeNativeVolumeIntents(): Flow<BellNativeVolumeIntent> =
        flow {
            for (event in nativeVolumeInstructions) {
                if (isNativeVolumeIntentCurrent(event.id, event.identityRevision)) emit(event)
            }
        }.flowOn(Dispatchers.Main.immediate).buffer(0)

    fun isNativeVolumeIntentCurrent(id: Long, identityRevision: Long): Boolean =
        !isClosed && account != null && catalogForeground && !remote.claimsLocalAction() &&
            this.identityRevision == identityRevision && nativeVolumeRevision == id

    fun reportNativeVolume(identityRevision: Long, percent: Int) {
        if (isClosed || this.identityRevision != identityRevision || percent !in 0..100) return
        val owner = account ?: return
        if (nativeObservedVolume == percent) return
        nativeObservedVolume = percent
        if (started && pendingPlayback == null && activeTransportRevision > 0L && !remote.claimsLocalAction())
            queue.items.getOrNull(queue.currentIndex)?.let { sendReport(owner, "/Progress", it) }
    }

    fun isNativePlaybackIntentCurrent(id: Long, identityRevision: Long, generation: Long): Boolean {
        val waiting = awaitNative[id] ?: return false
        return !isClosed && identityRevision == this.identityRevision && generation == this.generation &&
            waiting.identity == identityRevision && waiting.generation == generation && !waiting.answer.isCompleted
    }

    /** Swift responds only after the actual prepared/transport command for this ticket. */
    fun acknowledgeNativePlaybackIntent(id: Long, identityRevision: Long, generation: Long, accepted: Boolean) {
        val waiting = awaitNative[id] ?: return
        if (waiting.identity == identityRevision && identityRevision == this.identityRevision &&
            waiting.generation == generation && generation == this.generation
        ) waiting.answer.complete(accepted)
    }

    /** Server-time restart is a distinct capability, not proof of byte-range support. */
    fun canReopenByTime(generation: Long, transportRevision: Long): Boolean {
        val owner = account ?: return false
        val quality = renderQuality ?: return false
        if (isClosed || !renderRemote || generation != this.generation || transportRevision <= 0 ||
            transportRevision != activeTransportRevision || quality.bitrate == null) return false
        val item = queue.items.getOrNull(queue.currentIndex) ?: return false
        return repos.streams.timeSeekUrl(owner, item.id, quality) != null
    }

    /** Latch the exact time base actually expressible by this authenticated server.
     * Subsonic reports whole seconds only; fail a sub-second nonzero seek instead
     * of issuing a start-zero URL and advancing the clock to a fictitious target. */
    private suspend fun resolveStream(owner: Session, item: Item, quality: AudioQuality, start: Long, allowTimeRestart: Boolean = true): ApplePlaybackRequest {
        val position = start.coerceIn(0L, item.durationMs.takeIf { it > 0L } ?: 1_000_000_000_000L)
        val offset = if (allowTimeRestart && position > 0 && quality.bitrate != null) repos.streams.timeSeekUrl(owner, item.id, quality) else null
        if (offset != null) {
            val base = if (owner.protocol == ServerProtocol.Subsonic) (position / 1000) * 1000 else position
            if (base == 0L) throw CoreError("SourceNotSeekable")
            return validatedPlaybackRequest(owner, item.id, quality, offset(base), base)
        }
        // Some Subsonic versions have no offset extension. A nonzero request
        // on such a resource still needs genuine native 206; HTTP 200 fails closed.
        return validatedPlaybackRequest(owner, item.id, quality, repos.streams.stream(owner, item.id, quality))
    }

    private fun validatedPlaybackRequest(owner: Session, itemId: String, quality: AudioQuality,
                                         source: String, origin: Long = 0L): ApplePlaybackRequest = try {
        directApplePlayback(owner, itemId, quality, source, origin)
    } catch (_: IllegalArgumentException) {
        // Preserve the failed transport validation stage across the native bridge.
        // No URL, token, path or exception text crosses it.
        throw CoreError("InvalidPlaybackSource")
    }

    fun reportNativeSeekability(generation: Long, transportRevision: Long, canSeek: Boolean) {
        if (generation == this.generation && transportRevision > 0L && transportRevision == activeTransportRevision)
            renderSeekable = canSeek
    }

    fun reportNativeBuffering(generation: Long, transportRevision: Long, buffering: Boolean, processingLatencyMs: Long) {
        if (generation != this.generation || transportRevision <= 0L || transportRevision != activeTransportRevision)
            return
        renderProcessingLatency = processingLatencyMs.coerceIn(0L, 15_000L)
        if (renderBuffering == buffering) return
        renderBuffering = buffering
        directEndpoint?.audioChanged()
        val edge = ++renderBufferingEpoch
        renderBufferingTask?.cancel()
        val group = listening.state.value.group?.id ?: return
        if (pendingPlayback != null || !buffering && !notifiedGroupBuffering) return
        val owner = account ?: return
        renderBufferingTask = scope.launch {
            if (buffering && renderProcessingLatency > 0) kotlinx.coroutines.delay(renderProcessingLatency)
            if (account !== owner || this@BellCoreClient.generation != generation ||
                activeTransportRevision != transportRevision || renderBufferingEpoch != edge ||
                renderBuffering != buffering || listening.state.value.group?.id != group) return@launch
            // Record the intended server transition before a request can complete
            // ambiguously under cancellation. A later real opposite edge can reconcile it.
            notifiedGroupBuffering = buffering
            try {
                if (buffering) listening.buffering() else listening.ready()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (account === owner && renderBufferingEpoch == edge) publish(BellFailure("ListeningPlayback"))
            }
        }
    }

    private fun resetNativeObservations() {
        nativeOverlap = null
        directRenderStamp = Long.MIN_VALUE
        renderSampleAt = Long.MIN_VALUE
        renderEnded = false
        renderBuffering = false
        renderSeekable = null
        renderRemote = false
        renderQuality = null
        ++renderBufferingEpoch
        renderBufferingTask?.cancel()
        renderBufferingTask = null
        notifiedGroupBuffering = false
        directEndpoint?.audioChanged()
    }

    suspend fun refreshListeningGroups(): Unit = action() {
        requireListeningServer()
        listening.refreshGroups()
    }

    suspend fun createListeningGroup(name: String): Unit = action() {
        val owner = requireListeningServer()
        val title = name.trim()
        require(title.isNotEmpty() && title.length <= 100)
        withListeningTransitionFence(owner) {
            groupRequestSerial.withLock {
                requireCurrent(owner)
                val snapshot = queue
                val tracks = snapshot.items.withIndex().filter { !it.value.isLocalImport() && it.value.type == "Audio" }
                val current = snapshot.items.getOrNull(snapshot.currentIndex)
                if (current != null && (current.isLocalImport() || current.type != "Audio"))
                    throw CoreError("LocalOnly")
                if (tracks.size > 10_000) throw CoreError("InvalidArgument")
                val index = if (tracks.isEmpty()) 0 else if (current == null) 0
                    else tracks.indexOfFirst { it.index == snapshot.currentIndex }
                if (tracks.isNotEmpty() && index !in tracks.indices) throw CoreError("Stale")
                // Use the last accepted native presentation (or zero for a
                // queue without an active occurrence), never the later
                // empty group callback's reset clock.
                val expectedSource = outputSourceFence()
                fun seedPosition() = if (current != null) positionMs.coerceIn(0L,
                    current.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE) else 0L
                var start = seedPosition()
                val ids = tracks.map { it.value.id }
                requireCurrent(owner)
                val beforeNewEpoch = listening.state.value.confirmationEpoch
                val receiptGroupId = listening.createWithReceipt(title) {
                    // Recheck after socket connection/calibration, immediately
                    // before New, and take the latest actual presentation for
                    // exactly the same occurrence and transport revision.
                    requireCurrent(owner)
                    requireOutputSource(expectedSource)
                    if (listening.state.value.active || listening.state.value.busy) throw CoreError("Stale")
                    start = seedPosition()
                }
                requireCurrent(owner)
                // New may be HTTP 204. Wait for the authenticated Joined
                // event, rather than submitting to a missing or stale group.
                val joined = withTimeoutOrNull(10_000L) {
                    listening.state.first {
                        it.group?.name == title && it.connected && it.confirmationEpoch > 0L &&
                            it.confirmationEpoch != beforeNewEpoch &&
                            (receiptGroupId == null || it.group?.id == receiptGroupId)
                    }
                } ?: throw CoreError("ListeningGroupUnavailable")
                requireCurrent(owner)
                val groupId = joined.group?.id ?: throw CoreError("ListeningGroupUnavailable")
                fun ownsCreatedGroup() = account === owner &&
                    listening.state.value.group?.id == groupId && listening.state.value.connected &&
                    listening.state.value.confirmationEpoch == joined.confirmationEpoch
                if (!ownsCreatedGroup()) throw CoreError("Stale")
                if (ids.isNotEmpty()) {
                    listening.request(SyncPlayRequest(SyncPlayAction.SetNewQueue,
                        queueItemIds = ids, index = index, positionMs = start))
                    if (!ownsCreatedGroup()) throw CoreError("Stale")
                }
            }
        }
    }

    suspend fun joinListeningGroup(id: String): Unit = action() {
        val owner = requireListeningServer()
        require(id.matches(Regex("[0-9a-fA-F-]{32,36}")))
        withListeningTransitionFence(owner) { listening.join(id) }
    }

    // Create, unlike Join, need not set ListeningSession.busy while its
    // server request is outstanding. Fence local prepare/consume in both cases.
    private suspend fun withListeningTransitionFence(owner: Session, operation: suspend () -> Unit) =
        withOutputRequest(owner) {
            if (transitionGroupOperationOwner === owner || listening.state.value.active || listening.state.value.busy)
                throw CoreError("TransitionBusy")
            transitionGroupOperationOwner = owner
            try {
                awaitTransitionQuiescence(owner)
                requireCurrent(owner)
                // Android returns its own outgoing handoff before entering a
                // group. Do not merely hide a still-playing remote destination.
                if (outgoingHandoff?.owner === owner && isPaused) performOutputTransfer(owner, null)
                remote.select(owner, null)
                operation()
                requireCurrent(owner)
            } finally {
                if (transitionGroupOperationOwner === owner) {
                    transitionGroupOperationOwner = null
                    if (account === owner) attemptedTransition = null
                }
            }
        }

    suspend fun leaveListeningGroup(expectedIdentity: Long, groupId: String, expectedGroupEpoch: Long): Unit = action() {
        val owner = requireListeningServer()
        groupRequestSerial.withLock {
            requireCurrent(owner)
            if (expectedIdentity != identityRevision || groupId.isBlank() || transitionGroupOperationOwner != null ||
                remote.claimsLocalAction() || !listening.leaveConfirmed(groupId, expectedGroupEpoch)) throw CoreError("Stale")
            requireCurrent(owner)
        }
    }

    suspend fun setListeningQueue(itemIds: List<String>, index: Int, positionMs: Long): Unit = action() {
        val owner = requireListeningServer()
        val tracks = resolveTracks(owner, itemIds)
        requireServerTracks(tracks)
        require(index in tracks.indices)
        routeListening(ListeningCommand.Play(tracks, index, positionMs.coerceAtLeast(0L)))
    }

    /** Select a live server occurrence, never replace the group's playlist with a stale UI snapshot. */
    suspend fun selectListeningEntry(expectedIdentity: Long, groupId: String, entryId: Long, itemId: String): Unit = action() {
        if (expectedIdentity != identityRevision) throw CoreError("Stale")
        val owner = requireListeningServer()
        groupRequestSerial.withLock {
            requireCurrent(owner)
            val state = listening.state.value
            if (expectedIdentity != identityRevision || groupId.isEmpty() || state.group?.id != groupId ||
                !state.connected || !state.hasConfirmedQueue || state.busy || transitionGroupOperationOwner != null ||
                remote.claimsLocalAction()) throw CoreError("ListeningGroupUnavailable")
            val slot = queue.keys.indexOf(entryId)
            if (entryId <= 0 || itemId.isEmpty() || queue.items.getOrNull(slot)?.id != itemId)
                throw CoreError("Stale")
            // The server snapshot may precede local track resolution. Its order can differ; resolve
            // by the original server playlist UUID -> local key map, never by index or media ID alone.
            val occurrence = state.entries.singleOrNull { listeningKeys[it.id] == entryId }
                ?.takeIf { it.id.isNotBlank() && it.itemId == itemId } ?: throw CoreError("Stale")
            listening.request(SyncPlayRequest(SyncPlayAction.SetPlaylistItem, playlistItemId = occurrence.id))
            requireCurrent(owner)
            if (listening.state.value.group?.id != groupId) throw CoreError("Stale")
        }
    }

    suspend fun listeningTransport(command: String, positionMs: Long): Unit =
        action() {
            val intent = when (command) {
                "PlayPause" -> ListeningCommand.Toggle
                "Play" -> ListeningCommand.SetPaused(false)
                "Pause" -> ListeningCommand.SetPaused(true)
                "Next" -> ListeningCommand.Next(automatic = false)
                "Previous" -> ListeningCommand.Previous
                "Seek" -> ListeningCommand.Seek(positionMs.coerceAtLeast(0L))
                "Shuffle" -> ListeningCommand.Shuffle
                "Repeat" -> ListeningCommand.Repeat
                "ClearQueue" -> ListeningCommand.ClearQueue
                else -> throw CoreError("Unsupported")
            }
            routeListening(intent)
        }

    /** Keep system events attached to the confirmed listening group and queue occurrence. */
    suspend fun listeningMediaTransport(expectedIdentity: Long, groupId: String, expectedGroupEpoch: Long,
        itemId: String, entryId: Long, command: String, positionMs: Long): Unit = action() {
        if (expectedIdentity != identityRevision) throw CoreError("Stale")
        val owner = requireListeningServer()
        val intent = when (command) {
            "PlayPause" -> ListeningCommand.Toggle
            "Play" -> ListeningCommand.SetPaused(false)
            "Pause" -> ListeningCommand.SetPaused(true)
            "Next" -> ListeningCommand.Next(automatic = false)
            "Previous" -> ListeningCommand.Previous
            "Seek" -> ListeningCommand.Seek(positionMs.coerceAtLeast(0L))
            else -> throw CoreError("Unsupported")
        }
        routeListening(intent) {
            val state = listening.state.value
            identityRevision == expectedIdentity && account === owner && state.group?.id == groupId &&
                state.confirmationEpoch == expectedGroupEpoch && expectedGroupEpoch > 0L &&
                state.connected && state.hasConfirmedQueue && !state.busy &&
                transitionGroupOperationOwner == null && !remote.claimsLocalAction() &&
                queue.keys.getOrNull(queue.currentIndex) == entryId &&
                queue.items.getOrNull(queue.currentIndex)?.id == itemId
        }
    }

    private fun requireListeningServer(): Session = requireAccount().also {
        if (it.protocol != ServerProtocol.Jellyfin) throw CoreError("Unsupported")
    }

    private suspend fun routeListening(command: ListeningCommand, matchesDemand: () -> Boolean = { true }) {
        val owner = requireListeningServer()
        groupRequestSerial.withLock {
            requireCurrent(owner)
            if (!matchesDemand()) throw CoreError("Stale")
            val state = listening.state.value
            val mapped = ListeningCommandRouter.route(command, ListeningCommandState(
                state.active, state.entries, queue.items, queue.keys, queue.currentIndex, history,
                isPaused, state.shuffle, state.repeatMode != SyncPlayRepeatMode.RepeatNone,
                state.repeatMode == SyncPlayRepeatMode.RepeatOne,
            )) ?: throw CoreError("ListeningGroupUnavailable")
            mapped.request?.let { listening.request(it) }
            requireCurrent(owner)
        }
    }

    private fun listeningAudio(): AudioSnapshot {
        val item = queue.items.getOrNull(queue.currentIndex)
        val now = monotonicMillis()
        val age = if (renderSampleAt == Long.MIN_VALUE) 0L else (now - renderSampleAt).coerceIn(0L, 1_000L)
        val position = (queuePositionMs() + if (!isPaused && pendingPlayback == null && !renderBuffering) age else 0L)
            .coerceAtMost(item?.durationMs?.takeIf { it > 0L } ?: Long.MAX_VALUE)
        return AudioSnapshot(positionMs = position, durationMs = item?.durationMs ?: 0L,
            paused = isPaused || pendingPlayback != null, buffering = renderBuffering, ended = renderEnded,
            processingLatencyMs = renderProcessingLatency)
    }

    private suspend fun applyListeningQueue(entries: List<ListeningEntry>, index: Int, position: Long, changed: Boolean) {
        val owner = requireListeningServer()
        val group = listening.state.value.group?.id ?: return
        awaitTransitionQuiescence(owner)
        if (listening.state.value.group?.id != group) throw CoreError("Stale")
        if (entries.isEmpty() || index !in entries.indices) {
            haltPlayback(owner)
            return
        }
        val intent = ++queueIntent
        val tracks = resolveTracks(owner, entries.map { it.itemId })
        requireIntent(owner, intent)
        if (listening.state.value.group?.id != group) throw CoreError("Stale")
        val ordered = entries.map { listeningKeys.getOrPut(it.id) { ++entrySequence } }
        listeningKeys.keys.retainAll(entries.mapTo(mutableSetOf()) { it.id })
        val target = PlaybackQueueState(tracks, ordered, index, tracks.lastIndex - index)
        val previous = queue.keys.getOrNull(queue.currentIndex)
        if (changed || previous != ordered[index]) {
            val ticket = openSelection(owner, intent, target, position)
            nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = false)
        } else {
            setQueue(target)
            queueChanged()
        }
    }

    private suspend fun applyListeningCommand(command: SyncPlayAction, position: Long?) {
        val owner = requireListeningServer()
        if (!listening.state.value.active) throw CoreError("ListeningGroupUnavailable")
        when (command) {
            SyncPlayAction.Stop -> haltPlayback(owner)
            SyncPlayAction.Pause -> nativePlayback(owner, "Pause")
            SyncPlayAction.Unpause -> if (position == null) nativePlayback(owner, "Resume", shouldPlay = true)
                else reopenForNative(owner, position, shouldPlay = true)
            SyncPlayAction.Seek, SyncPlayAction.Correct -> {
                val target = position ?: throw CoreError("InvalidArgument")
                reopenForNative(owner, target, shouldPlay = command == SyncPlayAction.Correct && !isPaused)
            }
            else -> throw CoreError("Unsupported")
        }
    }

    private suspend fun reopenForNative(owner: Session, target: Long, shouldPlay: Boolean) {
        if (target > 0L && (renderRemote || pendingPlayback?.isRemote == true) && renderSeekable != true &&
            (!shouldPlay || !canReopenByTime(generation, activeTransportRevision))) throw CoreError("SourceNotSeekable")
        val ticket = openSelection(owner, ++queueIntent, queue, target, preferDecoderSeek = !shouldPlay)
        nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay)
    }

    private suspend fun haltPlayback(owner: Session) {
        awaitTransitionQuiescence(owner)
        nativePlayback(owner, "Stop")
        requireCurrent(owner)
        stopPrior()
        ++queueIntent
        generation++
        activeTransportRevision = 0L
        pendingPlayback = null
        positionMs = 0L
        isPaused = true
        renderEnded = true
        incomingHandoff = null
        incomingProbe = null
        retainedLocalMedia = emptySet()
        proposedLocalMedia = null
        setQueue(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
        savePlaybackCheckpoint()
        publish()
    }

    private suspend fun nativePlayback(owner: Session, command: String, positionMs: Long = -1L,
        load: BellPlaybackLoad? = null, shouldPlay: Boolean = false,
    ) {
        requireCurrent(owner)
        // One accepted directive at a time, independently of queue generation. Revocation
        // lets the host stop an already-delivered stale action without touching a newer one.
        for ((staleId, stale) in awaitNative.toMap()) revokeNativeIntent(staleId, stale)
        val id = ++nativeInstructionSequence
        val expected = NativeDemand(identityRevision, generation, CompletableDeferred())
        awaitNative[id] = expected
        var accepted = false
        try {
            val event = BellNativePlaybackIntent(id, identityRevision, generation, command, positionMs, load, shouldPlay)
            if (withTimeoutOrNull(12_000L) { nativeInstructions.send(event); expected.answer.await() } != true)
                throw CoreError("NativePlayback")
            requireCurrent(owner)
            if (generation != expected.generation || awaitNative[id] !== expected) throw CoreError("Stale")
            accepted = true
        } finally {
            if (awaitNative[id] === expected) {
                if (accepted) awaitNative.remove(id) else revokeNativeIntent(id, expected)
            }
        }
    }

    private fun revokeNativeIntent(id: Long, intent: NativeDemand) {
        if (awaitNative.remove(id) !== intent) return
        intent.answer.complete(false)
        if (intent.identity == identityRevision) {
            val signal = BellNativePlaybackIntent(id, intent.identity, intent.generation, "Revoke", -1L, null, false)
            if (nativeInstructions.trySend(signal).isFailure) scope.launch { nativeInstructions.send(signal) }
        }
    }

    private suspend fun receiveRemote(owner: Session, command: RemotePlaybackCommand) {
        requireCurrent(owner)
        if (command is RemotePlaybackCommand.SetVolume) {
            val sequence = ++nativeVolumeRevision
            if (command.percent in 0..100 && isNativeVolumeIntentCurrent(sequence, identityRevision))
                nativeVolumeInstructions.trySend(BellNativeVolumeIntent(sequence, identityRevision, command.percent))
            return
        }
        if (listening.state.value.active || listening.state.value.busy) return
        when (command) {
            is RemotePlaybackCommand.Play -> {
                val intent = ++queueIntent
                val tracks = resolveTracks(owner, command.ids)
                requireIntent(owner, intent)
                if (command.mode == RemoteQueueMode.PlayNow) {
                    if (command.index !in tracks.indices) throw CoreError("InvalidArgument")
                    remote.select(owner, null)
                    val target = PlaybackQueueState(tracks, keys(tracks.size), command.index,
                        tracks.lastIndex - command.index)
                    val ticket = openSelection(owner, intent, target, command.positionMs)
                    nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = true)
                } else {
                    awaitTransitionQuiescence(owner)
                    requireIntent(owner, intent)
                    val candidate = PlaybackQueueEditor.enqueue(queue, tracks, keys(tracks.size),
                        command.mode == RemoteQueueMode.PlayNext)
                    setQueue(candidate)
                    queueChanged()
                }
            }
            is RemotePlaybackCommand.Transport -> when (command.action) {
                RemoteTransport.Stop -> haltPlayback(owner)
                RemoteTransport.Pause -> nativePlayback(owner, "Pause")
                RemoteTransport.Unpause -> nativePlayback(owner, "Resume", shouldPlay = true)
                RemoteTransport.PlayPause -> nativePlayback(owner, if (isPaused) "Resume" else "Pause", shouldPlay = isPaused)
                RemoteTransport.Seek -> reopenForNative(owner, command.positionMs ?: throw CoreError("InvalidArgument"), !isPaused)
                RemoteTransport.NextTrack, RemoteTransport.PreviousTrack -> {
                    val index = if (command.action == RemoteTransport.NextTrack) queue.currentIndex + 1
                        else (queue.currentIndex - 1).coerceAtLeast(0)
                    if (index !in queue.items.indices) return
                    val ticket = openSelection(owner, ++queueIntent, queue.copy(currentIndex = index), 0L)
                    nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = true)
                }
            }
            is RemotePlaybackCommand.JumpToQueueEntry -> {
                val legacy = incomingHandoff?.takeIf { it.owner === owner && it.generation == generation &&
                    it.follow == null }
                val id = (legacy?.let { command.entryId.removePrefix(it.id + "/") } ?: command.entryId)
                    .toLongOrNull() ?: return
                val index = queue.keys.indexOf(id)
                if (index < 0) return
                val ticket = openSelection(owner, ++queueIntent, queue.copy(currentIndex = index), 0L)
                nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = true)
            }
            is RemotePlaybackCommand.FollowHandoff -> receiveFollowTarget(owner, command)
            is RemotePlaybackCommand.Handoff -> receiveHandoff(owner, command)
            is RemotePlaybackCommand.Overlap -> {
                // Validate stock command owner before accessing even the discovery endpoint.
                if (!directAllowed(owner) || !sameRemotePlaybackOwner(owner.user.id, command.controllingUserId) ||
                    !command.body.isWellFormed()) return
                updateDirectOverlap()
                val connection = directEndpoint ?: return
                if (command.body.kind == RemoteOverlapMessage.Kind.Request) {
                    if (directAudio(owner).paused) return
                    remote.ensureOverlapRoster(owner)
                }
                if (!directAllowed(owner) || directEndpoint !== connection) return
                updateDirectOverlap()
                if (directEndpoint === connection) connection.incoming(command)
            }
            is RemotePlaybackCommand.SetVolume, RemotePlaybackCommand.SelectOutput -> Unit
        }
    }

    suspend fun refreshLibrary(): Unit =
        refreshLibraryForIdentity(identityRevision)

    // An older Swift caller cannot refresh/adopt the next account merely because its coroutine starts late.
    suspend fun refreshLibraryForIdentity(identityRevision: Long): Unit =
        action(indicateWork = true) {
            if (identityRevision != this.identityRevision) throw CoreError("Stale")
            val owner = requireAccount()
            catalogSerial.withLock {
                requireCurrent(owner)
                if (identityRevision != this.identityRevision) throw CoreError("Stale")
                val revision = catalogInvalidation
                val result = libraryLoader.load(owner)
                requireCurrent(owner)
                if (identityRevision != this.identityRevision) throw CoreError("Stale")
                accountMayDelete = result.profile.policy.delete
                val oldPins = catalog.pins.map { it.id }.toSet()
                catalog = indexLibrary(result)
                catalogFetched = true
                if (oldPins != catalog.pins.map { it.id }.toSet()) {
                    suppressedPinDownloads.clear()
                    schedulePinMaintenance()
                }
                lastCatalogRefresh = revision
                pendingRecovery?.takeIf { it.owner === owner }?.let {
                    it.catalog = false
                    finishRecovery(it)
                }
                publish()
            }
        }

    private fun receiveFollowTarget(owner: Session, command: RemotePlaybackCommand.FollowHandoff) {
        val signal = command.signal
        if (!nativeHandoffAvailable || owner.protocol != ServerProtocol.Jellyfin ||
            !signal.isWellFormed() || !sameRemotePlaybackOwner(owner.user.id, command.controllingUserId)) return
        val body = signal.body
        when (signal.phase) {
            RemoteFollowSignal.Phase.ProbeAck, RemoteFollowSignal.Phase.SourceAck,
            RemoteFollowSignal.Phase.Ready, RemoteFollowSignal.Phase.Committed -> {
                followController?.takeIf { it.owner === owner && it.body == body }?.let {
                    it.replies.value += signal.phase
                }
                return
            }
            RemoteFollowSignal.Phase.Answer -> {
                followChallenge?.takeIf { it.body == body && it.nonce == signal.challenge }
                    ?.answer?.complete(Unit)
                return
            }
            RemoteFollowSignal.Phase.Commit -> {
                commitFollowSource(owner, body)
                return
            }
            else -> Unit
        }
        // Never block the WS dispatcher waiting on proof; later phases arrive on that dispatcher.
        scope.launch {
            try {
                requireHandoffOwner(owner)
                if (repos.syncPlay.overlapSelfSessionId(owner) != signal.recipient) return@launch
                requireHandoffOwner(owner)
                when (signal.phase) {
                    RemoteFollowSignal.Phase.Probe -> {
                        if (incomingHandoff?.let { it.generation == generation && it.expires > monotonicMillis() } == true)
                            return@launch
                        incomingProbe = HandoffProbe(owner, body, generation, queue.keys.getOrNull(queue.currentIndex),
                            monotonicMillis() + 10_000L)
                        repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.ProbeAck, body))
                    }
                    RemoteFollowSignal.Phase.SourceProbe -> {
                        awaitTransitionQuiescence(owner)
                        val key = queue.keys.getOrNull(queue.currentIndex) ?: return@launch
                        val reservation = FollowSource(owner, body, generation, activeTransportRevision, key,
                            monotonicMillis() + 32_000L)
                        if (body.proof in followedProofs || !currentFollowSource(reservation) ||
                            isPaused || renderBuffering) return@launch
                        sourceFollow = reservation
                        repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.SourceAck, body))
                    }
                    RemoteFollowSignal.Phase.Challenge -> {
                        val input = incomingHandoff
                        val incomingReady = input != null && input.owner === owner && input.follow == body &&
                            ownsPrivateIncomingReceipt(input, allowUnconsumed = false) && positionMs > input.proposedStart
                        val selfReady = readyTakeover?.let {
                            it.owner === owner && it.body == body && it.generation == generation &&
                                it.transport == activeTransportRevision && it.expires >= monotonicMillis() &&
                                it.occurrence == queue.keys.getOrNull(queue.currentIndex)
                        } == true
                        if ((!incomingReady && !selfReady) || pendingPlayback != null || isPaused ||
                            renderBuffering || renderEnded ||
                            queue.items.getOrNull(queue.currentIndex)?.id?.jellyfinItemIdentity() !=
                                body.itemId.jellyfinItemIdentity()) return@launch
                        repos.syncPlay.followHandoff(owner,
                            RemoteFollowSignal(RemoteFollowSignal.Phase.Answer, body, signal.challenge))
                    }
                    else -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { /* Missing receipt must not pause the other source. */ }
        }
    }

    private fun currentFollowSource(reserved: FollowSource): Boolean {
        val proof = incomingHandoff?.takeIf { it.owner === reserved.owner && it.generation == generation &&
            it.follow == null }?.id
        val entry = if (proof == null) reserved.occurrence.toString() else "$proof/${reserved.occurrence}"
        return account === reserved.owner && nativeHandoffAvailable && reserved.generation == generation &&
            activeTransportRevision > 0L && reserved.transport == activeTransportRevision &&
            reserved.expires >= monotonicMillis() && reserved.occurrence == queue.keys.getOrNull(queue.currentIndex) &&
            pendingPlayback == null && !renderEnded && !listening.state.value.active && !listening.state.value.busy &&
            reserved.body.fromEntry == entry && queue.items.getOrNull(queue.currentIndex)?.id?.jellyfinItemIdentity() ==
                reserved.body.itemId.jellyfinItemIdentity()
    }

    private fun commitFollowSource(owner: Session, body: RemoteOutputFollow) {
        val requested = sourceFollow?.takeIf { it.owner === owner && it.body == body } ?: return
        if (followSourceJob?.isActive == true || body.proof in followedProofs) return
        followSourceJob = scope.launch {
            fun matches() = sourceFollow === requested && currentFollowSource(requested)
            try {
                if (!matches() || isPaused || renderBuffering) return@launch
                val targetBefore = handoffDevice(owner, body.to)
                if (!targetBefore.matchesFollow(body) || !matches()) return@launch
                val challenge = FollowChallenge(body, newFollowNonce(), CompletableDeferred())
                followChallenge = challenge
                repos.syncPlay.followHandoff(owner,
                    RemoteFollowSignal(RemoteFollowSignal.Phase.Challenge, body, challenge.nonce))
                if (withTimeoutOrNull(3_500L) { challenge.answer.await(); true } != true || !matches())
                    return@launch
                val target = handoffDevice(owner, body.to)
                awaitTransitionQuiescence(owner)
                if (!target.matchesFollow(body) || target.playingEntryId != targetBefore.playingEntryId ||
                    !matches() || isPaused || renderBuffering) return@launch
                nativePlayback(owner, "Pause")
                val paused = withTimeoutOrNull(1_750L) {
                    mutable.first { !matches() || isPaused }
                    matches() && isPaused
                } == true
                if (!paused) return@launch
                followedProofs += body.proof
                if (followedProofs.size > 24) followedProofs.remove(followedProofs.first())
                remote.followVerifiedTransfer(owner, target)
                if (matches()) repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.Committed, body))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { /* Never pause on a forged/stale or missing response. */ }
            finally {
                if (followChallenge?.body == body) followChallenge = null
                if (sourceFollow === requested) sourceFollow = null
            }
        }
    }

    private fun ownsPrivateIncomingReceipt(input: IncomingHandoff, allowUnconsumed: Boolean): Boolean {
        if (input.owner !== account || incomingHandoff !== input || input.generation != generation ||
            input.occurrence != queue.keys.getOrNull(queue.currentIndex) || input.expires < monotonicMillis())
            return false
        if (input.transportRevision == activeTransportRevision) {
            return if (allowUnconsumed) pendingPlayback?.revision?.let { it == input.transportRevision } != false
                else pendingPlayback == null
        }
        return allowUnconsumed && activeTransportRevision == 0L && pendingPlayback?.let {
            !it.consumed && it.revision == input.transportRevision && it.generation == input.generation
        } == true
    }

    private fun revokePrivatePeerProofOnTransportChange(revision: Long) {
        incomingHandoff?.takeIf { it.follow != null && it.transportRevision != revision }?.let {
            incomingHandoff = null
        }
        readyTakeover?.takeIf { it.transport != revision }?.let { readyTakeover = null }
    }

    private suspend fun receiveHandoff(owner: Session, command: RemotePlaybackCommand.Handoff) {
        if (!nativeHandoffAvailable || owner.protocol != ServerProtocol.Jellyfin ||
            !sameRemotePlaybackOwner(owner.user.id, command.controllingUserId) ||
            command.id.length !in 1..64 || !command.id.all { it.isLetterOrDigit() || it == '-' || it == '_' })
            return
        if (listening.state.value.active || listening.state.value.busy || transferBusy) return
        if (command.restore) {
            val current = incomingHandoff?.takeIf { it.owner === owner && it.id == command.id &&
                it.generation == generation && it.expires >= monotonicMillis() &&
                (it.follow == null || ownsPrivateIncomingReceipt(it, allowUnconsumed = true)) } ?: return
            val previous = current.previous
            if (previous == null || previous.index !in previous.queue.indices) {
                haltPlayback(owner)
            } else {
                val restored = PlaybackQueueState(previous.queue, previous.queueKeys, previous.index,
                    previous.manualQueueCount, previous.stationSeed)
                val ticket = openSelection(owner, ++queueIntent, restored, previous.positionMs)
                shuffleEnabled = previous.shuffle
                repeatEnabled = previous.repeat
                repeatOne = previous.repeatOne
                autoPlayEnabled = previous.autoPlay
                unshuffledKeys = previous.unshuffledKeys
                nativePlayback(owner, "Load", ticket.positionMs, ticket, shouldPlay = !current.initiallyPaused)
            }
            if (incomingHandoff === current) incomingHandoff = null
            return
        }
        if (incomingHandoff?.let { it.generation == generation && it.expires > monotonicMillis() } == true) return
        val play = command.play ?: return
        if (play.index !in play.ids.indices || play.ids.size > 10_000) return
        val follow = command.follow
        if (follow != null) {
            val probe = incomingProbe ?: return
            if (probe.owner !== owner || probe.body != follow || probe.generation != generation ||
                probe.entry != queue.keys.getOrNull(queue.currentIndex) || probe.expires < monotonicMillis() ||
                follow.itemId.jellyfinItemIdentity() != play.ids[play.index].jellyfinItemIdentity()) return
            incomingProbe = null
        }
        val intent = ++queueIntent
        val tracks = resolveTracks(owner, play.ids)
        requireIntent(owner, intent)
        requireHandoffOwner(owner)
        requireServerTracks(tracks)
        val backup = checkpointForPersistence()
        val previousPaused = isPaused
        val load = openSelection(owner, intent, PlaybackQueueState(tracks, keys(tracks.size), play.index,
            tracks.lastIndex - play.index), play.positionMs)
        val occurrence = queue.keys.getOrNull(queue.currentIndex) ?: throw CoreError("Stale")
        val move = IncomingHandoff(owner, command.id, backup, previousPaused, load.generation,
            load.transportRevision, occurrence, follow, load.positionMs,
            if (follow != null) monotonicMillis() + 35_000L else Long.MAX_VALUE)
        incomingHandoff = move
        remote.adoptVerifiedTransfer(owner, null)
        command.options?.let {
            autoPlayEnabled = it.autoPlay
            repeatEnabled = it.repeat
            repeatOne = it.repeat && it.repeatOne
        }
        nativePlayback(owner, "Load", load.positionMs, load, shouldPlay = true)
        if (follow != null) scope.launch {
            try {
                if (awaitHandoffPresentation(owner, load.generation, load.transportRevision, load.positionMs) &&
                    ownsPrivateIncomingReceipt(move, allowUnconsumed = false))
                    repos.syncPlay.followHandoff(owner, RemoteFollowSignal(RemoteFollowSignal.Phase.Ready, follow))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { /* Never fake a Ready event. */ }
        }
    }

    suspend fun search(query: String): List<BellItem>? =
        operation() {
            val owner = requireAccount()
            val term = query.trim()
            if (term.isEmpty()) return@operation emptyList()
            require(term.length <= 256)
            try {
                remember(owner, repos.search.search(owner, term, favorites = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                requireCurrent(owner)
                val cached = items.values.filter {
                    it.name.contains(term, ignoreCase = true) || it.artist.contains(term, ignoreCase = true)
                }
                if (cached.isEmpty()) throw e
                cached.map(Item::bellItem)
            }
        }

    suspend fun tracks(itemId: String): List<BellItem>? =
        operation() {
            val owner = requireAccount()
            val found = item(owner, itemId)
            if (found.type == "Audio") return@operation listOf(found.bellItem())
            val stored = when (found.type) {
                "MusicAlbum" -> items.values.filter { it.type == "Audio" && it.albumId == itemId }
                    .sortedWith(compareBy({ it.discNumber ?: 0 }, { it.number ?: 0 }, { it.name }))
                "MusicArtist", "Artist" -> items.values.filter { song ->
                    song.type == "Audio" && (song.artistItems + song.albumArtists).any { it.id == itemId }
                }
                "MusicGenre", "Genre" -> items.values.filter { it.type == "Audio" && found.name in it.genres }
                else -> emptyList()
            }
            if (stored.isNotEmpty()) return@operation stored.map(Item::bellItem)
            val fetched = when (found.type) {
                "Playlist" -> repos.playlists.playlistTracks(owner, itemId)
                "MusicAlbum" -> repos.catalog.items(owner, type = "Audio", parent = itemId)
                else -> throw CoreError("Unsupported")
            }
            remember(owner, fetched)
        }

    suspend fun setFavorite(itemId: String, favorite: Boolean): Unit =
        action() {
            val owner = requireAccount()
            val found = item(owner, itemId)
            val changed = if (found.isLocalImport()) media.markLocalFavorite(owner, found.id, favorite)
            else {
                repos.userData.favorite(owner, found, favorite)
                found.copy(userData = found.userData.copy(favorite = favorite))
            }
            requireCurrent(owner)
            items[found.id] = changed
            if (found.isLocalImport()) refreshDownloads(owner)
            catalog = catalog.refreshedFavorite(found.id, favorite)
            publish()
        }

    suspend fun createPlaylist(name: String, itemIds: List<String>): String? = operation() {
        val owner = requireAccount()
        val title = name.trim()
        require(title.isNotEmpty() && title.length <= 256)
        val tracks = resolveTracks(owner, itemIds)
        requireServerTracks(tracks)
        val id = repos.playlists.createPlaylist(owner, title, tracks.map { it.id })
        requireCurrent(owner)
        id
    }

    suspend fun addToPlaylist(playlistId: String, itemIds: List<String>): Unit =
        action() {
            val owner = requireAccount()
            val playlist = item(owner, playlistId)
            require(playlist.type == "Playlist")
            val tracks = resolveTracks(owner, itemIds)
            requireServerTracks(tracks)
            if (tracks.isNotEmpty()) repos.playlists.addToPlaylist(owner, playlist.id, tracks.map { it.id })
            requireCurrent(owner)
        }

    suspend fun artwork(itemId: String, width: Int, offlineOnly: Boolean): NSData? =
        operation() {
            val owner = requireAccount()
            val item = if (offlineOnly) items[itemId] ?: throw CoreError("NotFound") else item(owner, itemId)
            val pixels = width.coerceIn(64, 1024)
            val version = item.artworkVersion?.takeIf(String::isNotBlank)
            if (version != null) {
                val cached = optionalLocal { media.readArtwork(owner, item.id, version, pixels) }
                requireCurrent(owner)
                if (cached != null) return@operation cached
            }
            if (offlineOnly || item.isLocalImport()) throw CoreError("NotFound")
            val url = repos.catalog.image(owner, item, pixels)
            if (url.isBlank()) throw CoreError("NotFound")
            val bytes = repos.artwork.load(url).asNSData()
            requireCurrent(owner)
            if (version != null) optionalLocal { media.writeArtwork(owner, item.id, version, pixels, bytes) }
            requireCurrent(owner)
            bytes
        }

    suspend fun artistLogo(itemId: String, width: Int, offlineOnly: Boolean): NSData? =
        operation() {
            val owner = requireAccount()
            val artist = if (offlineOnly) items[itemId] ?: throw CoreError("NotFound") else item(owner, itemId)
            val tag = artist.imageTags["Logo"]?.takeIf(String::isNotBlank) ?: throw CoreError("NotFound")
            val version = "logo:$tag"
            val pixels = width.coerceIn(64, 1024)
            val saved = optionalLocal { media.readArtwork(owner, artist.id, version, pixels) }
            requireCurrent(owner)
            if (saved != null) return@operation saved
            if (offlineOnly || artist.isLocalImport()) throw CoreError("NotFound")
            val url = repos.catalog.image(owner, artist, com.mocharealm.bell.domain.model.ArtworkImageType.Logo, pixels)
                ?.takeIf(String::isNotBlank) ?: throw CoreError("NotFound")
            val bytes = repos.artwork.load(url).asNSData()
            requireCurrent(owner)
            optionalLocal { media.writeArtwork(owner, artist.id, version, pixels, bytes) }
            requireCurrent(owner)
            bytes
        }

    suspend fun artistBackdrop(itemId: String, width: Int, offlineOnly: Boolean): NSData? =
        operation() {
            val owner = requireAccount()
            val artist = if (offlineOnly) items[itemId] ?: throw CoreError("NotFound") else item(owner, itemId)
            val tag = (artist.backdropImageTags.firstOrNull() ?: artist.imageTags["PlexArt"])?.takeIf(String::isNotBlank) ?: throw CoreError("NotFound")
            val version = "backdrop:$tag"
            val pixels = width.coerceIn(64, 1024)
            val saved = optionalLocal { media.readArtwork(owner, artist.id, version, pixels) }
            requireCurrent(owner)
            if (saved != null) return@operation saved
            if (offlineOnly || artist.isLocalImport()) throw CoreError("NotFound")
            val url = repos.catalog.image(owner, artist, com.mocharealm.bell.domain.model.ArtworkImageType.Backdrop, pixels)
                ?.takeIf(String::isNotBlank) ?: throw CoreError("NotFound")
            val bytes = repos.artwork.load(url).asNSData()
            requireCurrent(owner)
            optionalLocal { media.writeArtwork(owner, artist.id, version, pixels, bytes) }
            requireCurrent(owner)
            bytes
        }

    suspend fun lyrics(itemId: String): List<BellLyricLine>? =
        operation() {
            val owner = requireAccount()
            val target = item(owner, itemId)
            val document = lyricsLoader.load(owner, target, allowNetwork = networkConnected && !target.isLocalImport())
            requireCurrent(owner)
            val lines = document.tracks.firstOrNull { it.type.equals("main", ignoreCase = true) }?.lines
                ?: document.tracks.firstOrNull()?.lines ?: document.legacy
            lines.map { line ->
                val start = line.start ?: line.syllables.firstNotNullOfOrNull { it.start }
                val end = line.end ?: line.syllables.lastOrNull()?.end
                BellLyricLine(line.text.ifEmpty { line.syllables.joinToString("") { it.text } },
                    start?.div(10_000L) ?: -1L, end?.div(10_000L) ?: -1L)
            }
        }

    suspend fun lyricsDetails(itemId: String, translationLanguage: String?): BellLyricDocument? = operation() {
        val owner = requireAccount()
        val target = item(owner, itemId)
        val raw = lyricsLoader.load(owner, target, allowNetwork = networkConnected && !target.isLocalImport())
        requireCurrent(owner)
        raw.toBellLyricDocument(target.durationMs, translationLanguage ?: setting("lyrics.translationLanguage"))
    }

    private fun prewarmLyrics() {
        val owner = account ?: return
        if (!catalogForeground || isClosed) return
        val current = queue.items.getOrNull(queue.currentIndex) ?: return
        val next = queue.items.getOrNull(queue.currentIndex + 1)
        val targets = listOfNotNull(current, next)
        val old = warmLyricsKey
        val key = identityRevision to targets.map { it.id }
        if (old == key) return
        warmLyricsKey = key
        warmLyricsJob?.cancel()
        warmLyricsJob = scope.launch {
            lyricsLoader.prewarm(owner, targets) { !isClosed && account === owner && catalogForeground && networkConnected }
        }
    }

    suspend fun storageUsage(): BellStorageUsage? = operation() {
        val owner = requireAccount()
        val summary = media.detailedStorageUsage(owner)
        requireCurrent(owner)
        summary
    }

    suspend fun clearStreamingCache(expectedIdentity: Long): Unit = action() {
        val owner = requireAccount()
        if (identityRevision != expectedIdentity) throw CoreError("Stale")
        mediaAdmission.withLock {
            requireCurrent(owner)
            if (hasStreamCacheLease(owner)) throw CoreError("CurrentEntry")
            media.clearStreamingCache(owner, appleStreamingBudget(preferences))
            requireCurrent(owner)
        }
    }

    private fun hasStreamCacheLease(owner: Session): Boolean {
        val scope = owner.diskOwner()
        fun matches(lease: LocalMediaLease) = lease.streamCache && lease.owner.diskOwner() == scope
        return proposedLocalMedia?.let(::matches) == true || retainedLocalMedia.any(::matches) ||
            transitionLease?.local?.let(::matches) == true || retiringLocalMedia.values.any { it.any(::matches) }
    }

    suspend fun clearArtworkCache(): Unit = action() {
        val owner = requireAccount()
        media.clearArtworkCache(owner)
        requireCurrent(owner)
    }

    suspend fun offlineCatalog(): BellLibrary? = operation() {
        val owner = requireAccount()
        val snapshot = media.offlineLibrary(owner)
        requireCurrent(owner)
        indexCached(snapshot)
    }

    suspend fun pendingDownloads(): List<BellPendingDownload>? =
        operation() {
            val owner = requireAccount()
            val pending = media.pendingDownloads(owner)
            requireCurrent(owner)
            pending
        }

    suspend fun importAudio(url: NSURL, progress: (Long, Long) -> Unit): BellItem? = operation() {
        val owner = requireAccount()
        val imported = accountMediaOperation(owner) {
            media.importAudio(owner, url) { written, total ->
                scope.launch { if (account === owner && !isClosed) progress(written, total) }
            }
        }
        requireCurrent(owner)
        refreshDownloads(owner)
        imported.item.bellItem()
    }

    // Immutable snapshot from this signed-in account only. No network fetch, no URL exports,
    // and no catalog writes. Heavy ranking runs off the main thread.
    suspend fun browseMixes(): List<BellBrowseMix>? =
        operation() {
            val owner = requireAccount()
            if (!networkConnected) return@operation emptyList()
            val seeds = catalog.mixSeeds.mapNotNull { items[it.id] }
            val result = libraryLoader.mixes(owner, seeds)
            requireCurrent(owner)
            result.map { BellBrowseMix(it.seed.bellItem(), remember(owner, it.tracks)) }
        }

    suspend fun browseDiscovery(): BellBrowseDiscovery? =
        operation() {
            val owner = requireAccount()
            val shelves = catalog
            val index = items.toMap()
            val result = withContext(Dispatchers.Default) { projectBrowseDiscovery(shelves, index) }
            requireCurrent(owner)
            result
        }

    suspend fun catalogDetails(itemId: String, offlineOnly: Boolean): BellCatalogDetails? =
        operation() {
            val owner = requireAccount()
            val local = if (offlineOnly) media.offlineLibrary(owner) else null
            requireCurrent(owner)
            val known = local?.let { it.songs + it.albums + it.artists + it.playlists } ?: items.values.toList()
            val selected = if (local != null) known.firstOrNull { it.id == itemId } ?: throw CoreError("NotFound")
                else item(owner, itemId)
            val offline = try {
                val cached = media.tracks(owner, selected.id)
                requireCurrent(owner)
                loadAppleCatalogDetails(owner, selected, known, repos.catalog, repos.playlists, repos.account,
                    offlineOnly = offlineOnly || !networkConnected, cachedTracks = cached)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val tracks = media.tracks(owner, selected.id) ?: throw e
                AppleCatalogDetails(selected, tracks, emptyList(), emptyList(), false, false,
                    artistTracksCached = selected.type in setOf("MusicArtist", "Artist"))
            }
            requireCurrent(owner)
            offline.bridge { remember(owner, it) }
        }

    suspend fun artistSongPage(artistId: String, startIndex: Int, count: Int): BellArtistSongPage? = operation() {
        val owner = requireAccount()
        if (!networkConnected) throw CoreError("Offline")
        if (!owner.supportsArtistSongPages()) throw CoreError("Unsupported")
        require(startIndex in 0..10_000 && count in 1..100)
        val artist = item(owner, artistId)
        if (artist.type !in setOf("MusicArtist", "Artist") || artist.isLocalImport()) throw CoreError("Unsupported")
        val page = repos.catalog.query(owner, "Audio", "SortName", false, count,
            mapOf("ArtistIds" to artist.id, "StartIndex" to startIndex.toString()))
        requireCurrent(owner)
        if (page.size > count || page.any { it.type != "Audio" }) throw CoreError("ArtistPagingChanged")
        // Some servers shorten a page independently of Limit. Only an empty next page proves EOF.
        BellArtistSongPage(remember(owner, page), page.isNotEmpty())
    }

    suspend fun setPinned(itemId: String, pinned: Boolean): Unit =
        action() {
            val owner = requireAccount()
            val selected = item(owner, itemId)
            if (selected.isLocalImport()) throw CoreError("Unsupported")
            catalogSerial.withLock {
                requireCurrent(owner)
                val ids = libraryChoices.pin(owner, selected.id, pinned) { requireCurrent(owner) }
                val missing = ids.filterNot(items::containsKey)
                for (batch in missing.chunked(100)) {
                    val resolved = optionalLocal { repos.catalog.byIds(owner, batch) }.orEmpty()
                    remember(owner, resolved)
                }
                publishPinOrder(owner, ids)
            }
        }

    suspend fun editPinnedItems(order: List<String>, removing: List<String>, expectedOrder: List<String>): Unit = action() {
        val owner = requireAccount()
        catalogSerial.withLock {
            requireCurrent(owner)
            if (catalog.pins.map { it.id }.distinct() != expectedOrder) throw CoreError("PinOrderChanged")
            val ids = libraryChoices.editPins(owner, order, removing.toSet(), expectedOrder) { requireCurrent(owner) }
            publishPinOrder(owner, ids)
        }
    }

    private suspend fun publishPinOrder(owner: Session, ids: List<String>) {
        requireCurrent(owner)
        val pinned = ids.distinct().mapNotNull(items::get)
        val oldPins = catalog.pins.map { it.id }.toSet()
        catalog = catalog.updated(pins = pinned.map(Item::bellItem))
        if (oldPins != pinned.map { it.id }.toSet()) {
            suppressedPinDownloads.clear()
            schedulePinMaintenance()
        }
        publish()
        optionalLocal { media.saveCachedPinOrder(owner, pinned) }
        requireCurrent(owner)
    }

    suspend fun saveLibrarySections(sections: List<String>): Unit =
        action() {
            val owner = requireAccount()
            libraryChoices.saveSections(owner, sections) { requireCurrent(owner) }
            catalog = catalog.updated(librarySections = sections.toList())
            publish()
        }

    suspend fun searchHistory(): List<BellItem>? =
        operation() {
            val owner = requireAccount()
            val ids = repos.preferences.preferences(owner).searchHistoryIds
            requireCurrent(owner)
            for (batch in ids.filterNot(items::containsKey).chunked(100))
                remember(owner, repos.catalog.byIds(owner, batch))
            requireCurrent(owner)
            ids.mapNotNull(items::get).map(Item::bellItem)
        }

    suspend fun updateSearchHistory(itemId: String, remember: Boolean): Unit =
        action() {
            val owner = requireAccount()
            val selected = item(owner, itemId)
            if (selected.isLocalImport()) return@action // Never persist a private local identity to a server.
            librarySettingsSerial.withLock {
                requireCurrent(owner)
                val old = repos.preferences.preferences(owner).searchHistoryIds
                requireCurrent(owner)
                val new = if (remember) (listOf(selected.id) + old.filterNot { it == selected.id }).take(50)
                    else old.filterNot { it == selected.id }
                if (new != old) repos.preferences.savePreferences(owner, LibraryPreferenceKey.SearchHistory, new)
                requireCurrent(owner)
            }
        }

    suspend fun makeStation(seedId: String): List<BellItem>? =
        operation() {
            val owner = requireAccount()
            val seed = item(owner, seedId)
            if (seed.isLocalImport()) throw CoreError("Unsupported")
            val result = repos.catalog.mix(owner, seed.id).filter { it.type == "Audio" }
            if (result.isEmpty()) throw CoreError("EmptyStation")
            remember(owner, result)
        }

    suspend fun suggestLess(itemId: String): Unit = action() {
        val owner = requireAccount()
        val selected = item(owner, itemId)
        if (selected.isLocalImport()) throw CoreError("Unsupported")
        repos.preferences.suggestLess(owner, selected.id)
        requireCurrent(owner)
        catalog = catalog.updated(recommendations = catalog.recommendations.filterNot { it.id == selected.id })
        publish()
    }

    suspend fun renamePlaylist(playlistId: String, name: String): Unit =
        action() {
            val owner = requireAccount()
            val target = item(owner, playlistId)
            val title = name.trim()
            require(target.type == "Playlist" && !target.isLocalImport() && title.length in 1..256)
            if (!repos.playlists.playlistInfo(owner, target.id).canEdit) throw CoreError("Unsupported")
            requireCurrent(owner)
            repos.playlists.renamePlaylist(owner, target, title)
            requireCurrent(owner)
        }

    suspend fun setPlaylistCover(playlistId: String, jpeg: NSData): Unit =
        action() {
            val owner = requireAccount()
            val target = item(owner, playlistId)
            require(target.type == "Playlist" && !target.isLocalImport())
            if (!repos.playlists.playlistInfo(owner, target.id).canEdit) throw CoreError("Unsupported")
            requireCurrent(owner)
            repos.playlists.setPlaylistCover(owner, target.id, jpeg.mediaBytes())
            requireCurrent(owner)
        }

    suspend fun deleteCatalogItem(itemId: String, expectedType: String, identityRevision: Long): Unit = action() {
        if (identityRevision != this.identityRevision) throw CoreError("Stale")
        val owner = requireAccount()
        catalogSerial.withLock {
            requireCurrent(owner)
            if (!networkConnected || identityRevision != this.identityRevision) throw CoreError("Stale")
            if (expectedType !in setOf("Playlist", "MusicAlbum", "Audio")) throw CoreError("Unsupported")
            val selected = item(owner, itemId)
            if (selected.id != itemId || selected.type != expectedType || selected.isLocalImport()) throw CoreError("Unsupported")
            val target = repos.catalog.item(owner, selected.id)
            requireCurrent(owner)
            if (target.id != itemId || target.type != expectedType) throw CoreError("Unsupported")
            val allowed = if (target.type == "MusicAlbum") mayDeleteAppleAlbum(owner, target, repos.account)
                else if (target.type == "Audio") {
                    owner.protocol in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby) &&
                        (target.canDelete ?: repos.account.profile(owner).policy.delete)
                } else {
                    val permissions = if (owner.protocol == ServerProtocol.Subsonic)
                        repos.playlists.playlistInfo(owner, target.id) else null
                    mayDeleteApplePlaylist(owner, target, permissions, repos.account)
                }
            if (!allowed) throw CoreError("DeleteForbidden")
            requireCurrent(owner)
            if (target.type == "Audio") {
                if (listening.state.value.active || remote.claimsLocalAction()) throw CoreError("Unsupported")
                awaitTransitionQuiescence(owner)
                requireCurrent(owner)
                mediaAdmission.withLock {
                    requireCurrent(owner)
                    val diskOwner = owner.diskOwner()
                    fun matches(lease: LocalMediaLease) = lease.itemId == target.id && lease.owner.diskOwner() == diskOwner
                    if (queue.items.getOrNull(queue.currentIndex)?.id == target.id || target.id in activeDownloads ||
                        proposedLocalMedia?.let(::matches) == true || retainedLocalMedia.any(::matches) ||
                        transitionLease?.local?.let(::matches) == true || retiringLocalMedia.values.any { it.any(::matches) })
                        throw CoreError("CurrentEntry")
                    repos.playlists.deleteItem(owner, target.id)
                    requireCurrent(owner)
                    // Remove every unplayed occurrence, without replacing the current
                    // presentation or tampering with a remote group's queue.
                    var next = queue
                    for (index in next.items.indices.reversed()) {
                        if (next.items[index].id == target.id && index != next.currentIndex)
                            next = PlaybackQueueEditor.remove(next, index).state
                    }
                    if (next != queue) {
                        ++queueIntent
                        setQueue(next)
                        queueChanged()
                    }
                }
            } else repos.playlists.deleteItem(owner, target.id)
            requireCurrent(owner)
            items.remove(target.id)
            catalog = catalog.withoutCollection(target.id, target.type == "MusicAlbum")
            publish()
            val savedPins = optionalLocal { libraryChoices.pin(owner, target.id, false) { requireCurrent(owner) } }
            if (savedPins != null) publishPinOrder(owner, savedPins)
            requireCurrent(owner)
        }
    }

    suspend fun openQueue(itemIds: List<String>, index: Int, startPositionMs: Long): BellPlaybackLoad? = operation() {
        require(index in itemIds.indices)
        requireLocalSelection()
        val owner = requireAccount()
        val intent = ++queueIntent
        val tracks = resolveTracks(owner, itemIds)
        val newQueue = PlaybackQueueState(tracks, keys(tracks.size), index, tracks.lastIndex - index)
        openSelection(owner, intent, newQueue, startPositionMs)
    }

    suspend fun selectQueueEntry(entryId: Long): BellPlaybackLoad? =
        operation() {
            requireLocalSelection()
            val index = queue.keys.indexOf(entryId)
            if (index < 0) throw CoreError("NotFound")
            openSelection(requireAccount(), ++queueIntent, queueAt(index), 0L)
        }

    suspend fun resumeSelection(): BellPlaybackLoad? =
        operation() {
            requireLocalSelection()
            // Resume the confirmed occurrence position (or zero for a new unplayed
            // occurrence), never the target of an abandoned or failed seek ticket.
            openSelection(requireAccount(), ++queueIntent, queue, queuePositionMs())
        }

    /**
     * Resolve a fresh private transport lease for the current remote source. Seeking
     * is not a new queue selection: only the native engine's subsequent observation
     * may publish or persist the new position.
     */
    suspend fun seekSelection(positionMs: Long, generation: Long): BellPlaybackLoad? = operation() {
        requireLocalSelection()
        val owner = requireAccount()
        awaitTransitionQuiescence(owner)
        requireCurrent(owner)
        if (generation != this.generation) throw CoreError("Stale")
        val remoteSource = renderRemote || pendingPlayback?.isRemote == true
        if (remoteSource && isPaused && positionMs <= 0L) throw CoreError("SourceNotSeekable")
        if (remoteSource && renderSeekable != true &&
            (isPaused || !canReopenByTime(generation, activeTransportRevision))) throw CoreError("SourceNotSeekable")
        val item = queue.items.getOrNull(queue.currentIndex) ?: throw CoreError("NotFound")
        val entry = queue.keys.getOrNull(queue.currentIndex) ?: throw CoreError("NotFound")
        val intent = ++queueIntent
        fun ownsSeek() = !isClosed && account === owner && generation == this.generation &&
            queueIntent == intent && queue.keys.getOrNull(queue.currentIndex) == entry
        val localLease = (listOfNotNull(proposedLocalMedia) + retainedLocalMedia).firstOrNull { it.owner === owner && it.itemId == item.id }
        val request = if (!remoteSource) {
            // A promoted downloaded or imported successor can have a path-only
            // decoder. Reopen this exact leased local occurrence; never resolve it online.
            mediaAdmission.withLock {
                if (!ownsSeek()) throw CoreError("Stale")
                val lease = localLease ?: throw CoreError("SourceNotSeekable")
                if (lease !in retainedLocalMedia && proposedLocalMedia != lease) throw CoreError("SourceNotSeekable")
                val path = if (lease.streamCache) lease.cachePath else media.localPath(owner, item.id)
                ApplePlaybackRequest("", localPath = path ?: throw CoreError("SourceNotSeekable"), isStreamCache = lease.streamCache)
            }
        } else {
            if (item.isLocalImport()) throw CoreError("LocalOnly")
            val quality = renderQuality ?: throw CoreError("SourceNotSeekable")
            // Paused seeks require a verified decoder PTS: time-restarted 200
            // bodies cannot supply this same-timeline proof while output is parked.
            resolveStream(owner, item, quality, positionMs, allowTimeRestart = !isPaused)
        }
        if (!ownsSeek()) throw CoreError("Stale")
        val target = request.timeOriginMs.takeIf { it > 0L } ?: positionMs.coerceIn(0L, item.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        // Save only the previous confirmed presentation. A paused or failed reopen cannot
        // advance this checkpoint; the matching playback sample owns that decision.
        val confirmed = checkpointForPersistence()
        savePlaybackCheckpoint()
        val sameConfirmedOccurrence = pendingPlayback?.priorPositionBelongsToSelection != false && confirmed != null
        val pending = PendingPlayback(generation, ++transportRevisionSequence,
            sameConfirmedOccurrence, confirmed, isRemote = remoteSource, quality = request.quality,
            pausedSeekTarget = target.takeIf { isPaused && sameConfirmedOccurrence })
        pendingPlayback = pending
        proposedLocalMedia = localLease.takeUnless { remoteSource }
        BellPlaybackLoad(item.bellItem(), target, generation, request, wasPaused = isPaused,
            transportRevision = pending.revision, onConsumed = { consumePlayback(pending) },
            isCurrent = { pendingPlayback === pending && !isClosed && account === owner &&
                generation == this.generation && queue.keys.getOrNull(queue.currentIndex) == entry })
    }

    /** Native local seeks leave the source retained; no network or new source ticket. */
    suspend fun beginLocalSeek(positionMs: Long, generation: Long, transportRevision: Long): BellLocalSeek? = operation() {
        requireLocalSelection()
        val owner = requireAccount()
        awaitTransitionQuiescence(owner)
        requireLocalSelection()
        if (generation != this.generation || transportRevision <= 0L || transportRevision != activeTransportRevision ||
            renderRemote || pendingPlayback != null) throw CoreError("Stale")
        val item = queue.items.getOrNull(queue.currentIndex) ?: throw CoreError("NotFound")
        val occurrence = queue.keys.getOrNull(queue.currentIndex) ?: throw CoreError("NotFound")
        val start = positionMs.coerceIn(0L, item.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        val command = ++queueIntent
        val revision = ++transportRevisionSequence
        val wasPaused = isPaused
        BellLocalSeek(start, generation, revision, transportRevision, wasPaused) {
            if (isClosed || owner !== account || generation != this.generation || queueIntent != command ||
                transportRevision != activeTransportRevision || pendingPlayback != null || isPaused != wasPaused ||
                queue.keys.getOrNull(queue.currentIndex) != occurrence || transitionLease?.consumed == true) {
                false
            } else {
                transitionLease?.let(::discardTransition)
                val confirmed = checkpointForPersistence()
                savePlaybackCheckpoint()
                pendingPlayback = PendingPlayback(generation, revision, true, confirmed, isRemote = false,
                    pausedSeekTarget = start.takeIf { wasPaused && confirmed != null },
                    priorInPlaceTransport = transportRevision).also { it.consumed = true }
                activeTransportRevision = revision
                revokePrivatePeerProofOnTransportChange(revision)
                renderEnded = false
                true
            }
        }
    }

    /** Only when native positively rejected the in-place command and kept the old physical source. */
    fun rejectLocalSeek(generation: Long, transportRevision: Long): Boolean {
        val pending = pendingPlayback ?: return false
        if (pending.generation != generation || generation != this.generation ||
            pending.revision != transportRevision || activeTransportRevision != transportRevision) return false
        val old = pending.priorInPlaceTransport ?: return false
        pendingPlayback = null
        activeTransportRevision = old
        publish()
        return true
    }

    /**
     * Report a C12b same-source paused seek only after exact native media revision,
     * generation, requested target and first measured decoder PTS are correlated.
     * This is a confirmed silent position, not playback start or audible evidence.
     */
    fun acknowledgePausedSeek(generation: Long, transportRevision: Long, requestedPositionMs: Long,
        decodedPositionUs: Long,
    ): Boolean {
        val pending = pendingPlayback ?: return false
        val owner = account ?: return false
        val item = queue.items.getOrNull(queue.currentIndex) ?: return false
        if (isClosed || !isPaused || !pending.consumed || !pending.priorPositionBelongsToSelection ||
            pending.generation != generation || generation != this.generation ||
            pending.revision != transportRevision || transportRevision != activeTransportRevision ||
            pending.pausedSeekTarget != requestedPositionMs || decodedPositionUs < 0L) return false
        val decodedMs = decodedPositionUs / 1_000L
        // Permit flooring at a sub-millisecond boundary, but not a far keyframe snap.
        if (decodedMs < (requestedPositionMs - 1L).coerceAtLeast(0L) ||
            decodedMs - requestedPositionMs > 125L ||
            (item.durationMs > 0L && decodedMs > item.durationMs)) return false
        if (pending.priorInPlaceTransport == null) {
            retainedLocalMedia = proposedLocalMedia?.let(::setOf) ?: emptySet()
            proposedLocalMedia = null
        }
        pendingPlayback = null
        positionMs = decodedMs
        renderSampleAt = Long.MIN_VALUE // no hardware presentation occurred
        renderEnded = false
        if (started) sendReport(owner, "/Progress", item)
        savePlaybackCheckpoint()
        publish()
        return true
    }

    suspend fun next(): BellPlaybackLoad? =
        operation() { advance(automatic = false) }

    /** EOF is a separate host signal so repeat-one never captures an explicit Next. */
    suspend fun advanceAfterTrack(generation: Long): BellPlaybackLoad? = operation<BellPlaybackLoad?>() {
        if (generation != this.generation || !renderEnded || pendingPlayback != null)
            throw CoreError("Stale")
        val owner = requireAccount()
        if (listening.state.value.active) {
            sendGroupEOF(owner)
            return@operation null
        }
        advance(automatic = true)
    }

    private fun currentGroupEOF(): GroupEOFKey? {
        if (!renderEnded || pendingPlayback != null) return null
        val group = listening.state.value.takeIf { it.active } ?: return null
        val groupId = group.group?.id ?: return null
        val entry = group.entries.getOrNull(queue.currentIndex) ?: return null
        if (listeningKeys[entry.id] != queue.keys.getOrNull(queue.currentIndex)) return null
        return GroupEOFKey(groupId, entry.id, generation)
    }

    private fun sendGroupEOF(owner: Session) {
        val key = currentGroupEOF()?.takeUnless { it == reportedGroupEOF } ?: return
        reportedGroupEOF = key
        scope.launch {
            try {
                routeListening(ListeningCommand.Next(automatic = true)) { account === owner && currentGroupEOF() == key }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (account === owner && currentGroupEOF() == key) publish(BellFailure("ListeningPlayback"))
            }
        }
    }

    private suspend fun advance(automatic: Boolean): BellPlaybackLoad {
        requireLocalSelection()
        val owner = requireAccount()
        val intent = ++queueIntent
        nextLocalIndex(automatic)?.let { return openSelection(owner, intent, queueAt(it), 0L) }
        val key = continuationKey(owner) ?: throw CoreError("QueueEnd")
        extendContinuation(owner, key)
        requireIntent(owner, intent)
        requireLocalSelection()
        val index = nextLocalIndex(automatic) ?: throw CoreError("QueueEnd")
        return openSelection(owner, intent, queueAt(index), 0L)
    }

    suspend fun previous(): BellPlaybackLoad? =
        operation() {
            requireLocalSelection()
            val index = when {
                queuePositionMs() > 3_000L -> queue.currentIndex
                queue.currentIndex == 0 && repeatEnabled && !repeatOne -> queue.items.lastIndex
                else -> (queue.currentIndex - 1).coerceAtLeast(0)
            }
            openSelection(requireAccount(), ++queueIntent, queueAt(index), 0L)
        }

    suspend fun toggleShuffle(): Unit = action() {
        val owner = requireAccount()
        if (listening.state.value.active) {
            routeListening(ListeningCommand.Shuffle)
            return@action
        }
        requireLocalSelection()
        awaitTransitionQuiescence(owner)
        requireLocalSelection()
        ++queueIntent
        val enabling = !shuffleEnabled
        val (updated, original) = PlaybackQueueEditor.applyShuffle(queue, enabling, unshuffledKeys)
        shuffleEnabled = enabling
        unshuffledKeys = if (enabling) original else emptyList()
        setQueue(updated)
        queueChanged()
    }

    suspend fun cycleRepeat(): Unit = action() {
        val owner = requireAccount()
        if (listening.state.value.active) {
            routeListening(ListeningCommand.Repeat)
            return@action
        }
        requireLocalSelection()
        awaitTransitionQuiescence(owner)
        requireLocalSelection()
        ++queueIntent
        val (repeat, one) = PlaybackQueueEditor.nextRepeatMode(repeatEnabled, repeatOne)
        repeatEnabled = repeat
        repeatOne = one
        if (repeat && !one && !autoPlayEnabled)
            setQueue(PlaybackQueueEditor.rotateForRepeat(queue))
        queueChanged()
    }

    suspend fun setAutoPlay(enabled: Boolean): Unit = action() {
        val owner = requireAccount()
        requireLocalSelection()
        if (enabled == autoPlayEnabled) return@action
        awaitTransitionQuiescence(owner)
        requireLocalSelection()
        ++queueIntent
        autoPlayEnabled = enabled
        if (!enabled && queue.stationSeed == null) {
            val end = (queue.currentIndex + 1 + queue.manualCount).coerceIn(0, queue.items.size)
            setQueue(queue.copy(items = queue.items.take(end), keys = queue.keys.take(end)))
        }
        if (enabled) attemptedContinuation = null
        queueChanged()
    }

    /** A destructive action belongs to the queue actually shown, not a queue selected while dispatch was suspended. */
    suspend fun clearConfirmedQueue(historyOnly: Boolean, expectedIdentity: Long, expectedRevision: Long,
        expectedGeneration: Long, expectedOccurrence: Long, expectedGroupId: String?, expectedGroupEpoch: Long): Unit = action() {
        val owner = requireAccount()
        fun matches(): Boolean {
            val live = mutable.value
            val group = listening.state.value
            if (isClosed || account !== owner || expectedIdentity != identityRevision || live.identityRevision != expectedIdentity ||
                live.queueRevision != expectedRevision || generation != expectedGeneration ||
                (queue.keys.getOrNull(queue.currentIndex) ?: 0L) != expectedOccurrence ||
                live.queue.entries !== queueEntries || live.queue.history !== historyProjection ||
                group.group?.id != expectedGroupId || group.busy || transitionGroupOperationOwner != null ||
                remote.claimsLocalAction()) return false
            if (expectedGroupId == null) return true
            // A SyncPlay queue message is published before track resolution finishes. Check the actual
            // server occurrence/order too, including repeated media IDs; never clear an unseen new group queue.
            if (group.entries.size != queue.keys.size || group.entries.size != queue.items.size) return false
            val current = group.entries.getOrNull(queue.currentIndex)?.id
            return listening.confirmsQueueOccurrence(expectedGroupId, expectedGroupEpoch, current) && group.entries.indices.all { i ->
                val entry = group.entries[i]
                listeningKeys[entry.id] == queue.keys[i] && entry.itemId == queue.items[i].id
            }
        }
        if (!matches()) throw CoreError("Stale")
        if (historyOnly) {
            setHistory(emptyList()) // group history is still local; never send this command to a server
        } else if (expectedGroupId != null) {
            // Address only occurrences actually shown after the current song. A group member may
            // append while REST is in flight; a ClearPlaylist request would delete those songs too.
            val entries = listening.state.value.entries
            val occurrenceIds = entries.map { it.id }
            if (queue.currentIndex !in entries.indices || occurrenceIds.any { it.isBlank() } ||
                occurrenceIds.toSet().size != occurrenceIds.size) throw CoreError("Stale")
            val upcoming = occurrenceIds.drop(queue.currentIndex + 1)
            if (upcoming.isEmpty()) return@action
            groupRequestSerial.withLock {
                requireCurrent(owner)
                if (!matches() || listening.state.value.entries.map { it.id } != occurrenceIds) throw CoreError("Stale")
                listening.request(SyncPlayRequest(SyncPlayAction.RemoveFromPlaylist, playlistItemIds = upcoming))
                requireCurrent(owner)
            }
            return@action
        } else {
            awaitTransitionQuiescence(owner)
            if (!matches()) throw CoreError("Stale")
            ++queueIntent
            setQueue(PlaybackQueueEditor.clearManual(queue))
        }
        queueChanged()
    }

    suspend fun playHistory(entryId: Long): BellPlaybackLoad? = operation<BellPlaybackLoad?>() {
        val owner = requireAccount()
        if (listening.state.value.active) {
            val saved = history.firstOrNull { it.key == entryId } ?: throw CoreError("NotFound")
            requireServerTracks(listOf(saved.item))
            routeListening(ListeningCommand.PlayHistory(entryId))
            return@operation null
        }
        requireLocalSelection()
        val saved = history.firstOrNull { it.key == entryId } ?: throw CoreError("NotFound")
        val remaining = queue.currentIndex + 1
        val target = queue.copy(items = listOf(saved.item) + queue.items.drop(remaining),
            keys = keys(1) + queue.keys.drop(remaining), currentIndex = 0)
        openSelection(owner, ++queueIntent, target, 0L)
    }

    /** A null successful load means the current native occurrence stays undisturbed. */
    suspend fun createStation(seedId: String): BellPlaybackLoad? = operation<BellPlaybackLoad?>() {
        val owner = requireAccount()
        val intent = ++queueIntent
        val seed = item(owner, seedId)
        if (seed.isLocalImport()) throw CoreError("Unsupported")
        val sessionGeneration = generation
        val activeGroup = listening.state.value.group?.id
        val outgoing = remote.routeIdentity()
        val sameTrack = queue.items.getOrNull(queue.currentIndex)?.id == seed.id
        val mix = repos.catalog.mix(owner, seed.id).asSequence().filter { it.type == "Audio" && !it.isLocalImport() }
            .distinctBy(Item::id).filterNot { it.id == seed.id }.take(100).toList()
        requireIntent(owner, intent)
        if (generation != sessionGeneration || listening.state.value.group?.id != activeGroup ||
            remote.routeIdentity() != outgoing) throw CoreError("Stale")
        if (mix.isEmpty() && seed.type != "Audio") throw CoreError("EmptyStation")
        remember(owner, mix)
        if (activeGroup != null) {
            val tracks = if (seed.type == "Audio") listOf(seed) + mix else mix
            if (sameTrack) {
                if (mix.isNotEmpty()) routeListening(ListeningCommand.Enqueue(mix, next = true))
            } else routeListening(ListeningCommand.Play(tracks, 0, 0L))
            return@operation null
        }
        if (outgoing != null) {
            val tracks = if (seed.type == "Audio") listOf(seed) + mix else mix
            remote.station(owner, outgoing, seed.id, tracks.map(Item::id), mix.map(Item::id))
            return@operation null
        }
        requireLocalSelection()
        awaitTransitionQuiescence(owner)
        requireIntent(owner, intent)
        requireLocalSelection()
        if (sameTrack && queue.currentIndex in queue.items.indices) {
            if (mix.isEmpty()) return@operation null
            val end = queue.currentIndex + 1
            shuffleEnabled = false
            repeatEnabled = false
            repeatOne = false
            unshuffledKeys = emptyList()
            setQueue(queue.copy(items = queue.items.take(end) + mix, keys = queue.keys.take(end) + keys(mix.size),
                manualCount = 0, stationSeed = seed))
            queueChanged()
            return@operation null
        }
        val tracks = if (seed.type == "Audio") listOf(seed) + mix else mix
        openSelection(owner, intent, PlaybackQueueState(tracks, keys(tracks.size), 0, 0, seed), 0L,
            clearsModesWhenPresented = true)
    }

    private fun queueAt(index: Int): PlaybackQueueState {
        val manual = when {
            index == queue.currentIndex -> queue.manualCount
            queue.stationSeed == null && !autoPlayEnabled -> (queue.items.lastIndex - index).coerceAtLeast(0)
            queue.stationSeed != null && index < queue.currentIndex && queue.manualCount == 0 -> 0
            else -> (queue.currentIndex + queue.manualCount - index).coerceIn(0,
                (queue.items.lastIndex - index).coerceAtLeast(0))
        }
        val next = queue.copy(currentIndex = index, manualCount = manual)
        return if (repeatEnabled && !repeatOne && !autoPlayEnabled)
            PlaybackQueueEditor.rotateForRepeat(next) else next
    }

    private fun nextLocalIndex(automatic: Boolean): Int? =
        PlaybackQueueEditor.nextIndex(queue.currentIndex, queue.items.size, repeatEnabled, repeatOne, automatic)

    private fun continuationKey(owner: Session): ContinuationKey? {
        if (account !== owner || isClosed || repeatEnabled || listening.state.value.active ||
            listening.state.value.busy || remote.claimsLocalAction() ||
            (!autoPlayEnabled && queue.stationSeed == null) || queue.items.size - queue.currentIndex > 4)
            return null
        val seed = queue.stationSeed ?: queue.items.getOrNull(queue.currentIndex) ?: return null
        if (seed.isLocalImport()) return null
        return ContinuationKey(identityRevision, queue.keys.getOrNull(queue.currentIndex) ?: return null,
            queue.keys.lastOrNull() ?: return null)
    }

    private fun scheduleContinuation(owner: Session) {
        if (isPaused || pendingPlayback != null || continuationJob?.isActive == true) return
        val key = continuationKey(owner) ?: return
        if (attemptedContinuation == key) return
        continuationJob = scope.launch { extendContinuation(owner, key) }
    }

    private suspend fun extendContinuation(owner: Session, key: ContinuationKey) = continuationSerial.withLock {
        if (key != continuationKey(owner) || key == attemptedContinuation) return@withLock
        val seed = queue.stationSeed ?: queue.items.getOrNull(queue.currentIndex) ?: return@withLock
        val candidates = try {
            repos.catalog.mix(owner, seed.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (key != continuationKey(owner)) return@withLock
        attemptedContinuation = key
        val pending = queue.items.drop(queue.currentIndex).mapTo(mutableSetOf(), Item::id)
        val lastPlayed = queue.items.take(queue.currentIndex).withIndex().associate { it.value.id to it.index }
        val available = candidates.asSequence().filter { it.type == "Audio" && !it.isLocalImport() }
            .distinctBy(Item::id).filterNot { it.id in pending }.toList()
        val added = available.filterNot { it.id in lastPlayed }.ifEmpty {
            available.sortedBy { lastPlayed[it.id] }
        }.take(100)
        if (added.isNotEmpty()) {
            remember(owner, added)
            setQueue(queue.copy(items = queue.items + added, keys = queue.keys + keys(added.size)))
            attemptedContinuation = continuationKey(owner)
            queueChanged()
        }
    }

    suspend fun enqueue(itemIds: List<String>, next: Boolean): Unit =
        action() {
            val owner = requireAccount()
            if (listening.state.value.active) {
                val tracks = resolveTracks(owner, itemIds)
                requireServerTracks(tracks)
                routeListening(ListeningCommand.Enqueue(tracks, next))
                return@action
            }
            requireLocalSelection()
            val intent = ++queueIntent
            val tracks = resolveTracks(owner, itemIds)
            awaitTransitionQuiescence(owner)
            requireIntent(owner, intent)
            requireLocalSelection()
            setQueue(PlaybackQueueEditor.enqueue(queue, tracks, keys(tracks.size), next))
            queueChanged()
        }

    suspend fun moveQueueEntry(entryId: Long, beforeEntryId: Long): Unit =
        action() {
            val owner = requireAccount()
            if (!listening.state.value.active) {
                requireLocalSelection()
                awaitTransitionQuiescence(owner)
                requireLocalSelection()
            }
            val first = queue.currentIndex + 1
            val upcoming = queue.keys.drop(first).toMutableList()
            if (entryId == beforeEntryId) return@action
            if (!upcoming.remove(entryId)) throw CoreError("NotFound")
            val target = if (beforeEntryId == 0L) upcoming.size else upcoming.indexOf(beforeEntryId)
            require(target >= 0)
            if (listening.state.value.active) {
                val destination = queue.keys.getOrNull((first + target).coerceAtMost(queue.keys.lastIndex))
                    ?: throw CoreError("NotFound")
                if (destination != entryId) routeListening(ListeningCommand.MoveQueue(entryId, destination))
                return@action
            }
            ++queueIntent
            upcoming.add(target, entryId)
            setQueue(PlaybackQueueEditor.reorderUpcoming(queue, first, upcoming))
            queueChanged()
        }

    /** The playing entry cannot be removed by a queue-only operation; stop or skip first. */
    suspend fun removeQueueEntry(entryId: Long): Unit = action() {
        val owner = requireAccount()
        if (!listening.state.value.active) {
            requireLocalSelection()
            awaitTransitionQuiescence(owner)
            requireLocalSelection()
        }
        val index = queue.keys.indexOf(entryId)
        if (index < 0) throw CoreError("NotFound")
        if (listening.state.value.active) {
            routeListening(ListeningCommand.Remove(index))
            return@action
        }
        requireLocalSelection()
        ++queueIntent
        if (index == queue.currentIndex) throw CoreError("CurrentEntry")
        setQueue(PlaybackQueueEditor.remove(queue, index).state)
        queueChanged()
    }

    suspend fun downloadItem(itemId: String, progress: (Long, Long) -> Unit): Unit = action {
        if (itemId in activeDownloads) throw CoreError("AlreadyDownloading")
        val owner = account ?: throw CoreError("SignedOut")
        val token = Any()
        val transfer = scope.async(start = CoroutineStart.LAZY) {
            requireCurrent(owner)
            val target = item(owner, itemId)
            require(target.type == "Audio" && !target.isLocalImport())
            downloadOwnedTrack(owner, target, AppleDownloadClaim.Manual) { written, total ->
                scope.launch {
                    if (!isClosed && account === owner && downloadTokens[itemId] === token)
                        progress(written, total)
                }
            }
        }
        activeDownloads[itemId] = transfer
        downloadTokens[itemId] = token
        try {
            transfer.await()
            refreshDownloads(owner)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            // Explicit item cancellation/account switch cancels only the transfer,
            // not this still-live Swift request. Its async result must settle once.
            throw CoreError("DownloadCancelled")
        } finally {
            transfer.cancel()
            if (activeDownloads[itemId] === transfer) activeDownloads.remove(itemId)
            if (downloadTokens[itemId] === token) downloadTokens.remove(itemId)
        }
    }

    fun cancelDownload(itemId: String) {
        downloadTokens.remove(itemId)
        activeDownloads[itemId]?.cancel()
    }

    fun downloadedCollectionIds(expectedIdentity: Long): List<String> {
        val owner = account ?: return emptyList()
        return if (identityRevision == expectedIdentity) media.downloadedCollections(owner).toList() else emptyList()
    }

    suspend fun removeDownload(itemId: String, expectedIdentity: Long): Unit = action() {
        if (identityRevision != expectedIdentity) throw CoreError("Stale")
        val owner = requireAccount()
        val item = media.item(owner, itemId) ?: items[itemId] ?: throw CoreError("NotFound")
        if (item.type !in setOf("Audio", "MusicAlbum", "Playlist")) throw CoreError("Unsupported")
        // A manually removed pin is not immediately downloaded again by an
        // already running reconciliation. A later actual pin policy change
        // releases this suppression.
        pinMaintenanceJob?.cancel()
        downloadClaimSerial.withLock {
            mediaAdmission.withLock {
                requireCurrent(owner)
                if (identityRevision != expectedIdentity) throw CoreError("Stale")
                val candidates = media.removableDownloadIds(owner, item)
                if (itemId in activeDownloads || candidates.any { it in activeDownloads })
                    throw CoreError("AlreadyDownloading")
                val diskOwner = owner.diskOwner()
                fun matches(lease: LocalMediaLease) = lease.itemId in candidates && lease.owner.diskOwner() == diskOwner
                if (proposedLocalMedia?.let(::matches) == true || retainedLocalMedia.any(::matches) ||
                    transitionLease?.local?.let(::matches) == true || retiringLocalMedia.values.any { it.any(::matches) })
                    throw CoreError("CurrentEntry")
                media.removeDownloadChecked(owner, item, candidates)
                suppressedPinDownloads += itemId
                suppressedPinDownloads += candidates
            }
        }
        refreshDownloads(owner)
    }

    private suspend fun downloadOwnedTrack(owner: Session, target: Item, claim: AppleDownloadClaim, progress: (Long, Long) -> Unit): Unit = downloadClaimSerial.withLock {
        requireCurrent(owner)
        if (media.claimExistingDownload(owner, target.id, claim)) {
            requireCurrent(owner)
            progress(1L, 1L)
            return@withLock
        }
        if (!appleDeliveryPolicy(preferences).cellularDownloads && networkMetered != false)
            throw CoreError("UnmeteredNetworkRequired")
        val quality = media.downloadQuality()
        val source = repos.streams.stream(owner, target.id, quality)
        val request = directApplePlayback(owner, target.id, quality, source).forDownload()
        requireCurrent(owner)
        media.downloadFile(owner, target, request, quality, claim, progress)
        requireCurrent(owner)
        // Audio has already committed. Missing/failed optional lyrics must not
        // invalidate the verified file or its pending-transfer state.
        scope.launch {
            try {
                if (account === owner && catalogForeground)
                    lyricsLoader.load(owner, target, allowNetwork = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { }
        }
        Unit
    }

    suspend fun downloadCollection(itemId: String, progress: (Long, Long) -> Unit): Unit = action() {
        val owner = requireAccount()
        accountMediaOperation(owner) {
            val collection = item(owner, itemId)
            val tracks = when (collection.type) {
                "Playlist" -> repos.playlists.playlistTracks(owner, collection.id)
                "MusicAlbum" -> repos.catalog.items(owner, "Audio", parent = collection.id)
                else -> throw CoreError("Unsupported")
            }
            require(tracks.isNotEmpty() && tracks.size <= 10_000)
            requireServerTracks(tracks)
            val unique = tracks.distinctBy { it.id }
            for ((index, track) in unique.withIndex()) {
                requireCurrent(owner)
                downloadOwnedTrack(owner, track, AppleDownloadClaim.Collection(collection.id)) { _, _ -> }
                requireCurrent(owner)
                progress((index + 1).toLong(), unique.size.toLong())
            }
            requireCurrent(owner)
            media.rememberOfflineCollection(owner, collection, tracks)
        }
        refreshDownloads(owner)
    }

    // Reconcile only on real lifecycle/pin-policy events, never as a side effect
    // of a download snapshot. A single account-scoped task owns each pass.
    private fun schedulePinMaintenance() {
        val owner = account ?: return
        val revision = ++pinMaintenanceRevision
        pinMaintenanceJob?.cancel()
        if (!catalogForeground || !networkConnected || appleSettingValue(preferences, "data.downloadPins", null) != "true") return
        pinMaintenanceJob = scope.launch {
            kotlinx.coroutines.delay(500L)
            fun valid() = !isClosed && account === owner && revision == pinMaintenanceRevision &&
                catalogForeground && networkConnected && appleSettingValue(preferences, "data.downloadPins", null) == "true"
            try {
                if (!valid() || !withContext(Dispatchers.IO) { media.canAutoDownloadNow() }) return@launch
                for (pin in catalog.pins.toList()) {
                    if (!valid()) break
                    if (pin.id in suppressedPinDownloads) continue
                    val selected = items[pin.id] ?: continue
                    if (selected.isLocalImport()) continue
                    val tracks = when (selected.type) {
                        "Audio" -> listOf(selected)
                        "Playlist" -> repos.playlists.playlistTracks(owner, selected.id)
                        "MusicAlbum" -> repos.catalog.items(owner, "Audio", parent = selected.id)
                        else -> emptyList()
                    }.distinctBy { it.id }
                    if (!valid()) break
                    if (tracks.isEmpty() || tracks.size > 10_000 || tracks.any { it.isLocalImport() || it.type != "Audio" }) continue
                    var complete = true
                    for (track in tracks) {
                        if (!valid() || track.id in suppressedPinDownloads || track.id in activeDownloads) {
                            complete = false
                            if (!valid()) break
                            continue
                        }
                        if (!withContext(Dispatchers.IO) { media.canAutoDownloadNow() } || !valid()) { complete = false; break }
                        try {
                            downloadOwnedTrack(owner, track, AppleDownloadClaim.Pin(selected.id)) { _, _ -> }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { complete = false }
                    }
                    if (valid() && complete && selected.type != "Audio")
                        media.rememberOfflineCollection(owner, selected, tracks)
                }
                if (account === owner) refreshDownloads(owner)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Auto-download is opportunistic; explicit download remains available. */ }
        }
    }

    private fun scheduleDownloadOptimization() {
        val owner = account ?: return
        if (optimizeJob?.isActive == true || !catalogForeground ||
            appleSettingValue(preferences, "data.optimizeStorage", null) != "true") return
        optimizeJob = scope.launch {
            try {
                if (!withContext(Dispatchers.IO) { media.isStorageLow() }) return@launch
                downloadClaimSerial.withLock {
                    mediaAdmission.withLock optimize@ {
                        requireCurrent(owner)
                        if (appleSettingValue(preferences, "data.optimizeStorage", null) != "true") return@optimize
                        val protected = buildSet {
                            addAll(queue.items.map { it.id })
                            addAll(activeDownloads.keys)
                            addAll(catalog.pins.map { it.id })
                            proposedLocalMedia?.let { add(it.itemId) }
                            addAll(retainedLocalMedia.map { it.itemId })
                            transitionLease?.local?.let { add(it.itemId) }
                            addAll(retiringLocalMedia.values.flatten().map { it.itemId })
                        }
                        media.optimizeDownloads(owner) { protected }
                    }
                }
                if (account === owner) refreshDownloads(owner)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Keep every existing file if storage policy cannot be verified. */ }
        }
    }

    private suspend fun <T> accountMediaOperation(owner: Session, work: suspend () -> T): T {
        requireCurrent(owner)
        val transfer = scope.async(start = CoroutineStart.LAZY) { requireCurrent(owner); work() }
        accountMediaOperations += transfer
        try {
            return transfer.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw CoreError("MediaOperationCancelled")
        } finally {
            transfer.cancel()
            accountMediaOperations -= transfer
        }
    }

    /** Release former account file leases only once its actual native source is destroyed. */
    fun releaseRetiredNativeMedia(identityRevision: Long) {
        if (identityRevision < this.identityRevision) retiringLocalMedia.remove(identityRevision)
    }

    /** A terminal failure may release file leases only after the host stops the matching source. */
    fun releaseFailedNativeMedia(generation: Long, transportRevision: Long) {
        if (generation != this.generation || transportRevision <= 0L || transportRevision != activeTransportRevision)
            return
        if (transitionLease?.consumed == true) return
        transitionLease?.let(::discardTransition)
        proposedLocalMedia = null
        retainedLocalMedia = emptySet()
        activeTransportRevision = 0L
        resetNativeObservations()
    }

    fun settingDefinitions(): List<BellSettingDefinition> = appleSettingDefinitions().filterNot {
        it.key == "data.downloadPins"
    }

    fun setting(key: String): String? = appleSettingValue(preferences, key, account)

    suspend fun setSetting(key: String, value: String): Unit =
        setSettingAtIdentity(key, value, snapshot().identityRevision)

    suspend fun setSettingAtIdentity(key: String, value: String, expectedIdentityRevision: Long): Unit = action() {
        val definition = settingDefinitions().firstOrNull { it.key == key } ?: throw CoreError("UnsupportedSetting")
        // Device-wide preferences continue to be editable across local session changes.
        // Account-scoped keys are bound to the identity captured at the UI command, not at coroutine startup.
        if (definition.accountScoped && identityRevision != expectedIdentityRevision) throw CoreError("Stale")
        val owner = account
        // A local decoder's pending path lease must outlive explicit cache
        // invalidation. Apply the preference and purge under the admission gate.
        if (owner != null && key == "data.streamingCache") {
            mediaAdmission.withLock {
                requireCurrent(owner)
                if (hasStreamCacheLease(owner)) throw CoreError("CurrentEntry")
                writeAppleSetting(preferences, key, value, owner)
                media.setStreamingCacheLimit(owner, appleStreamingBudget(preferences))
                requireCurrent(owner)
            }
            return@action
        }
        writeAppleSetting(preferences, key, value, owner)
        if (key == "data.downloadPins") {
            suppressedPinDownloads.clear()
            schedulePinMaintenance()
        }
        if (key == "data.optimizeStorage") {
            if (value == "true") scheduleDownloadOptimization() else optimizeJob?.cancel()
        }
        media.setAudioDelivery(appleDeliveryPolicy(preferences))
        if (owner != null && key == "data.artworkCache") {
            mediaAdmission.withLock {
                requireCurrent(owner)
                media.setCacheLimits(owner, appleArtworkBudget(preferences), appleStreamingBudget(preferences))
                requireCurrent(owner)
            }
        }
    }


    fun transitionConfiguration(): BellTransitionConfiguration {
        val values = preferences.values.value
        val mode = when (values.songTransition() ?: SongTransition.Off) {
            SongTransition.Off -> BellTransitionMode.Gapless
            SongTransition.Crossfade -> BellTransitionMode.Crossfade
            SongTransition.AutoMix -> BellTransitionMode.AutoMix
        }
        return BellTransitionConfiguration(mode, values.crossfadeSeconds(), nativeTransitionsAvailable)
    }

    /** The Swift host reports support only after its prepared/withdraw/presented lane is live. */
    fun setNativeTransitionsAvailable(available: Boolean) {
        if (nativeTransitionsAvailable == available) return
        nativeTransitionsAvailable = available
        attemptedTransition = null
        if (!available) account?.let { owner ->
            scope.launch {
                try { awaitTransitionQuiescence(owner) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (account === owner) publish(BellFailure("TransitionBusy")) }
            }
        }
        publish()
    }

    suspend fun setTransitionMode(mode: BellTransitionMode, crossfadeSeconds: Int): Unit = action() {
        if (!nativeTransitionsAvailable) throw CoreError("Unsupported")
        require(crossfadeSeconds in CROSSFADE_SECONDS_RANGE)
        val owner = requireAccount()
        awaitTransitionQuiescence(owner)
        val selected = when (mode) {
            BellTransitionMode.Gapless -> SongTransition.Off
            BellTransitionMode.Crossfade -> SongTransition.Crossfade
            BellTransitionMode.AutoMix -> SongTransition.AutoMix
        }
        preferences.set(SONG_TRANSITION, selected.preference)
        preferences.set(CROSSFADE_SECONDS, crossfadeSeconds.toString())
        if (selected != SongTransition.Off) preferences.set(LAST_SONG_TRANSITION_STYLE, selected.preference)
        attemptedTransition = null
        publish()
    }

    fun observeTransitionWithdrawals(): Flow<BellTransitionWithdrawal> =
        flow {
            for (event in transitionWithdrawals) {
                if (matchesTransition(event.id, event.generation, event.transportRevision)?.withdrawing == true)
                    emit(event)
            }
        }.flowOn(Dispatchers.Main.immediate).buffer(0)

    /** Returns successful null outside the preparation window or if that lease was already consumed. */
    suspend fun reserveUpcomingTransition(): BellPreparedTransition? =
        operation<BellPreparedTransition?>() {
            val owner = account ?: return@operation null
            transitionPlanner.withLock {
                val key = transitionKey(owner) ?: return@withLock null
                transitionLease?.let {
                    if (it.key == key && !it.withdrawing && !it.consumed) return@withLock it.ticket
                    return@withLock null
                }
                if (attemptedTransition == key) return@withLock null
                attemptedTransition = key
                val current = queue.items.getOrNull(queue.currentIndex) ?: return@withLock null
                val incoming = queue.items.getOrNull(queue.keys.indexOf(key.incoming)) ?: return@withLock null
                val hints = computeTransitionHints(owner, key.style, current, incoming, key.outgoing == key.incoming)
                if (key != transitionKey(owner)) return@withLock null
                val effective = when {
                    key.style == SongTransition.Off -> BellTransitionMode.Gapless
                    hints != null -> BellTransitionMode.AutoMix
                    else -> BellTransitionMode.Crossfade
                }
                val fadeMs = key.style.durationMs(key.crossfadeSeconds)
                mediaAdmission.withLock admission@ {
                    if (key != transitionKey(owner)) return@admission
                    media.localPath(owner, incoming.id)?.let { path ->
                        if (key != transitionKey(owner)) return@admission
                        return@operation mintTransition(owner, key, incoming, ApplePlaybackRequest("", localPath = path),
                            effective, fadeMs, hints)
                    }
                }
                if (incoming.isLocalImport()) return@withLock null
                val quality = media.streamingQuality()
                mediaAdmission.withLock admission@ {
                    if (key != transitionKey(owner)) return@admission
                    media.cachedPath(owner, incoming.id, quality)?.let { path ->
                        if (key != transitionKey(owner)) return@admission
                        return@operation mintTransition(owner, key, incoming, ApplePlaybackRequest("", localPath = path, isStreamCache = true),
                            effective, fadeMs, hints)
                    }
                }
                val request = directApplePlayback(owner, incoming.id, quality, serverApi.stream(owner, incoming.id, quality))
                if (key != transitionKey(owner)) return@withLock null
                mintTransition(owner, key, incoming, request, effective, fadeMs, hints)
            }
        }

    private fun transitionKey(owner: Session): TransitionPlanKey? {
        if (isClosed || !nativeTransitionsAvailable || account !== owner || pendingPlayback != null ||
            transitionGroupOperationOwner === owner || isPaused || renderBuffering || renderEnded ||
            listening.state.value.active || listening.state.value.busy ||
            transferBusy || sourceFollow?.let { it.expires >= monotonicMillis() } == true ||
            remote.claimsLocalAction() || activeTransportRevision <= 0L)
            return null
        val current = queue.items.getOrNull(queue.currentIndex) ?: return null
        val from = queue.keys.getOrNull(queue.currentIndex) ?: return null
        val to = queue.keys.getOrNull(nextLocalIndex(automatic = true) ?: return null) ?: return null
        val settings = preferences.values.value
        val style = settings.songTransition() ?: SongTransition.Off
        val seconds = settings.crossfadeSeconds()
        if (from == to && style != SongTransition.AutoMix) return null
        val duration = current.durationMs.takeIf { it > 0L } ?: return null
        val maxLead = duration - duration / 5
        val lead = if (style == SongTransition.AutoMix) minOf(maxOf(90_000L, duration / 2), maxLead)
            else minOf(maxOf(12_000L, style.durationMs(seconds).toLong() + 8_000L), maxLead)
        if (duration - positionMs > lead) return null
        return TransitionPlanKey(identityRevision, generation, activeTransportRevision, from, to, style, seconds)
    }

    private suspend fun computeTransitionHints(owner: Session, style: SongTransition, outgoing: Item,
        incoming: Item, singleRepeat: Boolean,
    ): AutoMixHints? {
        if (style != SongTransition.AutoMix) return null
        fun fallback() = if (singleRepeat) AutoMixHints.forSingleRepeat(null, incoming.durationMs) else null
        suspend fun analysis(item: Item) = if (item.isLocalImport()) null else try {
            serverApi.trackAnalysis(owner, item.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return withTimeoutOrNull(2_500L) {
            coroutineScope {
                if (singleRepeat) {
                    val one = analysis(incoming)
                    withContext(Dispatchers.Default) { AutoMixHints.forSingleRepeat(one, incoming.durationMs) }
                } else {
                    val a = async { analysis(outgoing) }
                    val b = async { analysis(incoming) }
                    val first = a.await()
                    val second = b.await()
                    withContext(Dispatchers.Default) {
                        AutoMixHints.select(first, second, outgoing.durationMs, incoming.durationMs)
                    }
                }
            }
        } ?: fallback()
    }

    private fun mintTransition(owner: Session, key: TransitionPlanKey, incoming: Item, request: ApplePlaybackRequest,
        mode: BellTransitionMode, fadeMs: Int, hints: AutoMixHints?,
    ): BellPreparedTransition {
        val local = request.localPath?.let { LocalMediaLease(owner, incoming.id, request.isStreamCache, it.takeIf { request.isStreamCache }) }
        val lease = TransitionLease(key, ++transitionSequence, incoming, local, request.quality)
        attemptedTransition = key
        transitionLease = lease
        return BellPreparedTransition(lease.id, key.generation, key.transportRevision, key.incoming,
            incoming.bellItem(), mode, fadeMs, hints?.wire(), local == null && (hints?.incoming?.cueMs ?: 0) > 0,
            request) {
                if (transitionLease !== lease || lease.withdrawing || key != transitionKey(owner)) {
                    if (transitionLease === lease) {
                        attemptedTransition = null
                        discardTransition(lease)
                    }
                    false
                } else {
                    lease.consumed = true
                    true
                }
            }.also { lease.ticket = it }
    }

    private fun matchesTransition(id: Long, generation: Long, revision: Long): TransitionLease? =
        transitionLease?.takeIf { it.id == id && it.key.identity == identityRevision &&
            it.key.generation == generation && generation == this.generation &&
            it.key.transportRevision == revision && revision == activeTransportRevision }

    /** Legal only after native rejected setup or proved withdrawal, never because its ID was unobserved. */
    fun discardPreparedTransition(id: Long, generation: Long, transportRevision: Long) {
        val lease = matchesTransition(id, generation, transportRevision) ?: return
        discardTransition(lease)
    }

    private fun discardTransition(lease: TransitionLease) {
        if (transitionLease !== lease) return
        transitionLease = null
        directEndpoint?.audioChanged()
        lease.ticket?.revoke()
        lease.quiesced.complete(Unit)
    }

    private suspend fun awaitTransitionQuiescence(owner: Session) {
        requireCurrent(owner)
        val lease = transitionLease ?: return
        if (!lease.consumed) {
            discardTransition(lease)
            return
        }
        if (!lease.withdrawing) {
            lease.withdrawing = true
            directEndpoint?.audioChanged()
            val event = BellTransitionWithdrawal(lease.id, lease.key.generation, lease.key.transportRevision)
            if (transitionWithdrawals.trySend(event).isFailure)
                scope.launch { transitionWithdrawals.send(event) }
        }
        if (withTimeoutOrNull(4_500L) { lease.quiesced.await(); true } != true)
            throw CoreError("TransitionBusy")
        requireCurrent(owner)
    }

    /** Only the first rendered sample of the actual graph promotion may move the logical queue. */
    fun confirmPreparedTransition(id: Long, generation: Long, transportRevision: Long,
        positionMs: Long,
    ): BellPromotedTransition? {
        val lease = matchesTransition(id, generation, transportRevision) ?: return null
        if (!lease.consumed || positionMs < 0L || queue.keys.getOrNull(queue.currentIndex) != lease.key.outgoing)
            return null
        val next = queue.keys.indexOf(lease.key.incoming)
        if (queue.items.getOrNull(next)?.id != lease.item.id) return null
        stopPrior()
        ++queueIntent
        setQueue(queueAt(next))
        val newGeneration = ++this.generation
        carryIncomingHandoff(newGeneration, preservesOccurrences = true)
        val newTransport = ++transportRevisionSequence
        activeTransportRevision = newTransport
        revokePrivatePeerProofOnTransportChange(newTransport)
        retainedLocalMedia = lease.local?.let(::setOf) ?: emptySet()
        proposedLocalMedia = null
        resetNativeObservations()
        renderRemote = lease.local == null
        renderQuality = lease.quality
        transitionLease = null
        lease.ticket?.revoke()
        try {
            reportObservedPlayback(newGeneration, positionMs, paused = false, ended = false)
            savePlaybackCheckpoint()
        } finally {
            lease.quiesced.complete(Unit)
        }
        return BellPromotedTransition(newGeneration, newTransport, lease.key.incoming)
    }

    private suspend fun <T> optionalLocal(load: suspend () -> T): T? = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun requireServerTracks(tracks: List<Item>) {
        if (tracks.any { it.isLocalImport() }) throw CoreError("LocalOnly")
    }

    /** Legacy actual-sample port. New hosts must also fence the native source revision below. */
    fun reportPlayback(generation: Long, positionMs: Long, paused: Boolean, ended: Boolean) =
        reportObservedPlayback(generation, positionMs, paused, ended)

    fun reportNativePlayback(generation: Long, transportRevision: Long, positionMs: Long,
        paused: Boolean, ended: Boolean,
    ) {
        if (transportRevision <= 0L || transportRevision != activeTransportRevision) return
        if (pendingPlayback?.revision?.let { it != transportRevision } == true) return
        reportObservedPlayback(generation, positionMs, paused, ended)
    }

    private fun consumePlayback(pending: PendingPlayback) {
        if (pendingPlayback !== pending) return
        pending.consumed = true
        proposedLocalMedia?.let { retainedLocalMedia += it }
        resetNativeObservations()
        renderRemote = pending.isRemote
        renderQuality = pending.quality
        activeTransportRevision = pending.revision
        revokePrivatePeerProofOnTransportChange(pending.revision)
    }

    private fun reportObservedPlayback(generation: Long, positionMs: Long, paused: Boolean, ended: Boolean) {
        val owner = account ?: return
        val item = queue.items.getOrNull(queue.currentIndex) ?: return
        if (isClosed || generation != this.generation || positionMs < 0L) return
        val pending = pendingPlayback
        if (pending != null) {
            // Neither C's acceptance of an asynchronous load nor a parked position proves
            // that a decoder has played it. Do not trust a failure, idle or synthetic pause.
            if (pending.generation != generation || !pending.consumed || paused || ended) return
            if (pending.priorInPlaceTransport == null) {
                retainedLocalMedia = proposedLocalMedia?.let(::setOf) ?: emptySet()
                proposedLocalMedia = null
            }
            pendingPlayback = null
        }
        val newlyPresented = pending != null
        if (!paused && !ended) {
            val key = queue.keys.getOrNull(queue.currentIndex) ?: return
            val prior = lastAudibleOccurrence
            if (prior != null && prior.first != key)
                setHistory((history + PlaybackHistoryEntry(++entrySequence, prior.second)).takeLast(200))
            lastAudibleOccurrence = key to item
            if (pending?.clearsModesWhenPresented == true) {
                shuffleEnabled = false
                repeatEnabled = false
                repeatOne = false
                unshuffledKeys = emptyList()
            }
        }
        val oldPaused = isPaused
        val oldPosition = this.positionMs
        val isNewlyAudible = !started && !paused && !ended
        this.positionMs = if (item.durationMs > 0) positionMs.coerceIn(0L, item.durationMs)
            else positionMs.coerceAtLeast(0L)
        isPaused = paused || ended
        val now = monotonicMillis()
        renderSampleAt = now
        if (renderEnded && !paused && !ended) reportedGroupEOF = null
        renderEnded = ended
        if (isNewlyAudible) {
            started = true
            scope.launch {
                if (account === owner) optionalLocal { media.recordDownloadedPlayback(owner, item.id) }
            }
            sendReport(owner, "", item)
            lastReportAt = now
        } else if (started && ended) {
            stopPrior()
        } else if (started && (newlyPresented || oldPaused != isPaused ||
                // Send the first real advancement over the accepted handoff
                // point immediately instead of waiting for the 10s heartbeat.
                (!isPaused && incomingHandoff?.let { receipt ->
                    receipt.owner === owner && receipt.generation == generation &&
                        receipt.transportRevision == activeTransportRevision &&
                        queue.keys.getOrNull(queue.currentIndex) == receipt.occurrence &&
                        oldPosition <= receipt.proposedStart && this.positionMs > receipt.proposedStart
                } == true) ||
                (!isPaused && this.positionMs != oldPosition && now - lastReportAt >= 10_000L))) {
            sendReport(owner, "/Progress", item)
            lastReportAt = now
        }
        if (newlyPresented || isNewlyAudible || oldPaused != isPaused || ended) directEndpoint?.audioChanged()
        if (newlyPresented || oldPaused != isPaused || ended ||
            (!isPaused && this.positionMs != oldPosition && now - lastCheckpointAt >= 15_000L)
        ) savePlaybackCheckpoint()
        if (newlyPresented || oldPaused != isPaused || cachedPublishedPosition() != this.positionMs / 1000L)
            publish()
        if (ended && listening.state.value.active) sendGroupEOF(owner)
        if (!isPaused && !renderBuffering) scheduleContinuation(owner)
    }

    fun savePlaybackCheckpoint() {
        val owner = account ?: return
        val value = checkpointForPersistence() ?: return
        if (value == lastCheckpoint) return
        lastCheckpoint = value
        lastCheckpointAt = monotonicMillis()
        val captured = value.copy(capturedAt = ++checkpointSequence)
        scope.launch {
            try {
                media.writeCheckpoint(owner, captured)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (account === owner && lastCheckpoint == value) lastCheckpoint = null
            }
        }
    }

    private fun checkpointForPersistence(): PlaybackCheckpoint? {
        val pending = pendingPlayback
        if (pending == null) {
            if (queue.currentIndex !in queue.items.indices && lastCheckpoint == null) return null
            return PlaybackCheckpoint(queue.items, queue.currentIndex, positionMs, shuffle = shuffleEnabled,
                repeat = repeatEnabled, repeatOne = repeatOne, queueKeys = queue.keys, history = history,
                manualQueueCount = queue.manualCount, stationSeed = queue.stationSeed, autoPlay = autoPlayEnabled,
                unshuffledKeys = unshuffledKeys.filter { it in queue.keys })
        }
        // While a transport is provisional, persist only topology edits compatible with
        // the earlier confirmed occurrence. An unrelated proposed queue cannot replace it.
        val base = pending.previousConfirmedCheckpoint ?: return null
        val confirmedKey = base.queueKeys.getOrNull(base.index) ?: return base
        val confirmedItem = base.queue.getOrNull(base.index) ?: return base
        val preservedIndex = queue.keys.indexOf(confirmedKey)
        if (queue.items.getOrNull(preservedIndex)?.id != confirmedItem.id) return base.copy(history = history)
        return base.copy(queue = queue.items, queueKeys = queue.keys, index = preservedIndex, history = history,
            shuffle = shuffleEnabled, repeat = repeatEnabled, repeatOne = repeatOne,
            stationSeed = queue.stationSeed, autoPlay = autoPlayEnabled, unshuffledKeys = unshuffledKeys.filter { it in queue.keys },
            manualQueueCount = (queue.manualCount + queue.currentIndex - preservedIndex)
                .coerceIn(0, queue.items.lastIndex - preservedIndex))
    }

    fun close() {
        stopDirectOverlap()
        isClosed = true
        activeTransportRevision = 0L
        activeDownloads.values.forEach(Job::cancel)
        transitionLease?.let(::discardTransition)
        transitionWithdrawals.close()
        nativeInstructions.close()
        nativeVolumeInstructions.close()
        scope.cancel()
        media.close()
        httpClient.close()
    }

    private fun cachedPublishedPosition() = mutable.value.queue.positionMs / 1000L

    private fun queuePositionMs() = if (pendingPlayback?.priorPositionBelongsToSelection == false) 0L else positionMs

    private suspend fun repository(): PersistentActiveSessionRepository =
        accounts ?: try {
            withContext(Dispatchers.IO) { PersistentActiveSessionRepository(store) }.also { accounts = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw CoreError("Storage")
        }

    private fun requireAccount() = account ?: throw CoreError("SignedOut")

    private fun requireLocalSelection() {
        if (listening.state.value.active || listening.state.value.busy) throw CoreError("UseListeningTarget")
        if (remote.claimsLocalAction()) throw CoreError("UseRemoteTarget")
    }

    private fun requireCurrent(session: Session) {
        if (isClosed || account !== session) throw CoreError("Stale")
    }

    private fun requireIntent(owner: Session, intent: Long) {
        requireCurrent(owner)
        if (queueIntent != intent) throw CoreError("Stale")
    }

    private fun Session.choice(id: String, isCurrent: Boolean) =
        BellAccountChoice(id, serverName, server, user.name, protocol.name, isCurrent, addresses)

    private suspend fun changeConnectionSettings(owner: Session, original: Session, value: Session): Session =
        accountSerial.withLock {
            requireCurrent(owner)
            val repository = repository()
            if (repository.current.value !== original) throw CoreError("Stale")
            if (value != original) {
                currentCoroutineContext().ensureActive()
                if (value.server != original.server || value.token != original.token) {
                    commitIdentity(repository, value)
                } else {
                    // Edit alternate-address metadata without disturbing the live audio lease.
                    withContext(NonCancellable) {
                        try {
                            withContext(Dispatchers.IO) { repository.setCurrent(value) }
                        } catch (_: Exception) {
                            throw CoreError("Storage")
                        }
                        savedChooser = emptyMap()
                        publish()
                    }
                }
            }
            checkNotNull(account)
        }

    private suspend fun commitIdentity(repository: PersistentActiveSessionRepository, replacement: Session?) {
        currentCoroutineContext().ensureActive()
        // Once the short durable credential commit starts, returning from IO cannot skip
        // revoking the old playback lease and publishing the matching main-actor identity.
        withContext(NonCancellable) {
            try {
                withContext(Dispatchers.IO) { repository.setCurrent(replacement) }
            } catch (_: Exception) {
                throw CoreError("Storage")
            }
            savePlaybackCheckpoint()
            stopPrior()
            activateIdentity(repository.current.value)
        }
    }

    private fun activateIdentity(owner: Session?) {
        stopDirectOverlap()
        ++queueIntent
        generation++
        resetNativeObservations()
        activeTransportRevision = 0L
        pendingPlayback = null
        val prepared = transitionLease
        val leased = retainedLocalMedia + listOfNotNull(prepared?.takeIf { it.consumed }?.local)
        if (leased.isNotEmpty()) retiringLocalMedia[identityRevision] = leased
        identityRevision++
        nativeVolumeRevision++
        nativeObservedVolume = null
        account = owner
        accountMayDelete = false
        resolvedAccountServerName = owner?.serverName.orEmpty().trim()
        serverNameAttemptAt = Long.MIN_VALUE
        if (owner != null) scope.launch {
            if (account === owner && networkConnected) {
                try { resolveDisplayServerName(owner, refresh = true) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Existing authenticated metadata remains visible. */ }
            }
        }
        outgoingHandoff = null
        incomingHandoff = null
        incomingProbe = null
        sourceFollow = null
        followSourceJob?.cancel()
        followChallenge?.answer?.cancel()
        followChallenge = null
        followController = null
        readyTakeover = null
        followedProofs.clear()
        transferBusy = false
        prepared?.let(::discardTransition)
        attemptedTransition = null
        reportedGroupEOF = null
        proposedLocalMedia = null
        retainedLocalMedia = emptySet()
        plexAttempt++
        plexChooser = null
        savedChooser = emptyMap()
        pinMaintenanceRevision++
        pinMaintenanceJob?.cancel()
        pinMaintenanceJob = null
        optimizeJob?.cancel()
        optimizeJob = null
        suppressedPinDownloads.clear()
        activeDownloads.values.toList().forEach(Job::cancel)
        activeDownloads.clear()
        downloadTokens.clear()
        accountMediaOperations.toList().forEach(Job::cancel)
        accountMediaOperations.clear()
        identityInitialized = true
        pendingRecovery = owner?.let { LocalRecovery(it, queueIntent) }
        recoveryFailure = null
        items.clear()
        catalogFetched = false
        catalog = BellLibrary()
        downloaded = emptyList()
        setQueue(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
        setHistory(emptyList())
        lastAudibleOccurrence = null
        shuffleEnabled = false
        repeatEnabled = false
        repeatOne = false
        autoPlayEnabled = false
        unshuffledKeys = emptyList()
        continuationJob?.cancel()
        continuationJob = null
        attemptedContinuation = null
        positionMs = 0L
        isPaused = true
        started = false
        lastCheckpoint = null
        lastReportAt = 0L
        listeningKeys.clear()
        visibleCatalogTask?.cancel()
        visibleCatalogTask = null
        warmLyricsJob?.cancel()
        warmLyricsKey = null
        catalogInvalidation = 0L
        lastCatalogRefresh = 0L
        awaitNative.values.forEach { it.answer.complete(false) }
        awaitNative.clear()
        remote.connect(owner)
        listening.connect(owner)
        // ListeningState() can equal the previous disconnected value and
        // therefore not emit. Account capability must not depend on a socket
        // event before the Create/Join UI is reachable.
        listening.state.value.let { value ->
            listeningState.value = BellListeningState(owner?.protocol == ServerProtocol.Jellyfin,
                value.connected, value.busy, value.group?.bellGroup(), value.groups.map(ListeningGroup::bellGroup),
                value.repeatMode.name, value.shuffle, value.confirmationEpoch, value.hasConfirmedQueue)
        }
        publishRemote()
        publish()
    }

    private suspend fun recoverLocal(owner: Session) = recoverySerial.withLock {
        val work = pendingRecovery?.takeIf { it.owner === owner } ?: return@withLock

        // Each read/parse stands on its own. A failure in a downloaded index does not
        // prevent the catalog or paused checkpoint, and a retry reruns only failed reads.
        suspend fun recover(stillPending: () -> Boolean, load: suspend () -> Unit) {
            if (pendingRecovery !== work || !stillPending()) return
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (pendingRecovery === work && stillPending()) recoveryFailure = BellFailure("Storage")
            }
        }

        recover({ work.catalog }) {
            catalogSerial.withLock {
                if (pendingRecovery !== work || !work.catalog) return@withLock
                val saved = media.loadLibrary(owner)
                if (pendingRecovery !== work || !work.catalog) return@withLock
                if (saved != null) catalog = indexCached(saved)
                work.catalog = false
                finishRecovery(work)
                publish()
            }
        }
        recover({ work.downloads }) {
            val files = media.downloadDocuments(owner)
            optionalLocal { media.setCacheLimits(owner, appleArtworkBudget(preferences), appleStreamingBudget(preferences)) }
            if (pendingRecovery !== work || !work.downloads) return@recover
            downloaded = remember(owner, files.map { it.item })
            schedulePinMaintenance()
            scheduleDownloadOptimization()
            work.downloads = false
            finishRecovery(work)
            publish()
        }
        recover({ work.checkpoint }) {
            if (queueIntent == work.queueIntent) {
                val checkpoint = media.readCheckpoint(owner)
                if (pendingRecovery !== work || !work.checkpoint) return@recover
                if (checkpoint != null && queueIntent == work.queueIntent) restoreCheckpoint(owner, checkpoint)
            }
            work.checkpoint = false
            finishRecovery(work)
            publish()
        }
        if (pendingRecovery === work && recoveryFailure != null) publish()
    }

    private fun finishRecovery(work: LocalRecovery) {
        if (pendingRecovery === work && !work.pending()) {
            pendingRecovery = null
            recoveryFailure = null
        }
    }

    private fun restoreCheckpoint(owner: Session, checkpoint: PlaybackCheckpoint) {
        if (checkpoint.capturedAt !in 0L until (Long.MAX_VALUE / 2) ||
            checkpoint.queueKeys.size != checkpoint.queue.size ||
            checkpoint.queueKeys.distinct().size != checkpoint.queueKeys.size ||
            checkpoint.queueKeys.any { it <= 0L || it >= Long.MAX_VALUE / 2 } ||
            (checkpoint.index !in checkpoint.queue.indices && !(checkpoint.queue.isEmpty() && checkpoint.index == -1))
        ) return
        checkpointSequence = maxOf(checkpointSequence, checkpoint.capturedAt)
        entrySequence = maxOf(entrySequence, checkpoint.queueKeys.maxOrNull() ?: 0L)
        remember(owner, checkpoint.queue)
        val storedHistory = checkpoint.history.orEmpty().asSequence().filter {
            it.key in 1L until Long.MAX_VALUE / 2 && it.item.type == "Audio"
        }.distinctBy(PlaybackHistoryEntry::key).toList().takeLast(200)
        setHistory(storedHistory)
        remember(owner, storedHistory.map(PlaybackHistoryEntry::item))
        entrySequence = maxOf(entrySequence, storedHistory.maxOfOrNull(PlaybackHistoryEntry::key) ?: 0L)
        shuffleEnabled = checkpoint.shuffle
        repeatEnabled = checkpoint.repeat
        repeatOne = checkpoint.repeat && checkpoint.repeatOne
        autoPlayEnabled = checkpoint.autoPlay
        unshuffledKeys = checkpoint.unshuffledKeys.distinct().filter { it in checkpoint.queueKeys }
        val station = checkpoint.stationSeed?.takeUnless { it.isLocalImport() }
        setQueue(PlaybackQueueState(checkpoint.queue, checkpoint.queueKeys, checkpoint.index,
            checkpoint.manualQueueCount.coerceIn(0, (checkpoint.queue.lastIndex - checkpoint.index).coerceAtLeast(0)),
            station))
        val duration = checkpoint.queue.getOrNull(checkpoint.index)?.durationMs ?: 0L
        positionMs = checkpoint.positionMs.coerceIn(0L, duration.takeIf { it > 0L } ?: Long.MAX_VALUE)
        lastCheckpoint = checkpoint.copy(capturedAt = 0L)
    }

    private suspend fun item(owner: Session, id: String): Item {
        require(id.isNotBlank() && id.length <= 1024)
        items[id]?.let { return it }
        if (id.startsWith("apple-local:")) {
            val local = media.item(owner, id) ?: throw CoreError("NotFound")
            requireCurrent(owner)
            items[local.id] = local
            return local
        }
        val safe = if (owner.protocol == ServerProtocol.Jellyfin || owner.protocol == ServerProtocol.Emby)
            id.matches(Regex("[0-9a-fA-F-]{32,36}")) else id.none { it in "?#/\\" }
        require(safe)
        val fetched = repos.catalog.item(owner, id)
        requireCurrent(owner)
        items[fetched.id] = fetched
        return fetched
    }

    private suspend fun resolveTracks(owner: Session, ids: List<String>): List<Item> {
        require(ids.size <= 10_000)
        val absent = ids.distinct().filterNot(items::containsKey)
        for (id in absent.filter { it.startsWith("apple-local:") }) item(owner, id)
        val missing = absent.filterNot { it.startsWith("apple-local:") }
        if (owner.protocol == ServerProtocol.Jellyfin || owner.protocol == ServerProtocol.Emby)
            require(missing.all { it.matches(Regex("[0-9a-fA-F-]{32,36}")) })
        for (batch in missing.chunked(100)) remember(owner, repos.catalog.byIds(owner, batch))
        requireCurrent(owner)
        return ids.map { id ->
            items[id]?.takeIf { it.type == "Audio" } ?: throw CoreError("NotFound")
        }
    }

    private suspend fun openSelection(owner: Session, intent: Long, target: PlaybackQueueState, start: Long,
        clearsModesWhenPresented: Boolean = false, preferDecoderSeek: Boolean = false,
    ): BellPlaybackLoad {
        awaitTransitionQuiescence(owner)
        requireIntent(owner, intent)
        val item = target.items.getOrNull(target.currentIndex) ?: throw CoreError("NotFound")
        // A selected local path and its ticket become one protected admission. Deletion's
        // final owner/lease check is under this same lock, including the actual disk write.
        mediaAdmission.withLock {
            requireIntent(owner, intent)
            media.localPath(owner, item.id)?.let { path ->
                requireIntent(owner, intent)
                return commitSelection(owner, target, item, start, ApplePlaybackRequest("", localPath = path),
                    clearsModesWhenPresented)
            }
        }
        if (item.isLocalImport()) throw CoreError("LocalOnly")
        val currentEntry = queue.keys.getOrNull(queue.currentIndex)
        val same = currentEntry != null && currentEntry == target.keys.getOrNull(target.currentIndex)
        val quality = if (same && start > 0) renderQuality ?: media.streamingQuality() else media.streamingQuality()
        mediaAdmission.withLock {
            requireIntent(owner, intent)
            media.cachedPath(owner, item.id, quality)?.let { path ->
                requireIntent(owner, intent)
                return commitSelection(owner, target, item, start, ApplePlaybackRequest("", localPath = path, isStreamCache = true),
                    clearsModesWhenPresented)
            }
        }
        val request = resolveStream(owner, item, quality, start, allowTimeRestart = !preferDecoderSeek)
        awaitTransitionQuiescence(owner)
        requireIntent(owner, intent)
        return commitSelection(owner, target, item, start, request, clearsModesWhenPresented)
    }

    private fun commitSelection(owner: Session, target: PlaybackQueueState, item: Item, start: Long,
        request: ApplePlaybackRequest, clearsModesWhenPresented: Boolean,
    ): BellPlaybackLoad {
        transitionLease?.let {
            if (it.consumed) throw CoreError("TransitionBusy") else discardTransition(it)
        }
        val entry = target.keys.getOrNull(target.currentIndex) ?: throw CoreError("NotFound")
        val samePresentedEntry = queue.keys.getOrNull(queue.currentIndex) == entry &&
            pendingPlayback?.priorPositionBelongsToSelection != false
        val confirmed = checkpointForPersistence()
        savePlaybackCheckpoint()
        stopPrior()
        val formerEntry = queue.keys.getOrNull(queue.currentIndex)
        setQueue(target.copy(manualCount = target.manualCount.coerceIn(0,
            (target.items.lastIndex - target.currentIndex).coerceAtLeast(0))))
        val token = ++generation
        carryIncomingHandoff(token, formerEntry != null && formerEntry in target.keys)
        resetNativeObservations()
        val requestedPosition = request.timeOriginMs.takeIf { it > 0 } ?: start.coerceIn(0L, item.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        val pending = PendingPlayback(token, ++transportRevisionSequence, samePresentedEntry, confirmed,
            isRemote = request.localPath == null, quality = request.quality, clearsModesWhenPresented = clearsModesWhenPresented)
        activeTransportRevision = 0L
        pendingPlayback = pending
        proposedLocalMedia = request.localPath?.let { LocalMediaLease(owner, item.id, request.isStreamCache, it.takeIf { request.isStreamCache }) }
        isPaused = true
        publish()
        return BellPlaybackLoad(item.bellItem(), requestedPosition, token, request,
            transportRevision = pending.revision, onConsumed = { consumePlayback(pending) },
            isCurrent = {
                !isClosed && account === owner && generation == token && pendingPlayback === pending &&
                    queue.keys.getOrNull(queue.currentIndex) == entry
            })
    }

    private fun carryIncomingHandoff(newGeneration: Long, preservesOccurrences: Boolean) {
        val existing = incomingHandoff ?: return
        incomingHandoff = if (preservesOccurrences && existing.follow == null &&
            existing.generation == newGeneration - 1L) existing.copy(generation = newGeneration) else null
    }

    private fun keys(count: Int) = List(count) { ++entrySequence }

    private fun setQueue(value: PlaybackQueueState) {
        queue = value
        directEndpoint?.queueChanged()
        queueEntries = value.items.zip(value.keys).map { (item, key) -> BellQueueEntry(key, item.bellItem()) }
    }

    private fun setHistory(value: List<PlaybackHistoryEntry>) {
        history = value
        historyProjection = value.map { BellPlaybackHistoryEntry(it.key, it.item.bellItem()) }
    }

    private fun queueChanged() {
        savePlaybackCheckpoint()
        if (started && pendingPlayback == null) account?.let { owner ->
            queue.items.getOrNull(queue.currentIndex)?.let { sendReport(owner, "/Progress", it) }
        }
        publish()
    }

    private fun stopPrior() {
        if (!started) return
        started = false
        val owner = account ?: return
        val item = queue.items.getOrNull(queue.currentIndex) ?: return
        sendReport(owner, "/Stopped", item)
    }

    private fun sendReport(owner: Session, event: String, item: Item) {
        if (item.isLocalImport()) return
        val group = listening.state.value.takeIf { it.active }
        val handoffId = reportedHandoff(owner)
        fun reportedKey(key: Long): String = if (handoffId != null) "$handoffId/$key" else key.toString()
        val entries = when {
            event == "/Stopped" -> emptyList()
            group != null -> group.entries.map { PlaybackQueueEntry(it.itemId, it.id) }
            else -> queue.items.mapIndexedNotNull { index, track ->
                if (track.isLocalImport()) null else PlaybackQueueEntry(track.id, queue.keys.getOrNull(index)?.let(::reportedKey))
            }
        }
        val entry = if (group == null) queue.keys.getOrNull(queue.currentIndex)?.let(::reportedKey)
            else group.entries.getOrNull(queue.currentIndex)?.takeIf {
                it.itemId.replace("-", "").equals(item.id.replace("-", ""), ignoreCase = true)
            }?.id
        val position = positionMs
        val paused = isPaused
        val volume = nativeObservedVolume
        scope.launch {
            try {
                reports.withLock {
                    if (account === owner || event == "/Stopped")
                        repos.playback.report(owner, event, item, position, paused, entries, entry, volume)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Optional reports may fail while offline. Never send raw server errors to the UI.
            }
        }
    }

    private suspend fun refreshDownloads(owner: Session) {
        val current = media.downloadDocuments(owner)
        requireCurrent(owner)
        downloaded = remember(owner, current.map { it.item })
        pendingRecovery?.takeIf { it.owner === owner }?.let {
            it.downloads = false
            finishRecovery(it)
        }
        publish()
    }

    private fun remember(owner: Session, entries: List<Item>): List<BellItem> {
        requireCurrent(owner)
        entries.forEach { items[it.id] = it }
        return entries.map { item ->
            item.bellItem(canDeleteTrack = networkConnected && owner.protocol in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby) &&
                item.type == "Audio" && !item.isLocalImport() && !item.id.startsWith("jellify-") &&
                (item.canDelete ?: accountMayDelete))
        }
    }

    private fun indexCached(value: SavedLibrary): BellLibrary {
        val owner = requireAccount()
        return BellLibrary(songs = remember(owner, value.songs), albums = remember(owner, value.albums),
            artists = remember(owner, value.artists), playlists = remember(owner, value.playlists),
            latest = remember(owner, value.latest), pins = remember(owner, value.pins.distinctBy(Item::id)), isCached = true)
    }

    private fun indexLibrary(value: MusicLibrarySnapshot): BellLibrary {
        val owner = requireAccount()
        return BellLibrary(songs = remember(owner, value.songs), albums = remember(owner, value.albums),
            artists = remember(owner, value.artists), playlists = remember(owner, value.playlists),
            latest = remember(owner, value.latest), recentlyPlayed = remember(owner, value.recentlyPlayed),
            recommendations = remember(owner, value.recommendations), genres = remember(owner, value.genres),
            pins = remember(owner, value.pins.distinctBy(Item::id)), librarySections = value.librarySections.orEmpty(),
            mixSeeds = remember(owner, value.mixSeeds))
    }

    private fun publish(failure: BellFailure? = null) {
        val mode = (!isPaused || pendingPlayback != null) to (listening.state.value.active || listening.state.value.busy)
        if (remoteProjectionMode != mode) {
            remoteProjectionMode = mode
            publishRemote()
        }
        val owner = account
        prewarmLyrics()
        val hasDirectTransport = owner != null
        val projectedQueue = BellQueue(queueEntries, queue.currentIndex, queuePositionMs(), generation, isPaused,
            historyProjection, if (listening.state.value.active) listening.state.value.shuffle else shuffleEnabled,
            when (if (listening.state.value.active) listening.state.value.repeatMode else if (repeatOne)
                SyncPlayRepeatMode.RepeatOne else if (repeatEnabled) SyncPlayRepeatMode.RepeatAll
                else SyncPlayRepeatMode.RepeatNone) {
                SyncPlayRepeatMode.RepeatOne -> BellRepeatMode.One
                SyncPlayRepeatMode.RepeatAll -> BellRepeatMode.All
                else -> BellRepeatMode.None
            }, autoPlayEnabled, queue.currentIndex in queue.items.indices &&
                (nextLocalIndex(automatic = false) != null || (owner != null && continuationKey(owner) != null)),
            queue.manualCount, queue.stationSeed?.bellItem())
        val prior = mutable.value
        val queueRevision = if (prior.identityRevision == identityRevision && projectedQueue.sameStructure(prior.queue))
            prior.queueRevision else prior.queueRevision + 1L
        mutable.value = BellCoreState(
            account = owner?.let { BellAccount(it.user.name, it.server, it.protocol.name, resolvedAccountServerName) },
            library = catalog,
            queue = projectedQueue,
            downloadedItems = downloaded,
            isLoading = pendingWork > 0,
            failure = failure ?: recoveryFailure,
            canStream = hasDirectTransport,
            canDownload = hasDirectTransport,
            identityRevision = identityRevision,
            catalogRevision = catalogRevision,
            catalogFetched = catalogFetched,
            queueRevision = queueRevision,
        )
    }

    private suspend fun action(indicateWork: Boolean = false, work: suspend () -> Unit) =
        operation(indicateWork, work)

    private suspend fun <T> operation(indicateWork: Boolean = false, work: suspend () -> T): T {
        val child = scope.async {
            if (indicateWork) {
                pendingWork++
                publish()
            }
            var failure: BellFailure? = null
            try {
                work().also { currentCoroutineContext().ensureActive() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val mapped = if (e is CoreError) BellFailure(e.code)
                    else networkMusicError(e).let { BellFailure(it.kind.name, it.status ?: 0) }
                failure = mapped
                throw BellRequestError(mapped)
            } finally {
                if (indicateWork) {
                    pendingWork--
                    publish(failure)
                }
            }
        }
        try {
            return child.await()
        } finally {
            child.cancel()
        }
    }
}

private fun ListeningGroup.bellGroup() = BellListeningGroup(id, name, participants)

private fun BellLibrary.refreshedFavorite(itemId: String, favorite: Boolean): BellLibrary {
    fun List<BellItem>.changed() = map {
        if (it.id != itemId) it else BellItem(it.id, it.title, it.artist, it.albumTitle, it.albumId,
            it.kind, it.durationMs, it.artworkVersion, favorite, it.trackNumber, it.discNumber, it.releaseDate,
            it.sortName, it.createdDate, it.lastPlayed, it.lastMediaAdded, it.mediaType, it.allowsServerActions, it.artistLinks, it.logoTag, it.backdropTag, it.canDeleteFromLibrary)
    }
    return BellLibrary(songs.changed(), albums.changed(), artists.changed(), playlists.changed(),
        latest.changed(), recentlyPlayed.changed(), recommendations.changed(), genres.changed(),
        pins.changed(), isCached, librarySections, mixSeeds)
}

private fun BellLibrary.withoutCollection(id: String, album: Boolean): BellLibrary {
    fun List<BellItem>.retained() = filterNot { it.id == id || (album && it.albumId == id && it.kind == "Audio") }
    return BellLibrary(songs.retained(), albums.retained(), artists, playlists.retained(), latest.retained(),
        recentlyPlayed.retained(), recommendations.retained(), genres, pins.retained(), isCached, librarySections, mixSeeds.retained())
}

private fun BellLibrary.updated(
    pins: List<BellItem> = this.pins,
    recommendations: List<BellItem> = this.recommendations,
    librarySections: List<String> = this.librarySections,
) = BellLibrary(songs, albums, artists, playlists, latest, recentlyPlayed, recommendations, genres,
    pins, isCached, librarySections, mixSeeds)

private fun Item.isLocalImport() = id.startsWith("apple-local:")

private fun NSData.mediaBytes(): ByteArray {
    require(length in 1UL..(10UL * 1024UL * 1024UL))
    return ByteArray(length.toInt()).apply { usePinned { memcpy(it.addressOf(0), bytes, length) } }
}

internal fun Item.bellItem() = bellItem(false)
internal fun Item.bellItem(canDeleteTrack: Boolean) = BellItem(id, name, artist, album, albumId, type, durationMs,
    artworkVersion, userData.favorite, number ?: 0, discNumber ?: 0,
    released?.take(10)?.takeIf { catalogReleaseDay.matches(it) }, sortName, created, userData.lastPlayed,
    lastMediaAdded, mediaType, !isLocalImport() && !id.startsWith("offline-artist:") && !id.startsWith("jellify-"),
    (if (type == "MusicAlbum") albumArtists else artistItems.ifEmpty { albumArtists })
        .filter { it.name.isNotBlank() }.distinctBy { it.id.ifBlank { it.name.lowercase() } }
        .map { BellArtistLink(it.id, it.name) }, imageTags["Logo"]?.takeIf(String::isNotBlank),
    (backdropImageTags.firstOrNull() ?: imageTags["PlexArt"])?.takeIf(String::isNotBlank), canDeleteTrack)

private val catalogReleaseDay = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
