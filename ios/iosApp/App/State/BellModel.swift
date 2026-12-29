// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVFoundation
import Foundation
@_spi(BellPlaybackDiagnostics) import BellAudioLink
import Network
import MediaPlayer
import Observation
import UIKit

@MainActor @Observable
final class BellModel {
    enum Phase { case starting, signedOut, signedIn(Account) }
    enum LoadState { case idle, loading, loaded([Item]), failed(String) }
    private(set) var phase: Phase = .starting
    private(set) var isSigningIn = false
    private(set) var loginError: String?
    private(set) var notice: String?
    private(set) var shelf: [CollectionKind: LoadState] = [:]
    private(set) var queue = Queue.empty
    private(set) var deletedCatalogTrackIDs = Set<String>()
    private(set) var playerState = PlaybackSnapshot.idle
    private(set) var preparingVocals = false
    private(set) var preferredVocalGain: Float = 0.4
    @ObservationIgnored private var pendingVocalGain: Float?
    @ObservationIgnored private var vocalWriter: Task<Void, Never>?
    @ObservationIgnored private var vocalRevision: UInt64 = 0
    private(set) var presentedItem: Item?
    private(set) var accountEpoch = 0
    // Only a local, volatile lower bound for voluntary diagnostic export. Never exported.
    private(set) var feedbackSessionBeganAt = Date()
    private(set) var catalogVersion: Int64 = 0
    private(set) var appearance = "system"
    private(set) var downloadedIDs: Set<String> = []
    private(set) var downloadedCollectionIDs: Set<String> = []
    private(set) var downloadProgress: [String: Double] = [:]
    private(set) var favoriteOverrides: [String: Bool] = [:]

    @ObservationIgnored private let core: any BellCore
    @ObservationIgnored private let player: any BellPlayer
    @ObservationIgnored private let mediaSession = BellMediaSession()
    @ObservationIgnored private let artCache = NSCache<NSString, UIImage>()
    @ObservationIgnored private var currentArtwork: UIImage?
    @ObservationIgnored private var observedIdentity: Int64 = 0
    @ObservationIgnored private var artworkRequests: [String: Task<BellArtworkDecoder.Payload?, Never>] = [:]
    @ObservationIgnored private var playbackTask: Task<Void, Never>?
    @ObservationIgnored private var artworkTask: Task<Void, Never>?
    @ObservationIgnored private var sessionEpoch: UInt64 = 0
    @ObservationIgnored private var playerEpoch: UInt64 = 0
    @ObservationIgnored private var audioActive = false
    private struct RemoteMediaOwner: Equatable {
        let identity: Int64
        let session: UInt64
        let device: String
        init?(_ context: BellMediaSession.Context) {
            guard let device = context.device else { return nil }
            identity = context.identity
            session = context.session
            self.device = device
        }
    }
    @ObservationIgnored private var remoteMediaOwner: RemoteMediaOwner?
    #if canImport(NowPlaying)
    private struct RemoteMediaPublication {
        let owner: RemoteMediaOwner
        let context: BellMediaSession.Context
        let sessionID: String
        let deviceID: String
        let trackID: String
        var grant: BellRemoteMediaGrant?
        var roster: Int64 = -1
        var sampleStamp: Int64 = -1
        var sampleTime: Date?
        var artworkImage: UIImage?
        var artworkID: String?
        var artworkData: Data?
    }
    @ObservationIgnored private var modernPublisherStorage: AnyObject?
    @ObservationIgnored private var modernRemoteRole: Bool?
    @ObservationIgnored private var modernRoleFence: Task<Void, Never>?
    @ObservationIgnored private var modernPublication: RemoteMediaPublication?
    @ObservationIgnored private var modernRouteMutation = 0
    @available(iOS 27.0, *)
    private var modernPublisher: BellRemoteMediaPublisher {
        if let value = modernPublisherStorage as? BellRemoteMediaPublisher { return value }
        let value = BellRemoteMediaPublisher()
        modernPublisherStorage = value
        return value
    }
    #endif
    @ObservationIgnored private var remoteMediaActive = false
    @ObservationIgnored private var remoteMediaActivationAttempted = false
    @ObservationIgnored private var routeReprobePending = false
    @ObservationIgnored private var interruptionPermit: (session: UInt64, source: UInt64, intent: UInt64)?
    @ObservationIgnored private var confirmedInterruptionPark: UInt64?
    @ObservationIgnored private var transportIntent: UInt64 = 0
    @ObservationIgnored private var wantsPlayback = false
    @ObservationIgnored private var systemInterrupted = false
    @ObservationIgnored private var didStart = false
    @ObservationIgnored private var currentEntryID: String?
    @ObservationIgnored private var currentGeneration: Int64 = 0
    @ObservationIgnored private var currentTransportRevision: Int64 = 0
    @ObservationIgnored private var pendingPausedSeek: (revision: Int64, milliseconds: Int64)?
    @ObservationIgnored private var verifiedPausedSeekRevision: Int64?
    @ObservationIgnored private var inPlaceSeekTask: Task<Void, Never>?
    @ObservationIgnored private var currentSeeking = PlaybackSnapshot.Seeking.unknown
    @ObservationIgnored private var lastBufferingReport: (revision: Int64, buffering: Bool, latencyMs: Int64)?
    @ObservationIgnored private var lastHeartbeat: TimeInterval?
    @ObservationIgnored private var visibleElapsed: TimeInterval?
    @ObservationIgnored private var lastPresented: PlaybackSnapshot.Presentation?
    @ObservationIgnored private var presentedThisSelection = false
    @ObservationIgnored private var handledEOF = false
    @ObservationIgnored private var downloadTasks: [String: Task<Void, Never>] = [:]
    @ObservationIgnored private var pauseTask: Task<Void, Never>?
    @ObservationIgnored private var recoveryTask: Task<Void, Never>?
    @ObservationIgnored private var queueIntent: UInt64 = 0
    @ObservationIgnored private var playRequestRevision: UInt64 = 0

    private(set) var sceneActive = false
    private(set) var pins: [Item] = []
    private(set) var sectionTokens: [String] = []
    private(set) var nativeSettings: [NativeSetting] = []
    private(set) var appliedSettings: [String: String] = [:]
    private(set) var offlineLibrary: OfflineShelves?
    private(set) var offlineRevision: UInt64 = 0
    private(set) var offlineFailure: String?
    @ObservationIgnored private var offlineRequest: UInt64 = 0
    private(set) var pendingTransfers: [PendingDownload] = []
    private(set) var storage: StorageUsage?
    private(set) var importProgress: Double?
    private struct LyricsKey: Equatable {
        let session: UInt64
        let occurrence: String
        let item: String
    }
    private struct LyricsFetch {
        let key: LyricsKey
        let task: Task<Lyrics?, Error>
    }
    @ObservationIgnored private var currentLyricsFetch: LyricsFetch?
    @ObservationIgnored private let networkPaths = NWPathMonitor()
    @ObservationIgnored private let networkQueue = DispatchQueue(label: "Bell.iOS.network-policy")

    private(set) var remote = RemoteModelState.empty
    private struct RemoteClockOwner:Equatable {
        let account:Int64;let device:String;let item:String;let occurrence:String?
    }
    private struct RemoteClockSample:Equatable {
        let position:Int64;let sampledAt:Int64;let paused:Bool
        let seekPosition:Int64;let seekAt:Int64;let maxAge:Int64
    }
    @ObservationIgnored private var remoteClockOwner:RemoteClockOwner?
    @ObservationIgnored private var remoteClock:BellRemoteDisplayClock?
    @ObservationIgnored private var remoteClockSample:RemoteClockSample?
    @ObservationIgnored private var suppressedRemoteRoster:Int64 = -1
    private var remoteClockRevision:UInt64 = 0
    private(set) var listening = ListeningModelState.empty
    private(set) var remoteArtwork: UIImage?
    private(set) var remoteArtworkResolved = true
    @ObservationIgnored private var remoteArtTask: Task<Void, Never>?
    @ObservationIgnored private var nativeDirectiveTask: Task<Void, Never>?
    @ObservationIgnored private var nativeVolumeTask: Task<Void, Never>?
    @ObservationIgnored private var outputVolumeObservation: NSKeyValueObservation?
    @ObservationIgnored private var currentDirectiveID: Int64 = 0
    private var listeningEntryPending = false

    private(set) var preparedTransition: TransitionTicket?
    private(set) var transitionArt: UIImage?
    private(set) var actualOverlapProgress: Float?
    private(set) var actualOverlapAutoMix = false
    private(set) var transitionMode = TransitionConfiguration(mode: .gapless, seconds: 4, available: false)
    @ObservationIgnored private var transitionReserveTask: Task<Void, Never>?
    @ObservationIgnored private var transitionArtTask: Task<Void, Never>?
    @ObservationIgnored private var nextTransitionCheck: ContinuousClock.Instant?
    @ObservationIgnored private var handledHandoff: Int64 = 0
    @ObservationIgnored private var nativeCallbackSuppressed = false

    private var directMix: RemoteMixPoint?
    private var remoteMixArt: UIImage?
    @ObservationIgnored private var mixArtTask: Task<Void, Never>?
    @ObservationIgnored private var mixExpiryTask: Task<Void, Never>?
    @ObservationIgnored private var mixArtKey: MixArtKey?
    private struct MixArtKey: Equatable {
        let owner: Int64
        let device: String
        let epoch: Int64
        let entry: String
        let item: String
    }
    private var validDirectMix: RemoteMixPoint? {
        guard sceneActive, let p = directMix, p.identity == observedIdentity, !remote.transferBusy,
              listening.group == nil, !listening.busy, p.validThrough > ContinuousClock().now,
              let target = outputDevice, p.matches(target) else { return nil }
        return p
    }
    var displayOverlapProgress: Float? { remoteTargetID == nil ? actualOverlapProgress : validDirectMix?.progress }
    var displayOverlapAutoMix: Bool { remoteTargetID == nil ? actualOverlapAutoMix : validDirectMix?.autoMix == true }
    var displayOverlapItem: Item? {
        if remoteTargetID == nil { return actualOverlapProgress == nil ? nil : preparedTransition?.item }
        guard let p = validDirectMix else { return nil }
        return outputDevice?.queue.first { $0.matches(mediaID: p.toID, occurrence: p.toEntry) }?.item
    }
    var displayOverlapArtwork: UIImage? {
        guard displayOverlapProgress != nil else { return nil }
        return remoteTargetID == nil ? transitionArt : remoteMixArt
    }

    private func clearRemoteMix() {
        let hadMix=directMix != nil
        directMix = nil
        if hadMix { refreshRemoteDisplayClock() }
        if mixArtKey != nil { mixArtTask?.cancel(); mixArtTask = nil; mixArtKey = nil; remoteMixArt = nil }
        mixExpiryTask?.cancel()
        mixExpiryTask = nil
    }
    private func directMixChanged(_ value: RemoteMixPoint?) {
        guard sceneActive, !remote.transferBusy, listening.group == nil, !listening.busy,
              let p = value, p.identity == observedIdentity, p.identity == core.identityRevision,
              let target = outputDevice, p.matches(target), p.validThrough > ContinuousClock().now
        else { clearRemoteMix(); return }
        directMix = p
        refreshRemoteDisplayClock()
        // One clock task per active transition, not one new task per network sample.
        if mixExpiryTask == nil {
            mixExpiryTask = Task { [weak self] in
                while !Task.isCancelled, let until = self?.directMix?.validThrough {
                    if until <= ContinuousClock().now { self?.clearRemoteMix(); return }
                    do { try await ContinuousClock().sleep(until: until) } catch { return }
                }
            }
        }
        let key = MixArtKey(owner: p.identity, device: target.id, epoch: p.epoch, entry: p.toEntry, item: p.toID)
        if mixArtKey != key {
            mixArtTask?.cancel(); mixArtTask = nil; remoteMixArt = nil; mixArtKey = key
        }
        if mixArtTask == nil, let next = displayOverlapItem {
            mixArtTask = Task { [weak self] in
                guard let self else { return }
                let image = await image(for: next, pixels: 600)
                guard !Task.isCancelled, mixArtKey == key, validDirectMix?.epoch == key.epoch else { return }
                remoteMixArt = image
            }
        }
    }


    var displayPlayback: PlaybackSnapshot {
        guard remoteTargetID != nil else { return playerState }
        guard let target = outputDevice, let item = target.item else { return .init(status: .loading, duration: nil) }
        let position = validDirectMix.map { Double($0.outgoingMs) / 1000 } ?? target.position
        return .init(status: target.paused ? .paused : .playing, position: position ?? 0,
                     duration: item.duration, elapsedKnown: position != nil,
                     remoteClock:remoteClock,remoteClockRevision:remoteClockRevision)
    }


    var collections: [CollectionKind] { core.collections }
    var supportsLyrics: Bool { core.supportsLyrics }
    var canDownload: Bool { core.canDownload }
    var canSeek: Bool {
        guard (presentedThisSelection || verifiedPausedSeekRevision == currentTransportRevision),
              pendingPausedSeek == nil, inPlaceSeekTask == nil,
              playerState.status == .playing || playerState.status == .paused else { return false }
        switch currentSeeking {
        case .local, .reopenLocal, .range: return true
        case .forwardOnly: return playerState.status == .playing && core.canReopenByTime(generation: currentGeneration, transportRevision: currentTransportRevision)
        case .unknown: return false
        }
    }
    var currentArtworkImage: UIImage? { remoteTargetID == nil ? currentArtwork : remoteArtwork }
    private(set) var nowPlayingArtworkResolved = true

    func readNowPlayingSpectrum() async -> (levels: SIMD3<Float>, sequence: UInt32)? {
        guard sceneActive, remoteTargetID == nil, wantsPlayback, playerState.status == .playing else { return nil }
        return await player.visualSpectrum()
    }

    func cancelNowPlayingSpectrum() { player.cancelVisualSpectrum() }

    var displayPitchSemitones: Int? {
        guard remoteTargetID == nil, !remote.transferBusy, listening.group == nil,
              !listening.busy, !listeningEntryPending, currentTransportRevision > 0,
              playerState.status == .playing || playerState.status == .paused else { return nil }
        return playerState.pitchSemitones
    }

    /// Local tagged generation only. A Jellyfin HTTP track decoded here is local
    /// playback; a device merely *controlling* that track must never run its own model.
    var displayVocals: BellVocalState? {
        guard remoteTargetID == nil, !remote.transferBusy, listening.group == nil,
              !listening.busy, !listeningEntryPending, currentTransportRevision > 0,
              wantsPlayback, playerState.status == .playing else { return nil }
        return playerState.vocals
    }

    struct SingingOwner: Hashable, Identifiable {
        fileprivate let session, player, intent, generation: UInt64
        fileprivate let revision: Int64
        var id: Self { self }
    }

    var singingOwner: SingingOwner? {
        guard displayVocals != nil, let generation = playerState.presentation?.generation else { return nil }
        return .init(session: sessionEpoch, player: playerEpoch, intent: transportIntent,
                     generation: generation, revision: currentTransportRevision)
    }

    func setSingingLevel(_ gain: Float, for owner: SingingOwner) {
        guard owner == singingOwner, gain.isFinite, (0...1).contains(gain), displayVocals != nil else { return }
        if gain == 1 { stopSinging(); return }
        preferredVocalGain = gain
        pendingVocalGain = gain
        guard vocalWriter == nil else { return } // newest requested slider value wins
        let token = vocalRevision, session = sessionEpoch, source = playerEpoch,
            intent = transportIntent, revision = currentTransportRevision
        if case .active(_)? = displayVocals { preparingVocals = false } else { preparingVocals = true }
        vocalWriter = Task { [weak self] in
            guard let self else { return }
            defer {
                if vocalRevision == token { vocalWriter = nil; preparingVocals = false; pendingVocalGain = nil }
            }
            while !Task.isCancelled, vocalRevision == token, owns(source, session: session, intent: intent),
                  currentTransportRevision == revision, displayVocals != nil, let wanted = pendingVocalGain {
                pendingVocalGain = nil
                let accepted = await player.setSingingGain(wanted)
                guard !Task.isCancelled, vocalRevision == token, owns(source, session: session, intent: intent),
                      currentTransportRevision == revision, remoteTargetID == nil, !remote.transferBusy,
                      listening.group == nil, !listening.busy, !listeningEntryPending, wantsPlayback else { return }
                if !accepted {
                    player.revokeSinging()
                    if playerState.status == .playing { notice = String(localized: "Couldn’t prepare vocals for this playback.") }
                    return
                }
                preparingVocals = false
            }
        }
    }

    func stopSinging(for owner: SingingOwner, restoreLevel: Float? = nil) {
        guard owner == singingOwner else { return }
        stopSinging(restoreLevel: restoreLevel)
    }

    private func stopSinging(restoreLevel: Float? = nil) {
        vocalRevision &+= 1
        vocalWriter?.cancel()
        vocalWriter = nil
        pendingVocalGain = nil
        preparingVocals = false
        if let restoreLevel, restoreLevel.isFinite, restoreLevel >= 0, restoreLevel < 1 {
            preferredVocalGain = restoreLevel
        }
        player.revokeSinging()
    }

    func setPlaybackPitch(_ semitones: Int) {
        guard (-6...6).contains(semitones), let old = displayPitchSemitones, old != semitones else { return }
        let identity = sessionEpoch, source = playerEpoch, intent = transportIntent
        let revision = currentTransportRevision
        Task { [weak self] in
            guard let self, owns(source, session: identity, intent: intent),
                  currentTransportRevision == revision, displayPitchSemitones != nil else { return }
            let accepted = await player.setPlaybackPitch(semitones)
            if !accepted, owns(source, session: identity, intent: intent), currentTransportRevision == revision,
               displayPitchSemitones != nil {
                notice = String(localized: "Pitch is unavailable for this playback.")
            }
        }
    }

    // MARK: - Session lifecycle

    init(core: any BellCore, playback: any BellPlayer) {
        self.core = core
        self.player = playback
        appearance = core.setting("general.theme") ?? "system"
        artCache.totalCostLimit = 32 * 1024 * 1024
        player.onState = { [weak self] value in self?.playbackDidChange(value) }
        player.onTransition = { [weak self] value in self?.adoptTransition(value) }
        mediaSession.onAction = { [weak self] action, context in
            self?.performMediaCommand(action, context: context)
        }
        mediaSession.onSystemEvent = { [weak self] event in self?.handle(event) }
    }

    func boot() async {
        guard !didStart else { return }
        didStart = true
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) { _ = modernPublisher }
        #endif
        networkPaths.pathUpdateHandler = { [weak self] path in
            let connected = path.status == .satisfied
            let expensive = path.isExpensive || path.usesInterfaceType(.cellular)
            Task { @MainActor [weak self] in self?.core.updateNetwork(connected: connected, expensive: expensive) }
        }
        networkPaths.start(queue: networkQueue)
        core.observe { [weak self] account, queue, generation in
            self?.accountChanged(account, queue: queue, generation: generation)
        }
        core.observeQueueStructure { [weak self] projection in self?.applyQueueStructure(projection) }
        core.observeCatalog { [weak self] identity, revision in
            self?.catalogChanged(identity: identity, revision: revision)
        }
        core.observeDirectOverlap { [weak self] point in self?.directMixChanged(point) }
        core.observeRemote { [weak self] value in self?.remoteChanged(value) }
        core.observeListening { [weak self] value in
            guard let self else { return }
            if (value.group != nil || value.busy) && (listening.group == nil && !listening.busy) { stopSinging() }
            listening = value
            if value.group != nil || value.busy { clearRemoteMix() }
            refreshNowPlaying()
        }
        core.observePlaybackDirectives { [weak self] event in self?.nativeDirective(event) }
        core.observeNativeVolumeIntents { [weak self] event in self?.nativeVolumeDirective(event) }
        outputVolumeObservation = AVAudioSession.sharedInstance().observe(\.outputVolume, options: [.initial, .new]) { [weak self] _, _ in
            Task { @MainActor [weak self] in self?.reportSystemVolume() }
        }
        core.observeTransitionWithdrawals { [weak self] event in self?.withdrawTransition(event) }
        core.enableNativeTransitions(true)
        core.enableNativeHandoff(true)
        transitionMode = core.transitionConfiguration()
        do {
            let account = try await core.restore()
            accountChanged(account, queue: core.queue(), generation: core.identityRevision)
            if account == nil, case .starting = phase { phase = .signedOut }
        } catch {
            phase = .signedOut
            loginError = message(error)
        }
    }

    private func checkedAddress(_ address: String) throws -> String {
        let input = address.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URLComponents(string: input),
              let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http",
              let host = url.host, !host.isEmpty, url.user == nil, url.password == nil,
              url.fragment == nil, url.query == nil else { throw BellScreenError.configuration }
        return input
    }

    func detectLoginProtocol(address: String) async throws -> ServerKind? {
        try await core.detectLoginProtocol(address: checkedAddress(address))
    }

    func signIn(address: String, username: String, password: String, service: ServerKind,
                onPlexDetected: @MainActor () -> Void,
                openPlex: @escaping @MainActor (URL) -> Void) async -> [AccountChoice] {
        guard !isSigningIn, !Task.isCancelled else { return [] }
        let identity = core.identityRevision
        let roleEpoch = sessionEpoch
        beginModernRouteMutation()
        defer { finishModernRouteMutation(contactEpoch: roleEpoch) }
        isSigningIn = true
        loginError = nil
        defer { isSigningIn = false }
        let openCurrentPlex: @MainActor (URL) -> Void = { [weak self] url in
            guard let self, self.isSigningIn, self.core.identityRevision == identity else { return }
            openPlex(url)
        }
        do {
            if service == .plex {
                let input = address.trimmingCharacters(in: .whitespacesAndNewlines)
                return try await core.authorizePlex(address: input.isEmpty ? nil : checkedAddress(input),
                                                    open: openCurrentPlex)
            }
            let input = try checkedAddress(address)
            do {
                let account = try await core.signIn(address: input, username: username, password: password,
                                                    service: service)
                accountChanged(account, queue: core.queue(), generation: core.identityRevision)
            } catch BellScreenError.plexAuthorizationRequired where service == .automatic {
                try Task.checkCancellation()
                guard core.identityRevision == identity else { return [] }
                onPlexDetected()
                // Continue with the same validated endpoint. Password credentials stay
                // out of Plex authorization; the bridge opens only its approved browser URL.
                return try await core.authorizePlex(address: input, open: openCurrentPlex)
            }
        } catch is CancellationError {
            return []
        } catch {
            if !Task.isCancelled && core.identityRevision == identity { loginError = message(error) }
        }
        return []
    }

    func selectPlexServer(_ choice: AccountChoice) async {
        guard !isSigningIn else { return }
        let roleEpoch = sessionEpoch
        beginModernRouteMutation()
        defer { finishModernRouteMutation(contactEpoch: roleEpoch) }
        isSigningIn = true
        loginError = nil
        defer { isSigningIn = false }
        do { try await core.selectPlexServer(choice.id) }
        catch is CancellationError {} catch { loginError = message(error) }
    }

    func savedAccounts() async throws -> [AccountChoice] { try await core.savedAccounts() }
    func useSavedAccount(_ choice: AccountChoice) async {
        let roleEpoch = sessionEpoch
        beginModernRouteMutation()
        defer { finishModernRouteMutation(contactEpoch: roleEpoch) }
        do { try await core.useSavedAccount(choice.id) }
        catch is CancellationError {} catch { show(error) }
    }

    func accountServerName() async throws -> String {
        try await resolveAccountServerName(refresh:false)
    }

    func refreshAccountServerName() async throws -> String {
        try await resolveAccountServerName(refresh:true)
    }

    private func resolveAccountServerName(refresh: Bool) async throws -> String {
        let epoch=sessionEpoch, revision=observedIdentity
        let value: String
        if refresh {value=try await core.refreshAccountServerName()}
        else {value=try await core.accountServerName()}
        let name=value.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !Task.isCancelled,sessionEpoch==epoch,observedIdentity==revision,
              core.identityRevision==revision else {throw CancellationError()}
        // Metadata publication is not an account switch. Keep the existing
        // account epoch, queue, player, device and library state intact.
        if !name.isEmpty,case .signedIn(let current)=phase,current.serverName != name {
            phase = .signedIn(Account(name:current.name,serverName:name,
                                      address:current.address,service:current.service))
        }
        return name
    }

    func accountProfile() async throws -> AccountProfile { try await core.accountProfile() }
    func accountAvatar() async throws -> Data? { try await core.accountAvatar() }
    func updateAccountAvatar(_ jpeg: Data) async throws { try await core.updateAccountAvatar(jpeg) }
    func updatePassword(current: String, replacement: String) async throws {
        try await core.updatePassword(current: current, replacement: replacement)
    }
    func accountDevices() async throws -> [AccountDevice] { try await core.accountDevices() }
    func removeAccountDevice(_ id: String) async throws { try await core.removeAccountDevice(id) }
    func authorizeQuickConnect(_ code: String) async throws { try await core.authorizeQuickConnect(code) }
    func serverConfiguration() -> ServerConfiguration? { core.serverConfiguration() }
    func addServerAddress(_ address: String) async throws { try await core.addServerAddress(checkedAddress(address)) }
    func useServerAddress(_ address: String) async throws {
        let roleEpoch = sessionEpoch
        beginModernRouteMutation()
        defer { finishModernRouteMutation(contactEpoch: roleEpoch) }
        try await core.useServerAddress(address)
    }
    func removeServerAddress(_ address: String) async throws { try await core.removeServerAddress(address) }
    func reorderServerAddresses(_ values: [String]) async throws { try await core.reorderServerAddresses(values) }
    func setAddressAssist(_ enabled: Bool) async throws { try await core.setAddressAssist(enabled) }

    func signOut() async {
        let epoch = sessionEpoch, identity = observedIdentity
        guard identity >= 0, identity == core.identityRevision else { return }
        beginModernRouteMutation()
        defer { finishModernRouteMutation(contactEpoch: epoch) }
        beginPause(emergency: false)
        await pauseTask?.value
        guard epoch == sessionEpoch, identity == core.identityRevision else { return }
        if presentedThisSelection { core.saveCheckpoint() }
        do {
            try await core.signOut(identity: identity)
            if core.identityRevision == identity + 1 {
                accountChanged(nil, queue: .empty, generation: identity + 1)
            }
        } catch is CancellationError {} catch {
            if epoch == sessionEpoch, identity == core.identityRevision { show(error) }
        }
    }

    private func accountChanged(_ account: Account?, queue announced: Queue, generation revision: Int64) {
        guard revision > observedIdentity, revision == core.identityRevision else { return }
        let oldIdentity = observedIdentity
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) { clearModernMedia(); modernRouteMutation = 0 }
        #endif
        observedIdentity = revision
        nativeVolumeTask?.cancel()
        reportSystemVolume()
        sessionEpoch &+= 1
        mixMemo = nil
        mixRevision &+= 1
        browseMemo = nil
        browseRevision &+= 1
        accountEpoch &+= 1
        feedbackSessionBeganAt = Date()
        queueIntent &+= 1
        recoveryTask?.cancel()
        resetPlayer(preserveRemotePresentation: false)
        if oldIdentity >= 0 {
            Task { [weak self] in
                guard let self else { return }
                await player.awaitControlDrain()
                core.releaseRetiredNativeMedia(oldIdentity)
            }
        }
        clearRemoteMix()
        remote = .empty
        clearRemoteDisplayClock()
        suppressedRemoteRoster = -1
        listening = .empty
        remoteArtwork = nil
        remoteArtworkResolved = true
        remoteArtTask?.cancel()
        nativeDirectiveTask?.cancel()
        currentDirectiveID = 0
        shelf.removeAll()
        artworkRequests.values.forEach { $0.cancel() }
        artworkRequests.removeAll()
        artCache.removeAllObjects()
        downloadTasks.values.forEach { $0.cancel() }
        downloadTasks.removeAll()
        downloadedIDs.removeAll()
        downloadedCollectionIDs.removeAll()
        pins = []
        sectionTokens = []
        offlineLibrary = nil
        offlineFailure = nil
        offlineRevision &+= 1
        pendingTransfers = []
        storage = nil
        importProgress = nil
        appliedSettings = [:]
        downloadProgress.removeAll()
        favoriteOverrides.removeAll()
        deletedCatalogTrackIDs.removeAll()
        queue = announced

        guard let account else {
            phase = .signedOut
            return
        }
        appearance = core.setting("general.theme") ?? "system"
        loadAppliedSettings()
        transitionMode = core.transitionConfiguration()
        refreshLibraryChoices()
        phase = .signedIn(account)

        // KMP emits the new identity before local cache I/O. Ask its idempotent
        // recovery lane to finish once per observed revision, including when a
        // sign-in caller was cancelled after the Keychain commit.
        let expectedIntent = queueIntent
        recoveryTask = Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await core.restore()
                let downloads = try await core.collection(.downloaded, start: 0, limit: .max)
                guard !Task.isCancelled, observedIdentity == revision, core.identityRevision == revision else { return }
                if !downloads.isEmpty || downloadedIDs.isEmpty {
                    downloadedIDs = Set(downloads.map(\.id))
                    shelf[.downloaded] = .loaded(downloads)
                }
                guard queueIntent == expectedIntent, player.snapshot.status == .idle, presentedItem == nil else { return }
                setQueueProjection(core.queue())
                refreshLibraryChoices()
                if let entry = queue.current {
                    let saved = core.checkpoint()
                    currentEntryID = entry.id
                    currentGeneration = saved.generation
                    presentedItem = entry.item
                    visibleElapsed = saved.position
                    playerState = PlaybackSnapshot(status: .paused, position: saved.position, duration: entry.item.duration,
                                                   outputQuiescent: true, elapsedKnown: true)
                    prepareCurrentArtwork(for: entry.item, epoch: playerEpoch)
                    prefetchLyrics()
                }
            } catch is CancellationError {} catch {
                if observedIdentity == revision, core.identityRevision == revision { show(error) }
            }
        }
    }

    /// A queue notification is a projection, never an audio command. In particular a new
    /// selection published by Kotlin cannot change the visible playing occurrence before its
    /// native directive or load ticket takes ownership. No pause/seek/artwork/clock changes.
    private func applyQueueStructure(_ candidate: Queue) {
        guard case .signedIn = phase, let stamp = candidate.stamp, stamp.owner == observedIdentity,
              core.identityRevision == stamp.owner, candidate.currentID == currentEntryID,
              stamp.generation == currentGeneration || (currentEntryID == nil && presentedItem == nil) else { return }
        let live = core.queue()
        guard live.stamp == stamp else { return } // a later command or account may have won the race
        if let accepted = queue.stamp, accepted.owner == stamp.owner, accepted.revision >= stamp.revision { return }
        setQueueProjection(live)
        updateMediaCommands()
    }

    /// The queue may have been edited again while an accepted selection was reaching the
    /// renderer. Adopt the newest structure of *that same occurrence*, not a newer selection.
    private func queueForSelection(_ selected: Queue) -> Queue {
        guard let ticket = selected.stamp, ticket.owner == observedIdentity,
              core.identityRevision == ticket.owner else { return selected }
        let live = core.queue()
        guard let stamp = live.stamp, stamp.owner == ticket.owner, stamp.generation == ticket.generation,
              stamp.revision >= ticket.revision, live.currentID == selected.currentID else { return selected }
        return live
    }

    // MARK: - Library and catalog

    private func catalogChanged(identity: Int64, revision: Int64) {
        guard observedIdentity == identity, core.identityRevision == identity, revision > catalogVersion else { return }
        // No network re-fetch: Kotlin has already committed the new immutable projection.
        // An in-flight first load owns its own response; ready shelves only are replaced here.
        let visibleSlices = shelf.compactMap { entry -> CollectionKind? in
            guard entry.key != .downloaded, case .loaded = entry.value else { return nil }
            return entry.key
        }
        guard let slices = core.projectCatalog(visibleSlices, identity: identity, revision: revision) else { return }
        for (kind, items) in slices { shelf[kind] = .loaded(items) }
        refreshLibraryChoices()
        catalogVersion = revision
    }

    func dismissNotice() { notice = nil }
    func show(_ error: Error) { notice = message(error) }

    func load(_ kind: CollectionKind, refresh: Bool = false, forceCatalog: Bool = true) async {
        if refresh == false {
            switch shelf[kind] {
            case .loading, .loaded: return
            default: break
            }
        }
        let epoch = sessionEpoch
        shelf[kind] = .loading
        do {
            if refresh && forceCatalog && kind != .downloaded { try await core.refreshCatalog(force: true) }
            let items = try await core.collection(kind, start: 0, limit: .max)
            guard epoch == sessionEpoch else { return }
            shelf[kind] = .loaded(items)
            refreshLibraryChoices()
            if kind == .downloaded {
                downloadedIDs = Set(items.map(\.id))
                downloadedCollectionIDs = core.downloadedCollectionIDs(identity: observedIdentity)
            }
        } catch is CancellationError {
            if epoch == sessionEpoch { shelf[kind] = .idle }
        } catch {
            if epoch == sessionEpoch { shelf[kind] = .failed(message(error)) }
        }
    }


    func refreshLibraryChoices() {
        let state = core.libraryShelves()
        pins = state.pins
        sectionTokens = state.sections
    }

    @discardableResult
    func setLibrarySections(_ sections: [CollectionKind], order: [CollectionKind]? = nil) async -> Bool {
        let epoch = sessionEpoch
        do {
            let full = order ?? (sections + librarySectionOrder.filter { !sections.contains($0) })
            guard full.count == Set(full).count, Set(full) == Set(ordinaryShelves), Set(sections).isSubset(of:Set(full)) else { return false }
            let others = sectionTokens.filter { token in !ordinaryShelves.contains(where:{ Self.libraryKind(token) == $0 }) }
            let tokens = full.map { (sections.contains($0) ? "" : "-") + "route:" + ($0 == .recentlyAdded ? "recent" : $0.rawValue) }
            try await core.saveLibraryShelves(others + tokens)
            guard epoch == sessionEpoch else { return false }
            refreshLibraryChoices()
            return true
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
        return false
    }

    @discardableResult
    func setOfflineLibrarySections(_ visible: [CollectionKind], order: [CollectionKind]) async -> Bool {
        let epoch=sessionEpoch, identity=observedIdentity
        guard identity >= 0, identity == core.identityRevision,
              Set(order) == Set(offlineLibraryShelves), order.count == Set(order).count,
              Set(visible).isSubset(of:Set(order)) else {return false}
        let value=order.map {(visible.contains($0) ? "" : "-") + $0.rawValue}.joined(separator:",")
        do {
            try await core.setAccountSetting("library.offlineSections",value:value,identity:identity)
            guard epoch==sessionEpoch, identity==core.identityRevision else {return false}
            loadAppliedSettings()
            return true
        } catch is CancellationError {} catch {if epoch==sessionEpoch {show(error)}}
        return false
    }

    func editPins(order: [String], removing: Set<String> = [], expectedOrder: [String]) async -> Bool {
        let epoch = sessionEpoch
        do {
            try await core.editPinnedItems(order: order, removing: removing.sorted(), expectedOrder: expectedOrder)
            guard epoch == sessionEpoch else { return false }
            refreshLibraryChoices()
            return true
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
        return false
    }


    func togglePin(_ item: Item) {
        let next = !isPinned(item), epoch = sessionEpoch
        reportOperation {
            guard epoch == self.sessionEpoch else { return }
            try await self.core.setPinned(item, pinned: next)
            if epoch == self.sessionEpoch { self.refreshLibraryChoices() }
        }
    }

    func hideRecommendation(_ item: Item) {
        reportOperation {
            try await self.core.suggestLess(item)
            await self.load(.recommendations, refresh: true)
        }
    }

    @ObservationIgnored private var mixMemo: (epoch: UInt64, value: [BrowseMix])?
    @ObservationIgnored private var mixRevision: UInt64 = 0
    func browseMixes(refresh: Bool = false) async throws -> [BrowseMix] {
        let epoch = sessionEpoch
        if refresh { mixRevision &+= 1; mixMemo = nil }
        if let memo = mixMemo, memo.epoch == epoch { return memo.value }
        let revision = mixRevision
        let value = try await core.browseMixes()
        guard !Task.isCancelled, epoch == sessionEpoch, revision == mixRevision else { throw CancellationError() }
        mixMemo = (epoch, value)
        return value
    }

    @ObservationIgnored private var browseMemo: (epoch: UInt64, catalog:Int64, value: BrowseDiscovery)?
    @ObservationIgnored private var browseRevision: UInt64 = 0

    func browseDiscovery(refresh: Bool = false) async throws -> BrowseDiscovery {
        let epoch = sessionEpoch
        if refresh { browseRevision &+= 1; browseMemo = nil }
        if let memo = browseMemo, memo.epoch == epoch,memo.catalog == catalogVersion { return memo.value }
        let version=catalogVersion
        let revision = browseRevision
        let value = try await core.browseDiscovery()
        guard !Task.isCancelled, epoch == sessionEpoch, revision == browseRevision,version == catalogVersion else { throw CancellationError() }
        browseMemo = (epoch, version, value)
        return value
    }

    func catalogDetail(_ id: String,offline: Bool = false) async throws -> CatalogDetail {
        let epoch = sessionEpoch
        let result = try await core.catalogDetail(id,offline:offline)
        guard !Task.isCancelled, epoch == sessionEpoch, observedIdentity == core.identityRevision else { throw CancellationError() }
        if result.item.kind == .album || result.item.kind == .playlist {
            downloadedCollectionIDs = core.downloadedCollectionIDs(identity: observedIdentity)
        }
        return result
    }

    func artistSongPage(for artist: Item, start: Int, count: Int = 100) async throws -> ArtistSongPage {
        let epoch = sessionEpoch
        guard artist.kind == .artist, artist.allowsServerActions,
              (0...10_000).contains(start), (1...100).contains(count) else { throw BellScreenError.unavailable }
        let result = try await core.artistSongPage(artistID:artist.id,start:start,count:count)
        guard !Task.isCancelled, epoch == sessionEpoch else { throw CancellationError() }
        return result
    }

    func artistQueue(for artist: Item) async throws -> [Item] {
        let epoch = sessionEpoch
        var items: [Item] = [], seen = Set<String>()
        while true {
            let before = items.count
            let page = try await artistSongPage(for:artist,start:before,count:min(100,max(1,10_000-before)))
            guard !Task.isCancelled, epoch == sessionEpoch else { throw CancellationError() }
            for item in page.items {
                guard seen.insert(item.id).inserted else {
                    throw BellScreenError.other(String(localized:"The artist’s song list changed while loading. Try again."))
                }
                items.append(item)
            }
            if items.count > 10_000 {
                throw BellScreenError.other(String(localized:"There are more songs than this queue can hold. Pick songs in the list instead."))
            }
            if !page.hasNextPage { return items }
            guard items.count > before else { throw BellScreenError.badResponse }
        }
    }

    func playArtistQueue(_ artist: Item) async throws {
        let epoch = sessionEpoch, intent = queueIntent, playback = playRequestRevision
        let target = remoteTargetID, group = listening.group?.id, current = displayItem?.id
        let tracks = try await artistQueue(for:artist)
        guard !Task.isCancelled, epoch == sessionEpoch, intent == queueIntent, playback == playRequestRevision,
              target == remoteTargetID, group == listening.group?.id, current == displayItem?.id else {
            throw CancellationError()
        }
        guard let first = tracks.first else { throw BellScreenError.other(String(localized:"No Songs from This Artist")) }
        play(tracks,starting:first,selectedIndex:0)
    }

    func renamePlaylist(_ item: Item, to name: String) async throws {
        try await core.renamePlaylist(item, name: name)
        await load(.playlists, refresh: true)
    }

    func setPlaylistCover(_ item: Item, jpeg: Data) async throws {
        try await core.setPlaylistCover(item, jpeg: jpeg)
        artCache.removeAllObjects()
        await load(.playlists, refresh: true)
    }

    func deleteCollection(_ item: Item) async throws {
        let epoch = sessionEpoch, owner = observedIdentity
        guard owner >= 0, core.identityRevision == owner, item.allowsServerActions, !item.offlineCatalog,
              item.kind == .album || item.kind == .playlist else { throw BellScreenError.unavailable }
        try await core.deleteCollection(item,identity:owner)
        guard epoch == sessionEpoch, owner == core.identityRevision else { throw CancellationError() }
        let kind:CollectionKind = item.kind == .album ? .albums : .playlists
        if case .loaded(let entries) = shelf[kind] { shelf[kind] = .loaded(entries.filter { $0.id != item.id }) }
        await load(kind,refresh:true)
        guard epoch == sessionEpoch, owner == core.identityRevision else { return }
        refreshLibraryChoices()
    }

    func deleteTrack(_ item: Item) async throws {
        let epoch=sessionEpoch, identity=observedIdentity
        guard identity >= 0,identity==core.identityRevision,item.kind == .track,item.canDeleteFromLibrary,
              !item.offlineCatalog,item.allowsServerActions,!deletedCatalogTrackIDs.contains(item.id)
        else {throw BellScreenError.unavailable}
        try await core.deleteTrack(item,identity:identity)
        guard epoch==sessionEpoch,identity==core.identityRevision else {throw CancellationError()}
        deletedCatalogTrackIDs.insert(item.id)
        for (kind,state) in shelf {
            if kind != .downloaded, case .loaded(let items)=state {shelf[kind] = .loaded(items.filter {$0.id != item.id})}
        }
        refreshLibraryChoices()
        offlineRevision &+= 1
        do {try await core.refreshCatalog(force:true)} catch is CancellationError {throw CancellationError()} catch {if epoch==sessionEpoch {show(error)}}
    }

    func searchHistory() async -> [Item] { (try? await core.searchHistory()) ?? [] }
    func clearRecentSearches(_ items: [Item],owner: Int) async {
        for item in items {
            guard owner == accountEpoch, !Task.isCancelled else { return }
            do { try await core.updateSearchHistory(item,remember:false) }
            catch { if owner == accountEpoch { show(error) }; return }
        }
    }
    func rememberSearch(_ item: Item, keep: Bool) {
        reportOperation { try await self.core.updateSearchHistory(item, remember: keep) }
    }

    func refreshOffline() async {
        let epoch = sessionEpoch, revision = offlineRevision
        offlineRequest &+= 1
        let request = offlineRequest
        offlineFailure = nil
        do {
            let library = try await core.offlineShelves()
            try Task.checkCancellation()
            let pending = try await core.pendingDownloads()
            try Task.checkCancellation()
            let used = try await core.storageUsage()
            guard epoch == sessionEpoch, revision == offlineRevision, request == offlineRequest,
                  !Task.isCancelled else { return }
            offlineLibrary = library
            pendingTransfers = pending
            storage = used
            downloadedIDs = Set(library.songs.map(\.id))
            downloadedCollectionIDs = core.downloadedCollectionIDs(identity: observedIdentity)
        } catch is CancellationError {} catch {
            if epoch == sessionEpoch, revision == offlineRevision, request == offlineRequest, !Task.isCancelled {
                offlineFailure = message(error)
            }
        }
    }

    func clearStreamingCache() async {
        let epoch = sessionEpoch, identity = observedIdentity
        guard identity >= 0, identity == core.identityRevision else { return }
        do {
            try await core.clearStreamingCache(identity: identity)
            guard epoch == sessionEpoch else { return }
            offlineRevision &+= 1
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
    }

    func clearArtworkCache() async {
        let epoch = sessionEpoch
        do {
            try await core.clearArtworkCache()
            guard epoch == sessionEpoch else { return }
            artCache.removeAllObjects()
            offlineRevision &+= 1
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
    }

    func importAudio(_ url: URL) async {
        let epoch = sessionEpoch
        guard importProgress == nil, url.isFileURL else { return }
        importProgress = 0
        defer { if epoch == sessionEpoch { importProgress = nil } }
        do {
            _ = try await core.importAudio(url) { [weak self] part, total in
                guard let self, epoch == sessionEpoch, total > 0 else { return }
                importProgress = min(1,max(0,Double(part)/Double(total)))
            }
            guard epoch == sessionEpoch else { return }
            offlineRevision &+= 1
            await load(.downloaded, refresh: true)
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
    }

    func downloadWholeCollection(_ item: Item) {
        let epoch = sessionEpoch
        guard downloadProgress[item.id] == nil else { return }
        downloadProgress[item.id] = 0
        downloadTasks[item.id] = Task { [weak self] in
            guard let self else { return }
            defer {
                if epoch == sessionEpoch {
                    downloadProgress.removeValue(forKey: item.id)
                    downloadTasks.removeValue(forKey: item.id)
                    offlineRevision &+= 1
                }
            }
            do {
                try await core.downloadCollection(item) { [weak self] part, total in
                    guard let self, epoch == sessionEpoch, total > 0 else { return }
                    downloadProgress[item.id] = min(1,max(0,Double(part)/Double(total)))
                }
                if epoch == sessionEpoch { await load(.downloaded, refresh: true) }
            } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
        }
    }

    // Process-local explicit confirmation of one Bluetooth media destination.
    // A2DP on its own cannot distinguish a headphone from a speaker.
    private(set) var confirmedBluetoothHeadphoneUID: String?
    private(set) var headphoneTrackingEnabled = UserDefaults.standard.bool(forKey:"bell.ios.headphoneTracking")
    func confirmCurrentBluetoothHeadphones(_ confirmed: Bool, expectedUID:String) {
        let ports=AVAudioSession.sharedInstance().currentRoute.outputs
        guard ports.count == 1,let port=ports.first,port.portType == .bluetoothA2DP,port.uid == expectedUID else {return}
        confirmedBluetoothHeadphoneUID=confirmed ? port.uid:nil
        loadAppliedSettings()
    }
    func setHeadphoneTrackingEnabled(_ enabled: Bool) {
        headphoneTrackingEnabled=enabled
        UserDefaults.standard.set(enabled,forKey:"bell.ios.headphoneTracking")
        loadAppliedSettings()
    }

    func loadAppliedSettings() {
        nativeSettings = core.settings()
        appliedSettings = Dictionary(uniqueKeysWithValues: nativeSettings.map { item in
            (item.key, core.setting(item.key) ?? item.defaultValue)
        })
        applyAudioSettings()
    }

    private func setQueueProjection(_ value: Queue) {
        let old = queue.entries.map { $0.item.albumLink?.id }
        queue=value
        if old != value.entries.map({ $0.item.albumLink?.id }) { applyAudioSettings() }
    }

    private func applyAudioSettings() {
        let room = Int(appliedSettings["audio.spatialAudio.roomStrength"] ?? "") ?? 0
        let albumIDs=queue.entries.map { $0.item.albumLink?.id }
        let albumMode:Bool
        switch appliedSettings["audio.soundCheckMode"] {
        case "album": albumMode=true
        case "track": albumMode=false
        default:
            if let first=albumIDs.first ?? nil,!first.isEmpty,albumIDs.count>1 {
                albumMode=albumIDs.allSatisfy {$0==first}
            } else {albumMode=false}
        }
        player.applyLocalAudio(BellLocalAudioPreferences(
            equalizer: BellEqualizerProfile.packed(appliedSettings["audio.equalizer.profile"] ?? "flat",
                                                   enabled: appliedSettings["audio.equalizer.enabled"] == "true"),
            soundCheck: appliedSettings["audio.soundCheck"] == "true",
            albumGain: albumMode,
            wiredSpatial: appliedSettings["audio.spatialAudio.enabled"] == "true",
            confirmedBluetoothUID: confirmedBluetoothHeadphoneUID,headTracking: headphoneTrackingEnabled,
            roomStrength: Float(min(100, max(0, room))) / 100))
    }

    func setNativeSetting(_ key: String, value: String) {
        guard let definition = nativeSettings.first(where: { $0.key == key }) else { return }
        let epoch = sessionEpoch
        let identity = observedIdentity
        if definition.accountScoped && (identity != core.identityRevision || identity < 0) { return }
        reportOperation {
            if definition.accountScoped {
                guard epoch == self.sessionEpoch, identity == self.core.identityRevision else { throw CancellationError() }
                try await self.core.setAccountSetting(key, value: value, identity: identity)
                guard epoch == self.sessionEpoch, identity == self.core.identityRevision else { return }
            } else {
                try await self.core.setSetting(key, value: value)
            }
            // Always reread the complete current scope; never reuse previous account values.
            self.loadAppliedSettings()
            if key == "data.streamingCache", epoch == self.sessionEpoch { self.offlineRevision &+= 1 }
        }
    }

    func search(_ term: String) async throws -> [Item] {
        let term = term.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !term.isEmpty else { return [] }
        let epoch = sessionEpoch
        let result = try await core.search(term)
        guard epoch == sessionEpoch else { throw CancellationError() }
        return result
    }

    func detail(_ key: DetailKey) async throws -> [Item] {
        let epoch = sessionEpoch
        let result = try await core.detail(key, start: 0, limit: .max)
        guard epoch == sessionEpoch else { throw CancellationError() }
        return result
    }

    func lyrics(for item: Item, translation: String?) async throws -> Lyrics? {
        let epoch = sessionEpoch
        let result: Lyrics?
        if translation == nil, item.id == presentedItem?.id, let occurrence = currentEntryID {
            let key = LyricsKey(session: epoch, occurrence: occurrence, item: item.id)
            let owned = currentLyricsFetch?.key == key ? currentLyricsFetch : nil
            if let owned {
                do { result = try await owned.task.value }
                catch {
                    if currentLyricsFetch?.key == key { currentLyricsFetch = nil }
                    throw error
                }
            } else {
                result = try await core.lyrics(for: item, translation: nil)
            }
        } else {
            result = try await core.lyrics(for: item, translation: translation)
        }
        guard !Task.isCancelled, epoch == sessionEpoch, item.id == displayItem?.id else { throw CancellationError() }
        return result
    }

    func catalogLyrics(for item: Item) async throws -> Lyrics? {
        let epoch = sessionEpoch
        if item.id == displayItem?.id {
            // Reuse a current-track prefetch, unless playback changed during the read.
            do { return try await lyrics(for: item, translation: nil) }
            catch is CancellationError {
                guard !Task.isCancelled, epoch == sessionEpoch else { throw CancellationError() }
            }
        }
        let result = try await core.lyrics(for: item, translation: nil)
        guard !Task.isCancelled, epoch == sessionEpoch else { throw CancellationError() }
        return result
    }

    // MARK: - Foreground, lyrics and artwork

    func setSceneActive(_ active: Bool) {
        if !active { clearRemoteMix() }
        guard sceneActive != active else { return }
        sceneActive = active
        if !active { nativeVolumeTask?.cancel() }
        core.setForeground(active)
        if active { reportSystemVolume() }
        if active {
            prefetchLyrics()
            if let ticket = preparedTransition { fetchTransitionArt(ticket) }
        }
        else {
            currentLyricsFetch?.task.cancel()
            currentLyricsFetch = nil
            transitionArtTask?.cancel()
            transitionArtTask = nil
        }
        // The publisher must observe foreground loss even when playback state
        // has not changed. The next foreground entry may request system primary.
        refreshNowPlaying()
    }

    private func prefetchLyrics() {
        guard sceneActive, core.supportsLyrics, let occurrence = currentEntryID, let item = presentedItem else { return }
        let key = LyricsKey(session: sessionEpoch, occurrence: occurrence, item: item.id)
        if currentLyricsFetch?.key == key { return }
        currentLyricsFetch?.task.cancel()
        let core = core
        let task = Task(priority: .utility) { try await core.lyrics(for: item, translation: nil) }
        currentLyricsFetch = LyricsFetch(key: key, task: task)
    }

    func image(for item: Item, pixels: Int, artistLogo: Bool = false, artistBackdrop: Bool = false) async -> UIImage? {
        let epoch = sessionEpoch
        let size = min(max(pixels, 64), 1000)
        let key = "\(epoch)/\(item.offlineCatalog ? "local" : "normal")/\(item.id)/\(artistLogo ? "logo" : (artistBackdrop ? "backdrop" : "primary"))/\((artistLogo ? item.logoTag : (artistBackdrop ? item.backdropTag : item.artworkKey)) ?? "")/\(size)"
        if let hit = artCache.object(forKey: key as NSString) { return hit }
        let job: Task<BellArtworkDecoder.Payload?, Never>
        if let existing = artworkRequests[key] { job = existing }
        else {
            job = Task { [weak self] in
                guard let self else { return nil }
                let data: Data?
                if artistLogo { data = try? await core.artistLogo(for:item,pixels:size) }
                else if artistBackdrop { data = try? await core.artistBackdrop(for:item,pixels:size) }
                else { data = try? await core.artwork(for:item,pixels:size) }
                guard let data,
                      !Task.isCancelled else { return nil }
                let decoded = await Task.detached(priority: .utility) { BellArtworkDecoder.decode(data, limit: size) }.value
                return decoded
            }
            artworkRequests[key] = job
        }
        let payload = await job.value
        artworkRequests.removeValue(forKey: key)
        guard epoch == sessionEpoch, let payload else { return nil }
        if let hit = artCache.object(forKey: key as NSString) { return hit }
        let image = UIImage(cgImage: payload.image)
        artCache.setObject(image, forKey: key as NSString, cost: payload.image.bytesPerRow * payload.image.height)
        return image
    }



    // MARK: - Queue and playback commands

    func play(_ items: [Item], starting item: Item, selectedIndex: Int? = nil) {
        guard canQueue(item) else { return }
        let tracks = items.filter { canQueue($0) }
        let start: Int
        if let selectedIndex {
            guard items.indices.contains(selectedIndex), items[selectedIndex].id == item.id,
                  items[selectedIndex].kind == .track else { return }
            start = items[..<selectedIndex].reduce(into: 0) { if canQueue($1) { $0 += 1 } }
        } else {
            guard let first = tracks.firstIndex(where: { $0.id == item.id }) else { return }
            start = first
        }
        playRequestRevision &+= 1
        if listening.group != nil {
            reportOperation { try await self.core.listeningQueue(tracks, start: start, position: 0) }
        } else if let id = remoteTargetID {
            reportOperation { try await self.core.remotePlay(device: id, items: tracks, start: start, mode: .play) }
        } else {
            runPlayback { try await self.core.replaceQueue(with: tracks, startIndex: start) }
        }
    }

    func choose(entryID: String) {
        if let group = listening.group?.id {
            let owner = observedIdentity
            guard owner == core.identityRevision, queue.stamp?.owner == owner,
                  remoteTargetID == nil, !listening.busy,
                  let itemID = queue.entries.first(where: { $0.id == entryID })?.item.id
            else { show(BellScreenError.unavailable); return }
            reportOperation {
                guard self.observedIdentity == owner, self.core.identityRevision == owner,
                      self.listening.group?.id == group, self.remoteTargetID == nil,
                      !self.listening.busy else { return }
                try await self.core.selectListeningEntry(entryID, itemID: itemID, group: group, owner: owner)
            }
        } else if let id = remoteTargetID {
            reportOperation { try await self.core.remoteJump(device: id, entry: entryID) }
        } else {
            runPlayback { try await self.core.select(entryID: entryID) }
        }
    }

    func step(_ delta: Int) {
        if routeControl(delta < 0 ? .previous : .next) { return }
        guard (delta < 0 && previousAvailable) || (delta > 0 && queue.nextAvailable) else { return }
        runPlayback { try await self.core.step(delta) }
    }


    func enqueue(_ item: Item, next: Bool) async {
        let epoch=sessionEpoch
        do {try await enqueueChecked(item,next:next)}
        catch is CancellationError {} catch {if epoch==sessionEpoch {show(error)}}
    }

    /// Sequential multi-selection can stop at the first failed admission without
    /// replaying songs already accepted on a previous attempt.
    func enqueueChecked(_ item:Item,next:Bool) async throws {
        guard canQueue(item), !next || canInsertNext else {throw BellScreenError.unavailable}
        queueIntent &+= 1
        let epoch = sessionEpoch
        if let id = remoteTargetID {
            let mode: RemoteInsert = next ? .next : .last
            try await core.remotePlay(device: id, items: [item], start: 0, mode: mode)
            guard epoch==sessionEpoch else {throw CancellationError()}
            return
        }
        let result=try await core.enqueue(item,next:next)
        guard epoch==sessionEpoch else {throw CancellationError()}
        applyQueueStructure(result)
    }

    private func routeControl(_ command: RemoteControl, position: TimeInterval = 0) -> Bool {
        if listening.group != nil {
            reportOperation { try await self.core.listeningControl(command.groupCommand, position: position) }
            return true
        }
        if let id = remoteTargetID {
            // Old roster/hydration notifications may arrive after a local
            // remote command. Freeze that visual clock until a fresh receipt.
            suppressedRemoteRoster=outputDevice?.rosterStampMs ?? -1
            remoteClock?.invalidate()
            remoteClockSample=nil
            remoteClockRevision &+= 1
            reportOperation { try await self.core.remoteTransport(device: id, command: command, position: position) }
            return true
        }
        return false
    }

    private func reportOperation(_ work: @escaping @MainActor () async throws -> Void) {
        let epoch = sessionEpoch, identity = observedIdentity
        Task { [weak self] in
            guard let self, epoch == sessionEpoch, identity == core.identityRevision else { return }
            do { try await work() }
            catch is CancellationError {} catch {
                if epoch == sessionEpoch, identity == core.identityRevision { show(error) }
            }
        }
    }


    func toggleShuffle() { editQueue { try await self.core.shuffleQueue() } }
    func cycleRepeat() { editQueue { try await self.core.repeatQueue() } }
    func setAutoPlay(_ enabled: Bool) { editQueue { try await self.core.setAutoPlay(enabled) } }
    func clearConfirmedQueue(history: Bool, stamp: Queue.Stamp, group: String?, groupEpoch: Int64, occurrence: String?) {
        guard stamp.owner == observedIdentity, queue.stamp == stamp, remoteTargetID == nil else { return }
        editQueue {
            guard self.queue.stamp == stamp, self.queue.currentID == occurrence, self.listening.group?.id == group,
                  self.listening.confirmationEpoch == groupEpoch, self.remoteTargetID == nil, !self.listening.busy else { throw CancellationError() }
            return try await self.core.clearConfirmedQueue(history: history, stamp: stamp, group: group, groupEpoch: groupEpoch, occurrence: occurrence)
        }
    }

    private func editQueue(_ work: @escaping @MainActor () async throws -> Queue) {
        queueIntent &+= 1
        let identity = sessionEpoch, attempt = queueIntent
        reportOperation {
            let updated = try await work()
            guard self.sessionEpoch == identity, self.queueIntent == attempt else { return }
            self.applyQueueStructure(updated)
        }
    }

    func createStation(_ seed: Item) {
        startIfNeeded { try await self.core.createStation(seed) }
    }

    func playHistory(_ id: String) {
        startIfNeeded { try await self.core.playHistory(id) }
    }

    private func startIfNeeded(afterEOF: Bool = false, _ work: @escaping @MainActor () async throws -> QueueSelection?) {
        queueIntent &+= 1
        let attempt = queueIntent, identity = sessionEpoch, previous = playerEpoch
        // Never stop the outgoing renderer while creating a station or
        // returning a nil/no-reload result. This also preserves its checkpoint.
        Task { [weak self] in
            guard let self else { return }
            do {
                let choice = try await work()
                guard identity == sessionEpoch, attempt == queueIntent, previous == playerEpoch else { return }
                if let choice { runPlayback(reportPreviousPause: !afterEOF) { choice } }
                else {
                    applyQueueStructure(core.queue())
                    if afterEOF { deactivateAudio() }
                    refreshNowPlaying()
                }
            } catch is CancellationError {} catch {
                guard identity == sessionEpoch, attempt == queueIntent, previous == playerEpoch else { return }
                if afterEOF { deactivateAudio() }
                if let kind = error as? BellScreenError, case .queueEnd = kind { return }
                show(error)
            }
        }
    }

    // MARK: - Remote devices and listening groups

    func setCatalogVisible(_ visible: Bool) { core.showCatalog(visible) }

    func setRemoteBrowserVisible(_ visible: Bool) { core.showRemoteBrowser(visible) }
    func refreshRemoteDevices() async {
        do { try await core.refreshRemoteDevices() }
        catch is CancellationError {} catch { show(error) }
    }
    private struct RemoteOutputContact: Equatable {
        let epoch: UInt64
        let route: String?
        let group: String?
        let item: String?
        let occurrence: String?
        let generation: Int64
        let revision: Int64
        let queueIntent: UInt64
        let transportIntent: UInt64
    }

    private var remoteOutputContact: RemoteOutputContact {
        .init(epoch:sessionEpoch, route:remoteTargetID, group:listening.group?.id,
              item:displayItem?.id, occurrence:remoteTargetID == nil ? queue.currentID:outputDevice?.playingEntryID,
              generation:currentGeneration, revision:currentTransportRevision,
              queueIntent:queueIntent, transportIntent:transportIntent)
    }

    func selectRemoteDevice(_ device: RemoteDevice?) {
        guard listening.group == nil, !listening.busy, !remote.transferBusy else { return }
        let contact = remoteOutputContact
        reportOperation {
            guard self.remoteOutputContact == contact,
                  self.listening.group == nil, !self.listening.busy, !self.remote.transferBusy,
                  device == nil || self.remote.outputs.contains(where: { $0.id == device?.id }) else { return }
            // KMP now treats a capable live-device pick as a verified transfer.
            // Publish the most recent confirmed native sample before it takes
            // the outgoing checkpoint, not the extrapolated UI clock.
            if self.playerState.status == .playing && self.wantsPlayback {
                self.reportCurrent(paused: false)
            }
            if device?.id != self.remoteTargetID { self.stopSinging() }
            self.beginModernRouteMutation()
            defer { self.finishModernRouteMutation(contactEpoch: contact.epoch) }
            try await self.core.selectRemoteDevice(device?.id)
        }
    }
    func canMovePlayback(to destination: RemoteDevice) -> Bool {
        guard listening.group == nil, !listening.busy, !remote.transferBusy,
              remote.outputs.contains(where: { $0.id == destination.id && $0.supportsBellHandoff }) else { return false }
        // A previous control-only selection can still point at an idle target.
        // Prefer the actual audible local renderer, even if that same target
        // is currently highlighted in the device list.
        if wantsPlayback && playerState.status == .playing && presentedThisSelection {
            return presentedItem?.allowsServerActions == true && lastPresented != nil &&
                player.snapshot.nativeBuffering != true
        }
        guard destination.id != remoteTargetID, let source = outputDevice else { return false }
        return source.supportsBellHandoff && source.item != nil && !source.paused
    }

    func transferPlayback(_ device: RemoteDevice?) {
        guard listening.group == nil, !listening.busy, !remote.transferBusy else { return }
        let contact = remoteOutputContact
        if let device {
            guard canMovePlayback(to: device) else { return }
        } else { guard remote.canReturn || remote.canTakeHere else { return } }
        reportOperation {
            guard self.remoteOutputContact == contact, self.listening.group == nil,
                  !self.listening.busy, !self.remote.transferBusy else { return }
            if let device {
                guard self.canMovePlayback(to: device) else { return }
            } else { guard self.remote.canReturn || self.remote.canTakeHere else { return } }
            if self.playerState.status == .playing && self.wantsPlayback {
                self.reportCurrent(paused: false)
            }
            self.stopSinging()
            self.beginModernRouteMutation()
            defer { self.finishModernRouteMutation(contactEpoch: contact.epoch) }
            try await self.core.transferListeningOutput(device?.id)
        }
    }

    private struct VolumeRequest:Equatable {
        var id:String
        var epoch:UInt64
        var percent:Int
    }
    @ObservationIgnored private var queuedVolume:VolumeRequest?
    @ObservationIgnored private var activeVolume:VolumeRequest?
    @ObservationIgnored private var volumeTask:Task<Void,Never>?
    func setRemoteVolume(_ device: RemoteDevice, _ value: Int) {
        guard remoteTargetID == device.id, outputDevice?.canSetVolume == true else {return}
        let request=VolumeRequest(id:device.id,epoch:sessionEpoch,percent:min(100,max(0,value)))
        if queuedVolume==request || (queuedVolume == nil && activeVolume==request) {return}
        queuedVolume=request
        guard volumeTask==nil else{return}
        volumeTask=Task { @MainActor [weak self] in
            guard let self else{return}
            defer {activeVolume=nil;volumeTask=nil}
            while let next=queuedVolume {
                queuedVolume=nil
                guard sessionEpoch==next.epoch,remoteTargetID==next.id,outputDevice?.canSetVolume==true else{continue}
                activeVolume=next
                do {try await core.remoteVolume(device:next.id,percent:next.percent)}
                catch is CancellationError {} catch {
                    if sessionEpoch==next.epoch, remoteTargetID==next.id {show(error)}
                }
                activeVolume=nil
                // Never submit overlapping commands. At most one latest drag value waits.
                try? await Task.sleep(for:.milliseconds(70))
            }
        }
    }
    func refreshListening() async {
        do { try await core.refreshListening() }
        catch is CancellationError {} catch { show(error) }
    }
    var isEnteringListening: Bool { listeningEntryPending }

    var canEnterListening: Bool {
        listening.supported && listening.group == nil && !listeningEntryPending &&
            !listening.busy && !remote.transferBusy
    }

    func createListening(_ name: String) {
        let title=name.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !title.isEmpty, title.count<=100 else{return}
        enterListening { try await self.core.createListening(title) }
    }

    func joinListening(_ id: String) {
        guard listening.groups.contains(where: { $0.id == id }) else {return}
        enterListening {
            guard self.listening.groups.contains(where:{ $0.id == id }) else {throw CancellationError()}
            try await self.core.joinListening(id)
        }
    }

    private func enterListening(_ work: @escaping @MainActor () async throws -> Void) {
        guard canEnterListening else { return }
        listeningEntryPending = true
        stopSinging()
        let epoch = sessionEpoch
        let contact = remoteOutputContact
        reportOperation {
            defer { if self.sessionEpoch == epoch { self.listeningEntryPending = false } }
            guard self.sessionEpoch == epoch else { throw CancellationError() }
            guard await self.player.vocalsAreNeutral() else {
                throw BellScreenError.other(String(localized: "Couldn’t reset vocals before entering the listening group."))
            }
            // Do not carry a local pitch DSP control into a group clock.
            guard await self.player.clearPlaybackPitch() else {
                throw BellScreenError.other(String(localized: "Couldn’t reset pitch before entering the listening group."))
            }
            guard self.sessionEpoch == epoch, self.remoteOutputContact == contact,
                  self.listening.supported, self.listening.group == nil,
                  !self.listening.busy, !self.remote.transferBusy else {throw CancellationError()}
            if self.playerState.status == .playing && self.wantsPlayback {
                self.reportCurrent(paused:false)
            }
            self.beginModernRouteMutation()
            let roleEpoch = self.sessionEpoch
            defer { self.finishModernRouteMutation(contactEpoch: roleEpoch) }
            try await work()
        }
    }
    func leaveListening(group: String, epoch: Int, groupEpoch: Int64) {
        let owner = observedIdentity
        guard epoch == accountEpoch, owner == core.identityRevision, listening.group?.id == group else { return }
        reportOperation {
            guard self.accountEpoch == epoch, self.listening.group?.id == group, groupEpoch > 0,
                  self.listening.confirmationEpoch == groupEpoch, !self.listening.busy else { return }
            try await self.core.leaveListening(group: group, owner: owner, groupEpoch: groupEpoch)
        }
    }

    func updateDeviceAppearance(deviceType: String, rotation: Int) {
        guard sceneActive else { return }
        core.updateDeviceAppearance(deviceType: deviceType, rotation: rotation)
    }

    private func clearRemoteDisplayClock() {
        remoteClock?.invalidate()
        if remoteClock != nil {remoteClockRevision &+= 1}
        remoteClock=nil;remoteClockOwner=nil;remoteClockSample=nil
    }

    private func refreshRemoteDisplayClock() {
        guard !remote.transferBusy,!remote.hasConnectionIssue,let target=outputDevice,
              let item=target.item,target.id==remoteTargetID,target.rosterStampMs>=0 else {
            clearRemoteDisplayClock();return
        }
        let owner=RemoteClockOwner(account:observedIdentity,device:target.id,item:item.id,occurrence:target.playingEntryID)
        if remoteClockOwner != owner {
            clearRemoteDisplayClock()
            suppressedRemoteRoster = -1
            remoteClockOwner=owner
            remoteClock=BellRemoteDisplayClock()
        }
        let mix=validDirectMix
        let seekAt=remote.seekRequestedAtMs
        let seekPosition=remote.seekPositionMs
        let freshSeek=seekAt>=0 && seekPosition>=0 && seekAt > suppressedRemoteRoster && seekAt != remoteClockSample?.seekAt
        if target.rosterStampMs<=suppressedRemoteRoster && !freshSeek {return}
        if target.rosterStampMs>suppressedRemoteRoster {suppressedRemoteRoster = -1}
        guard let position=mix.map({$0.outgoingMs}) ?? target.position.map({Int64(($0*1000).rounded())}) else {
            remoteClock?.invalidate();remoteClockSample=nil;remoteClockRevision &+= 1;return
        }
        let stamp=mix?.sampledAtMs ?? target.sampledAtMs
        guard stamp>=0 else{return}
        // A stale roster must not rewind a newer direct-mix packet.
        if let previous=remoteClockSample,stamp<previous.sampledAt,!freshSeek,!target.paused {return}
        let sample=RemoteClockSample(position:position,sampledAt:stamp,paused:target.paused,
            seekPosition:seekPosition,seekAt:seekAt,maxAge:mix==nil ? -1:600)
        if sample==remoteClockSample {return}
        remoteClockSample=sample
        remoteClock?.sample(positionMs:sample.position,sampledAt:sample.sampledAt,paused:sample.paused,
            seekPositionMs:sample.seekPosition,seekRequestedAtMs:sample.seekAt,maxAgeMs:sample.maxAge)
        remoteClockRevision &+= 1
    }

    private func reportSystemVolume() {
        guard observedIdentity >= 0 else { return }
        let value = AVAudioSession.sharedInstance().outputVolume
        guard value.isFinite, (0...1).contains(value) else { return }
        core.reportNativeVolume(identity: observedIdentity, percent: Int((value * 100).rounded()))
    }

    private func nativeVolumeDirective(_ event: NativeVolumeIntent) {
        nativeVolumeTask?.cancel()
        guard sceneActive, remoteTargetID == nil, !remote.transferBusy, observedIdentity == event.identity,
              core.isNativeVolumeIntentCurrent(event) else { return }
        nativeVolumeTask = Task { [weak self] in
            guard let self else { return }
            let stillCurrent: @MainActor () -> Bool = { [weak self] in
                guard let self else { return false }
                return !Task.isCancelled && sceneActive && remoteTargetID == nil && !remote.transferBusy &&
                    observedIdentity == event.identity && core.isNativeVolumeIntentCurrent(event)
            }
            await mediaSession.setSystemVolume(percent: event.percent, stillCurrent: stillCurrent)
            if stillCurrent() { reportSystemVolume() }
        }
    }

    private func remoteChanged(_ value: RemoteModelState) {
        let previous = outputDevice?.item
        let previousID = remoteTargetID
        let wasTransferring = remote.transferBusy
        remote = value
        if value.transferBusy || remoteTargetID != nil { nativeVolumeTask?.cancel() }
        if (value.transferBusy && !wasTransferring) || (remoteTargetID != nil && remoteTargetID != previousID) { stopSinging() }
        if let p = directMix { directMixChanged(p) }
        refreshRemoteDisplayClock()
        let currentID = remoteTargetID
        let item = outputDevice?.item
        if previous != item || previousID != currentID {
            remoteArtTask?.cancel()
            remoteArtwork = nil
            remoteArtworkResolved = item == nil
            if let item, let currentID {
                let epoch = sessionEpoch
                remoteArtTask = Task { [weak self] in
                    guard let self else { return }
                    let image = await image(for: item, pixels: 600)
                    guard !Task.isCancelled, sessionEpoch == epoch, remoteTargetID == currentID,
                          outputDevice?.item?.id == item.id else { return }
                    remoteArtwork = image
                    remoteArtworkResolved = true
                    refreshNowPlaying()
                }
            }
        }
        refreshNowPlaying()
    }

    private func nativeDirective(_ event: PlaybackDirective) {
        guard event.identity == core.identityRevision else { return }
        if event.command == .revoke {
            guard currentDirectiveID == event.id else { return }
            nativeDirectiveTask?.cancel()
            currentDirectiveID = 0
            resetPlayer()
            return
        }
        guard event.id > currentDirectiveID, core.directiveIsCurrent(event) else { return }
        nativeDirectiveTask?.cancel()
        playbackTask?.cancel()
        inPlaceSeekTask?.cancel()
        inPlaceSeekTask = nil
        pendingPausedSeek = nil
        verifiedPausedSeekRevision = nil
        currentDirectiveID = event.id
        nativeDirectiveTask = Task { [weak self] in
            guard let self, ownsDirective(event) else { return }
            var accepted = false
            do {
                switch event.command {
                case .load:
                    guard let selection = event.selection else { throw BellScreenError.playback }
                    let previousID = currentEntryID
                    playerEpoch &+= 1
                    transportIntent &+= 1
                    queueIntent &+= 1
                    interruptionPermit = nil
                    wantsPlayback = false
                    lastPresented = nil
                    presentedThisSelection = false
                    handledEOF = false
                    lastHeartbeat = nil
                    player.stop()
                    routeReprobePending = false
                    setQueueProjection(queueForSelection(selection.queue))
                    currentEntryID = selection.queue.currentID
                    currentGeneration = selection.generation
                    currentTransportRevision = selection.transportRevision
                    currentSeeking = .unknown
                    if previousID != selection.queue.currentID { visibleElapsed = nil }
                    let needsArtwork = presentedItem?.id != selection.item.id || currentArtwork == nil
                    presentedItem = selection.item
                    playerState = display(.loading, duration: selection.item.duration)
                    if needsArtwork { prepareCurrentArtwork(for: selection.item, epoch: playerEpoch) }
                    prefetchLyrics()
                    refreshNowPlaying()
                    // RemoteIO is opened by native admission; configure the host session first.
                    try activateAudio()
                    try await player.load(selection.stream, at: selection.position, duration: selection.item.duration,
                                          autostart: false, confirmPausedSeek: false)
                    guard ownsDirective(event), await player.waitUntilMediaReady(), ownsDirective(event) else {
                        throw BellScreenError.playback
                    }
                    if event.shouldPlay {
                        accepted = try await resumeDirective(event)
                    } else {
                        // This acknowledges decodable preroll only, not a new
                        // presentation time or an audible/persisted seek.
                        accepted = true
                        // A silent preroll must not retain an active session.
                        let quiet = await player.waitUntilOutputParked()
                        guard ownsDirective(event) else { return }
                        if quiet { deactivateAudio() }
                    }

                case .pause:
                    wantsPlayback = false
                    let quiet = await player.pause(emergency: false)
                    guard ownsDirective(event) else { return }
                    if quiet { deactivateAudio() }
                    accepted = quiet

                case .resume:
                    accepted = try await resumeDirective(event)

                case .stop:
                    resetPlayer()
                    let quiet = await player.pause(emergency: false)
                    guard ownsDirective(event) else { return }
                    if quiet { deactivateAudio() }
                    playerState = .idle
                    accepted = quiet

                case .revoke:
                    return
                }
            } catch is CancellationError { return }
            catch {
                if ownsDirective(event) {
                    BellPlaybackDiagnostics.failure(.directiveFailed, error: error)
                    if event.command == .load {
                        wantsPlayback = false
                        let quiet = await player.pause(emergency: false)
                        guard ownsDirective(event) else { return }
                        if quiet { releaseFailedNativeSource() }
                    }
                    show(error)
                }
            }
            if ownsDirective(event) {
                core.acknowledge(event, accepted: accepted)
                if accepted { currentDirectiveID = 0 }
            }
        }
    }

    private func ownsDirective(_ event: PlaybackDirective) -> Bool {
        !Task.isCancelled && event.id == currentDirectiveID && event.identity == core.identityRevision &&
            core.directiveIsCurrent(event)
    }

    private func resumeDirective(_ event: PlaybackDirective) async throws -> Bool {
        guard ownsDirective(event), !systemInterrupted else { return false }
        let epoch = playerEpoch
        try activateAudio()
        if routeReprobePending {
            let route = await player.reprobePausedRoute()
            guard ownsDirective(event), epoch == playerEpoch else { return false }
            guard route.reconfigured, route.outputQuiescent else {
                BellPlaybackDiagnostics.event(.routeReprobeFailed)
                if route.outputQuiescent { deactivateAudio() }
                return false
            }
            routeReprobePending = false
        }
        wantsPlayback = true
        guard player.resume() else { return false }
        let clock = ContinuousClock()
        let deadline = clock.now + .seconds(4)
        while ownsDirective(event), epoch == playerEpoch, clock.now < deadline {
            if player.snapshot.status == .playing, player.snapshot.presentation != nil { return true }
            if player.snapshot.status == .failed { return false }
            try await Task.sleep(for: .milliseconds(36))
        }
        return false
    }

    func remove(_ entry: Queue.Entry) async {
        guard entry.id != queue.currentID else { return }
        queueIntent &+= 1
        let epoch = sessionEpoch
        do {
            let result = try await core.remove(entryID: entry.id)
            if epoch == sessionEpoch { applyQueueStructure(result) }
        } catch is CancellationError {} catch {
            if epoch == sessionEpoch { show(error) }
        }
    }

    func move(entryID: String, to index: Int) async {
        queueIntent &+= 1
        let epoch = sessionEpoch
        do {
            let result = try await core.move(entryID: entryID, to: index)
            if epoch == sessionEpoch { applyQueueStructure(result) }
        } catch is CancellationError {} catch {
            if epoch == sessionEpoch { show(error) }
        }
    }

    private func runPlayback(autostart: Bool = true, reportPreviousPause: Bool = true, pausedSeek: Bool = false,
                             _ load: @escaping @MainActor () async throws -> QueueSelection) {
        stopSinging()
        queueIntent &+= 1
        transportIntent &+= 1
        let intent = transportIntent
        playbackTask?.cancel()
        inPlaceSeekTask?.cancel()
        inPlaceSeekTask = nil
        let previousEpoch = playerEpoch
        let session = sessionEpoch
        let waiting = pauseTask
        let previousEntry = currentEntryID
        interruptionPermit = nil
        if reportPreviousPause && playerState.status == .playing { reportCurrent(paused: false) }
        playbackTask = Task { [weak self] in
            guard let self else { return }
            var ownerEpoch = previousEpoch
            var hasStoppedOldProgram = false
            do {
                await waiting?.value
                try Task.checkCancellation()
                // Core may be waiting for C13 withdrawal or C11 promotion.
                // Keep the old graph running until the new selection is real.
                let selection: QueueSelection
                BellPlaybackDiagnostics.event(.ticketRequested)
                do {
                    selection = try await load()
                    BellPlaybackDiagnostics.event(.ticketReady)
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    BellPlaybackDiagnostics.failure(.ticketFailed, error: error)
                    throw error
                }
                try Task.checkCancellation()
                guard owns(ownerEpoch, session: session, intent: intent) else { return }
                wantsPlayback = autostart
                playerEpoch &+= 1
                ownerEpoch = playerEpoch
                hasStoppedOldProgram = true
                lastPresented = nil
                presentedThisSelection = false
                handledEOF = false
                player.stop()
                routeReprobePending = false
                clearPreparedVisuals()
                if previousEntry != selection.queue.currentID { visibleElapsed = nil }
                setQueueProjection(queueForSelection(selection.queue))
                currentEntryID = selection.queue.currentID
                currentGeneration = selection.generation
                currentTransportRevision = selection.transportRevision
                currentSeeking = .unknown
                let needsArtwork = presentedItem?.id != selection.item.id || currentArtwork == nil
                presentedItem = selection.item
                prefetchLyrics()
                playerState = display(.loading, duration: selection.item.duration)
                if needsArtwork { prepareCurrentArtwork(for: selection.item, epoch: ownerEpoch) }
                lastHeartbeat = nil
                pendingPausedSeek = nil
                verifiedPausedSeekRevision = nil
                if pausedSeek && !autostart && previousEntry == currentEntryID && selection.stream.timeOriginMs == 0 &&
                    (selection.position > 0 || selection.stream.localFile) {
                    beginPausedSeekProof(revision: selection.transportRevision,
                                         target: Int64((max(0, selection.position) * 1000).rounded()))
                }
                // The iOS host owns AVAudioSession. Engine creation opens RemoteIO
                // synchronously and must run only after category/activation succeed,
                // even when the new source is admitted paused for silent preroll.
                try activateAudio()
                try await player.load(selection.stream, at: selection.position, duration: selection.item.duration,
                                      autostart: false, confirmPausedSeek: pausedSeek && pendingPausedSeek != nil)
                try Task.checkCancellation()
                guard owns(ownerEpoch, session: session, intent: intent) else { return }
                if autostart {
                    if !player.resume() { throw BellScreenError.playback }
                } else {
                    let quiet = await player.waitUntilOutputParked()
                    guard owns(ownerEpoch, session: session, intent: intent) else { return }
                    if quiet { deactivateAudio() }
                }
                refreshNowPlaying()
            } catch is CancellationError {
                return
            } catch {
                guard owns(ownerEpoch, session: session, intent: intent) else { return }
                BellPlaybackDiagnostics.failure(.playbackFailed, error: error)
                if hasStoppedOldProgram {
                    wantsPlayback = false
                    let parked = await player.pause(emergency: false)
                    guard owns(ownerEpoch, session: session, intent: intent) else { return }
                    playerState = display(.failed, duration: presentedItem?.duration, outputQuiescent: parked)
                    if parked { releaseFailedNativeSource() }
                }
                show(error)
                refreshNowPlaying()
            }
        }
    }

    private func reserveNextTransition() {
        let clock = ContinuousClock()
        guard remoteTargetID == nil, listening.group == nil, !listening.busy, wantsPlayback,
              currentTransportRevision > 0, transitionMode.available, preparedTransition == nil, transitionReserveTask == nil,
              nextTransitionCheck.map({ clock.now >= $0 }) ?? true else { return }
        nextTransitionCheck = clock.now + .seconds(1)
        let identity = sessionEpoch
        let generation = currentGeneration
        let revision = currentTransportRevision
        transitionReserveTask = Task { [weak self] in
            guard let self else { return }
            defer { transitionReserveTask = nil }
            do {
                guard let ticket = try await core.reserveTransition() else { return }
                let withdrawal = TransitionWithdrawal(id: ticket.id, generation: ticket.generation,
                                                       transportRevision: ticket.transportRevision)
                guard !Task.isCancelled, sessionEpoch == identity, currentGeneration == generation,
                      ticket.generation == generation, currentTransportRevision == revision,
                      ticket.transportRevision == revision, remoteTargetID == nil,
                      listening.group == nil, !listening.busy, wantsPlayback else {
                    // This ticket never reached C.
                    core.discardTransition(withdrawal)
                    return
                }
                preparedTransition = ticket
                let accepted = await player.prepareTransition(ticket)
                guard sessionEpoch == identity, preparedTransition?.id == ticket.id else { return }
                if !accepted {
                    // The native player's admission failed; nothing can promote.
                    core.discardTransition(withdrawal)
                    clearPreparedVisuals()
                    return
                }
                if sceneActive { fetchTransitionArt(ticket) }
            } catch is CancellationError {}
            catch {
                if sessionEpoch == identity {
                    // Ordinary EOF remains enabled. This background preparation
                    // is not a user-visible transition until native confirmation.
                    nextTransitionCheck = clock.now + .seconds(5)
                }
            }
        }
    }

    private func withdrawTransition(_ withdrawal: TransitionWithdrawal) {
        let identity = sessionEpoch
        guard preparedTransition?.id == withdrawal.id else {
            Task { [weak self] in
                guard let self else { return }
                // Local UI absence is not evidence this ID did not reach C.
                let withdrawn = await player.cancelTransition(withdrawal.id)
                guard withdrawn, sessionEpoch == identity, preparedTransition?.id != withdrawal.id else { return }
                core.discardTransition(withdrawal)
            }
            return
        }
        Task { [weak self] in
            guard let self else { return }
            let withdrawn = await player.cancelTransition(withdrawal.id)
            guard sessionEpoch == identity, preparedTransition?.id == withdrawal.id else { return }
            if withdrawn {
                core.discardTransition(withdrawal)
                clearPreparedVisuals()
            }
            // Native committed/unknown/timeout: never manufacture discard.
            // A real C11 sample will adopt it, or Core rejects the mutation.
        }
    }

    private func adoptTransition(_ witness: TransitionWitness) {
        guard witness.id > handledHandoff, let ticket = preparedTransition, witness.id == ticket.id,
              ticket.generation == currentGeneration, ticket.transportRevision == currentTransportRevision else { return }
        guard let commit = core.confirmTransition(ticket, position: witness.sample.position),
              commit.entryID == ticket.entryID else {
            // Native promotion occurred but this Core transaction declined it.
            // Never play/persist an incoming source without a matching owner.
            playerState = display(.failed, duration: presentedItem?.duration)
            releaseFailedNativeSource()
            notice = BellScreenError.playback.localizedDescription
            return
        }
        stopSinging()
        handledHandoff = witness.id
        setQueueProjection(queueForSelection(commit.queue))
        currentEntryID = commit.entryID
        currentGeneration = commit.generation
        currentTransportRevision = commit.transportRevision
        currentSeeking = .unknown
        lastPresented = witness.sample
        visibleElapsed = witness.sample.position
        presentedThisSelection = true
        handledEOF = false
        lastHeartbeat = witness.sample.position
        playerEpoch &+= 1
        let epoch = playerEpoch, identity = sessionEpoch
        let incoming = transitionArt
        presentedItem = ticket.item
        playerState = display(wantsPlayback ? .playing : .pausing, duration: ticket.item.duration)
        clearPreparedVisuals()
        if let incoming {
            artworkTask?.cancel()
            currentArtwork = incoming
            nowPlayingArtworkResolved = true
        } else {
            prepareCurrentArtwork(for: ticket.item, epoch: epoch)
        }
        prefetchLyrics()
        refreshNowPlaying()
        Task { [weak self] in
            guard let self else { return }
            let confirmed = await player.acceptTransition(witness)
            guard identity == sessionEpoch, epoch == playerEpoch else { return }
            if !confirmed { releaseFailedNativeSource() }
        }
    }

    private func fetchTransitionArt(_ ticket: TransitionTicket) {
        guard transitionArtTask == nil, transitionArt == nil else { return }
        let epoch = sessionEpoch
        transitionArtTask = Task { [weak self] in
            guard let self else { return }
            let cover = await image(for: ticket.item, pixels: 600)
            guard !Task.isCancelled, epoch == sessionEpoch, preparedTransition?.id == ticket.id else { return }
            transitionArt = cover
            transitionArtTask = nil
        }
    }

    private func clearPreparedVisuals() {
        transitionArtTask?.cancel()
        transitionArtTask = nil
        preparedTransition = nil
        transitionArt = nil
        actualOverlapProgress = nil
        actualOverlapAutoMix = false
    }

    // MARK: - Transitions and local transport

    func setTransition(_ mode: TransitionMode, seconds: Int) {
        reportOperation {
            try await self.core.updateTransitionMode(mode, seconds: seconds)
            self.transitionMode = self.core.transitionConfiguration()
        }
    }

    private func releaseFailedNativeSource() {
        wantsPlayback = false
        let source = playerEpoch, identity = sessionEpoch, intent = transportIntent
        let generation = currentGeneration, revision = currentTransportRevision
        nativeCallbackSuppressed = true
        player.stop()
        nativeCallbackSuppressed = false
        let withdrawal = preparedTransition.map { ticket in
            TransitionWithdrawal(id: ticket.id, generation: ticket.generation,
                                 transportRevision: ticket.transportRevision)
        }
        clearPreparedVisuals()
        Task { [weak self] in
            guard let self else { return }
            await player.awaitControlDrain()
            // Order is required: releaseFailedNativeMedia refuses a
            // still-consumed transition lease. Stop/destroy happened first.
            if let withdrawal, sessionEpoch == identity { core.discardTransition(withdrawal) }
            if sessionEpoch == identity { core.releaseFailedNativeMedia(generation: generation, transportRevision: revision) }
            guard owns(source, session: identity, intent: intent), !wantsPlayback else { return }
            deactivateAudio()
        }
    }

    private func owns(_ source: UInt64, session: UInt64, intent: UInt64) -> Bool {
        source == playerEpoch && session == sessionEpoch && intent == transportIntent
    }

    func toggle() {
        if routeControl(.toggle) { return }
        if wantsPlayback || playerState.status == .playing { pause() }
        else { resume() }
    }

    func pause() {
        if !routeControl(.pause) { beginPause(emergency: false) }
    }

    private func beginPause(emergency: Bool, reprobe: Bool = false, resumeRoute: Bool = false,
                            allowSystemResume: Bool = false) {
        stopSinging()
        transportIntent &+= 1
        let intent = transportIntent
        wantsPlayback = false
        if playerState.status == .loading || playbackTask?.isCancelled == true {
            playbackTask?.cancel()
        }
        let epoch = playerEpoch
        let session = sessionEpoch
        interruptionPermit = allowSystemResume ? (session, epoch, intent) : nil
        confirmedInterruptionPark = nil
        if playerState.status == .playing || playerState.status == .loading {
            playerState = display(.pausing, duration: playerState.duration)
        }
        refreshNowPlaying()
        pauseTask = Task { [weak self] in
            guard let self, owns(epoch, session: session, intent: intent) else { return }
            let parked = await player.pause(emergency: emergency)
            guard owns(epoch, session: session, intent: intent) else { return }
            if parked {
                if allowSystemResume { confirmedInterruptionPark = intent }
                if playerState.status != .failed && playerState.status != .ended {
                    let alreadyReported = playerState.status == .paused && playerState.outputQuiescent
                    playerState = display(.paused, duration: playerState.duration, outputQuiescent: true)
                    if !alreadyReported { reportCurrent(paused: true) }
                }
                // Recheck the device's parked state on the same native lane
                // immediately before reconfiguring. Resume only this user intent.
                if reprobe && !audioActive {
                    // An idle app must not activate its session and interrupt other audio
                    // simply because the user plugs in headphones. Reprobe on resume.
                    routeReprobePending = true
                    BellPlaybackDiagnostics.event(.routeReprobeDeferred)
                } else if reprobe {
                    let result = await player.reprobePausedRoute()
                    guard owns(epoch, session: session, intent: intent) else { return }
                    routeReprobePending = !result.reconfigured || !result.outputQuiescent
                    if routeReprobePending { BellPlaybackDiagnostics.event(.routeReprobeFailed) }
                    if !result.outputQuiescent {
                        notice = String(localized: "Bell couldn’t confirm the new output was stopped.")
                    } else if result.reconfigured && resumeRoute && !systemInterrupted {
                        resumeLocal()
                    } else {
                        deactivateAudio()
                        if !result.reconfigured { notice = BellScreenError.playback.localizedDescription }
                    }
                } else {
                    deactivateAudio()
                }
            } else {
                notice = String(localized: "Bell couldn’t confirm the output stopped. The audio session is unchanged.")
            }
            refreshNowPlaying()
        }
    }

    func resume() {
        if routeControl(.play) { return }
        resumeLocal()
    }

    private func resumeLocal() {
        guard presentedItem != nil, !systemInterrupted else { return }
        transportIntent &+= 1
        let intent = transportIntent
        let epoch = playerEpoch
        let session = sessionEpoch
        let waiting = pauseTask
        wantsPlayback = true
        interruptionPermit = nil
        Task { [weak self] in
            await waiting?.value
            guard let self, owns(epoch, session: session, intent: intent), !systemInterrupted else { return }
            if playerState.status == .ended {
                if let entry = queue.currentID { choose(entryID: entry) }
                return
            }
            if player.snapshot.status == .idle || playerState.status == .failed {
                runPlayback { try await self.core.resumeSelection() }
                return
            }
            do {
                try activateAudio()
                if routeReprobePending {
                    let route = await player.reprobePausedRoute()
                    guard owns(epoch, session: session, intent: intent), !systemInterrupted else { return }
                    guard route.reconfigured, route.outputQuiescent else {
                        BellPlaybackDiagnostics.event(.routeReprobeFailed)
                        runPlayback { try await self.core.resumeSelection() }
                        return
                    }
                    routeReprobePending = false
                }
                if !player.resume() {
                    runPlayback { try await self.core.resumeSelection() }
                    return
                }
                refreshNowPlaying()
            } catch {
                wantsPlayback = false
                if player.snapshot.outputQuiescent { deactivateAudio() }
                show(error)
            }
        }
    }

    func seek(_ seconds: TimeInterval) {
        guard seconds.isFinite, seconds >= 0, displayCanSeek else { return }
        if routeControl(.seek, position: seconds) { return }
        stopSinging()
        guard presentedItem != nil else { return }
        if currentSeeking == .range || currentSeeking == .reopenLocal ||
            (currentSeeking == .forwardOnly && playerState.status == .playing && core.canReopenByTime(generation: currentGeneration, transportRevision: currentTransportRevision)) {
            let generation = currentGeneration
            let wasPaused = playerState.status == .paused
            runPlayback(autostart: !wasPaused, reportPreviousPause: false, pausedSeek: wasPaused) {
                try await self.core.seekSelection(position: seconds, generation: generation)
            }
        } else {
            seekInPlace(seconds)
        }
    }

    private func seekInPlace(_ seconds: TimeInterval) {
        let identity = sessionEpoch, source = playerEpoch, intent = transportIntent
        let generation = currentGeneration, prior = currentTransportRevision
        guard inPlaceSeekTask == nil else { return }
        inPlaceSeekTask = Task { [weak self] in
            guard let self else { return }
            defer { if sessionEpoch == identity, playerEpoch == source { inPlaceSeekTask = nil } }
            do {
                let request = try await core.beginLocalSeek(position: seconds, generation: generation, transportRevision: prior)
                guard !Task.isCancelled, owns(source, session: identity, intent: intent),
                      request.generation == generation, request.priorRevision == prior,
                      currentTransportRevision == prior, request.admit() else { return }
                let result = await player.seekInPlace(request)
                guard sessionEpoch == identity, playerEpoch == source,
                      currentTransportRevision == prior, currentGeneration == generation else { return }
                switch result {
                case .notIssued:
                    // This is positive proof the C command never ran.
                    _ = core.rejectLocalSeek(generation: generation, transportRevision: request.transportRevision)
                case .accepted:
                    currentTransportRevision = request.transportRevision
                    currentSeeking = .unknown
                    lastPresented = nil
                    lastHeartbeat = nil
                    presentedThisSelection = false
                    verifiedPausedSeekRevision = nil
                    // Freeze the previous confirmed position while awaiting the new native clock.
                    playerState = display(request.wasPaused && !wantsPlayback ? .paused : .loading, duration: playerState.duration)
                    if request.wasPaused && !wantsPlayback {
                        beginPausedSeekProof(revision: request.transportRevision, target: request.milliseconds)
                    }
                    player.republishAfterSeek()
                case .cannotVerify:
                    // C false does not prove its decoder was untouched.
                    currentTransportRevision = request.transportRevision
                    playerState = display(.failed, duration: presentedItem?.duration)
                    releaseFailedNativeSource()
                    show(BellScreenError.playback)
                }
                refreshNowPlaying()
            } catch is CancellationError {} catch {
                if owns(source, session: identity, intent: intent) { show(error) }
            }
        }
    }

    private func beginPausedSeekProof(revision: Int64, target: Int64) {
        let owner = sessionEpoch, source = playerEpoch
        pendingPausedSeek = (revision, target)
        Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(4300))
            guard let self, sessionEpoch == owner, playerEpoch == source, !wantsPlayback,
                  pendingPausedSeek?.revision == revision, pendingPausedSeek?.milliseconds == target else { return }
            pendingPausedSeek = nil
            notice = String(localized: "Bell couldn’t verify the new position. The last confirmed position is kept.")
            refreshNowPlaying()
        }
    }

    private func integratePausedSeek(_ evidence: PlaybackSnapshot.PausedSeek, _ status: PlaybackSnapshot) {
        guard !wantsPlayback, status.status == .paused, status.outputQuiescent,
              let proposal = pendingPausedSeek, proposal.revision == currentTransportRevision,
              proposal.milliseconds == evidence.requestedMs,
              core.acknowledgePausedSeek(generation: currentGeneration, transportRevision: proposal.revision,
                  requestedPositionMs: evidence.requestedMs, decodedPositionUs: evidence.decodedUs) else { return }
        pendingPausedSeek = nil
        verifiedPausedSeekRevision = proposal.revision
        visibleElapsed = Double(evidence.decodedUs / 1000) / 1000
        // Evidence is decoder-only. Never create a Presentation event.
        lastPresented = nil
    }

    // MARK: - Offline and favorites

    func download(_ item: Item) {
        guard canDownload, downloadTasks[item.id] == nil else { return }
        let epoch = sessionEpoch
        downloadProgress[item.id] = 0
        downloadTasks[item.id] = Task { [weak self] in
            guard let self else { return }
            defer {
                if epoch == sessionEpoch {
                    downloadProgress.removeValue(forKey: item.id)
                    downloadTasks.removeValue(forKey: item.id)
                    offlineRevision &+= 1
                }
            }
            do {
                try await core.download(item) { [weak self] written, total in
                    guard let self, sessionEpoch == epoch else { return }
                    if total > 0 { downloadProgress[item.id] = min(1, Double(written) / Double(total)) }
                }
                if epoch == sessionEpoch { await load(.downloaded, refresh: true) }
            } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
        }
    }

    func cancelDownload(_ item: Item) { downloadTasks[item.id]?.cancel() }

    func removeDownload(_ item: Item) async {
        guard item.kind == .track else { return }
        let epoch = sessionEpoch
        do {
            try await core.removeDownload(item, identity: observedIdentity)
            if epoch == sessionEpoch {
                offlineRevision &+= 1
                await load(.downloaded, refresh: true)
            }
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
    }


    func removeCollectionDownload(_ item: Item) async throws {
        let epoch=sessionEpoch, identity=observedIdentity
        guard identity >= 0,identity==core.identityRevision,item.kind == .album || item.kind == .playlist
        else {throw BellScreenError.unavailable}
        try await core.removeCollectionDownload(item,identity:identity)
        guard epoch==sessionEpoch,identity==core.identityRevision else {throw CancellationError()}
        offlineRevision &+= 1
        await refreshOffline()
        await load(.downloaded,refresh:true,forceCatalog:false)
    }

    func toggleFavorite(_ item: Item) async {
        let epoch = sessionEpoch
        let next = !favorite(item)
        do {
            try await core.setFavorite(item, favorite: next)
            if epoch == sessionEpoch {
                favoriteOverrides[item.id] = next
                do { shelf[.favorites] = .loaded(try await core.collection(.favorites, start: 0, limit: .max)) }
                catch is CancellationError {} catch { show(error) }
            }
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
    }

    @discardableResult
    func addToPlaylist(_ items: [Item], playlistID: String) async -> Bool {
        guard !items.isEmpty,items.allSatisfy(\.allowsServerActions) else { return false }
        let epoch = sessionEpoch
        do {
            try await core.addToPlaylist(items, playlistID: playlistID)
            return epoch == sessionEpoch
        } catch is CancellationError {} catch { if epoch == sessionEpoch { show(error) } }
        return false
    }

    @discardableResult
    func createPlaylist(_ name: String, item: Item?,additional:[Item]=[]) async throws -> Item {
        let items=(item.map { [$0] } ?? [])+additional
        guard items.allSatisfy(\.allowsServerActions) else { throw BellScreenError.unavailable }
        let epoch=sessionEpoch
        let id=try await core.createPlaylist(name,items:items)
        guard epoch == sessionEpoch, !id.isEmpty else { throw CancellationError() }
        await load(.playlists,refresh:true)
        guard epoch == sessionEpoch else { throw CancellationError() }
        if case .loaded(let playlists) = shelf[.playlists], let saved=playlists.first(where:{$0.id == id}) { return saved }
        return Item(id:id,kind:.playlist,title:name,subtitle:"",album:nil,duration:nil,artworkKey:nil,favorite:false)
    }

    func setAppearance(_ mode: String) async {
        do {
            try await core.setSetting("general.theme", value: mode)
        } catch is CancellationError {
            // The device-scoped write may already have committed; read it back.
        } catch { show(error) }
        appearance = core.setting("general.theme") ?? "system"
        if case .signedIn = phase { loadAppliedSettings() }
    }

    func checkpoint() {
        guard presentedThisSelection, playerState.status != .failed else { return }
        if playerState.status == .playing, wantsPlayback { reportCurrent(paused: false) }
        core.saveCheckpoint()
    }

    private func resetPlayer(preserveRemotePresentation: Bool = true) {
        stopSinging()
        listeningEntryPending = false
        playbackTask?.cancel()
        inPlaceSeekTask?.cancel()
        inPlaceSeekTask = nil
        pendingPausedSeek = nil
        verifiedPausedSeekRevision = nil
        artworkTask?.cancel()
        currentLyricsFetch?.task.cancel()
        currentLyricsFetch = nil
        transitionReserveTask?.cancel()
        clearPreparedVisuals()
        playerEpoch &+= 1
        transportIntent &+= 1
        presentedItem = nil
        currentArtwork = nil
        nowPlayingArtworkResolved = true
        currentEntryID = nil
        currentGeneration = 0
        currentTransportRevision = 0
        currentSeeking = .unknown
        interruptionPermit = nil
        wantsPlayback = false
        visibleElapsed = nil
        lastPresented = nil
        presentedThisSelection = false
        handledEOF = false
        routeReprobePending = false
        player.stop()
        if audioActive {
            let epoch = playerEpoch
            let session = sessionEpoch
            let intent = transportIntent
            pauseTask = Task { [weak self] in
                guard let self, owns(epoch, session: session, intent: intent) else { return }
                let parked = await player.pause(emergency: false)
                if owns(epoch, session: session, intent: intent), parked { deactivateAudio() }
            }
        }
        // Revoking local native playback during a confirmed remote handoff
        // must not erase the target's separate metadata and command ownership.
        if preserveRemotePresentation, remoteTargetID != nil { refreshNowPlaying() }
        else { clearMediaPresentation() }
    }

    private func activateAudio() throws {
        guard !systemInterrupted else {
            BellPlaybackDiagnostics.event(.audioInterrupted)
            throw BellScreenError.playback
        }
        if audioActive { return }
        if remoteMediaActive {
            // Local playback inherits the already-active, non-mixable session.
            remoteMediaActive = false
        } else {
            try mediaSession.activate()
        }
        remoteMediaOwner = nil
        remoteMediaActivationAttempted = false
        audioActive = true
        player.setAudioSessionActive(true)
    }

    private func deactivateAudio() {
        guard audioActive else { return }
        audioActive = false
        player.setAudioSessionActive(false)
        if !BellMediaSession.usesModernNowPlaying, !systemInterrupted, let context = mediaContext, let owner = RemoteMediaOwner(context) {
            // Native output is parked: hand the existing session to the remote
            // presentation without deactivating it or starting a dummy audio stream.
            remoteMediaOwner = owner
            remoteMediaActive = true
            remoteMediaActivationAttempted = true
            refreshNowPlaying()
        } else {
            mediaSession.deactivate()
            if remoteTargetID != nil { refreshNowPlaying() }
        }
    }

    private func reportCurrent(paused: Bool, ended: Bool = false) {
        guard currentEntryID != nil, presentedThisSelection, let native = lastPresented,
              playerState.status != .failed else { return }
        core.report(generation: currentGeneration, transportRevision: currentTransportRevision, position: native.position, paused: paused, ended: ended)
    }

    private func display(_ status: PlaybackSnapshot.Status, duration: TimeInterval?, outputQuiescent: Bool = false,
                         pitchSemitones: Int? = nil, vocals: BellVocalState? = nil,
                         nativeBuffering: Bool? = nil, processingLatencyMs: Int64 = 0) -> PlaybackSnapshot {
        PlaybackSnapshot(status: status, position: visibleElapsed ?? 0, duration: duration, presentation: lastPresented,
                         outputQuiescent: outputQuiescent, elapsedKnown: visibleElapsed != nil, seeking: currentSeeking,
                         nativeBuffering: nativeBuffering, processingLatencyMs: processingLatencyMs,
                         pitchSemitones: pitchSemitones, vocals: vocals)
    }

    private func playbackDidChange(_ value: PlaybackSnapshot) {
        guard !nativeCallbackSuppressed, currentEntryID != nil else { return }
        let old = playerState
        if let evidence = value.pausedSeek { integratePausedSeek(evidence, value) }
        if let preparedTransition, let id = UInt64(exactly: preparedTransition.id), value.overlapID == id {
            actualOverlapProgress = value.overlapProgress
            actualOverlapAutoMix = value.overlapAutoMix
            if value.status == .playing, let point = value.overlapPoint, let progress = value.overlapProgress,
               preparedTransition.generation == currentGeneration, preparedTransition.transportRevision == currentTransportRevision {
                core.reportDirectOverlap(transitionId: preparedTransition.id, generation: currentGeneration,
                    transportRevision: currentTransportRevision, point: point, progress: progress, autoMix: value.overlapAutoMix)
            }
        } else {
            actualOverlapProgress = nil
            actualOverlapAutoMix = false
        }
        if currentSeeking != value.seeking {
            currentSeeking = value.seeking
            core.reportSeekability(generation: currentGeneration, transportRevision: currentTransportRevision,
                                   seekable: value.seeking == .local || value.seeking == .range || value.seeking == .reopenLocal)
        }
        if currentTransportRevision > 0, let buffering = value.nativeBuffering {
            let latency = value.processingLatencyMs
            if lastBufferingReport?.revision != currentTransportRevision ||
                lastBufferingReport?.buffering != buffering || lastBufferingReport?.latencyMs != latency {
                lastBufferingReport = (currentTransportRevision, buffering, latency)
                core.reportNativeBuffering(generation: currentGeneration, transportRevision: currentTransportRevision,
                                           buffering: buffering, latencyMs: latency)
            }
        }
        let confirmed = value.presentation
        let newPoint = confirmed != nil && confirmed != lastPresented
        if let confirmed, value.status != .failed {
            lastPresented = confirmed
            visibleElapsed = confirmed.position
        }

        // Stable paused position while preparing a new source. MediaPlayer
        // won't extrapolate an elapsed clock until an actual .playing sample.
        var status = value.status
        if wantsPlayback && status == .paused && !presentedThisSelection { status = .loading }
        if !wantsPlayback && status == .playing { status = .pausing }
        playerState = display(status, duration: value.duration ?? presentedItem?.duration,
                              outputQuiescent: value.outputQuiescent, pitchSemitones: value.pitchSemitones, vocals: value.vocals,
                              nativeBuffering: value.nativeBuffering, processingLatencyMs: value.processingLatencyMs)

        let jumped = (old.elapsedKnown && playerState.elapsedKnown) && abs(playerState.position - old.position) > 1.5
        if status == .playing, wantsPlayback, let confirmed {
            let first = !presentedThisSelection
            pendingPausedSeek = nil
            presentedThisSelection = true
            let due = lastHeartbeat.map { abs(confirmed.position - $0) >= 1 } ?? true
            if first || old.status != .playing || (newPoint && (jumped || due)) {
                lastHeartbeat = confirmed.position
                reportCurrent(paused: false)
                reserveNextTransition()
            }
        } else if status == .paused, !wantsPlayback, value.outputQuiescent {
            if old.status != .paused || !old.outputQuiescent || newPoint { reportCurrent(paused: true) }
        }

        if status == .ended, value.outputQuiescent, !handledEOF {
            handledEOF = true
            wantsPlayback = false
            reportCurrent(paused: true, ended: true)
            if queue.canAdvance && listening.group == nil && remoteTargetID == nil {
                let finished = currentGeneration
                startIfNeeded(afterEOF: true) { try await self.core.advanceAfterTrack(finished) }
                return
            }
            deactivateAudio()
        }
        if status == .failed {
            if old.status != .failed { BellPlaybackDiagnostics.event(.playbackFailed) }
            wantsPlayback = false
            if value.outputQuiescent { releaseFailedNativeSource() }
            if old.status != .failed { notice = BellScreenError.playback.localizedDescription }
        }
        if old.status != status || old.elapsedKnown != playerState.elapsedKnown ||
            old.duration != playerState.duration || old.seeking != currentSeeking || jumped || old.outputQuiescent != value.outputQuiescent {
            refreshNowPlaying()
        }
    }

    private func prepareCurrentArtwork(for item: Item, epoch: UInt64) {
        artworkTask?.cancel()
        currentArtwork = nil
        nowPlayingArtworkResolved = false
        refreshNowPlaying()
        artworkTask = Task { [weak self] in
            guard let self else { return }
            let image = await image(for: item, pixels: 600)
            guard !Task.isCancelled, epoch == playerEpoch else { return }
            currentArtwork = image
            nowPlayingArtworkResolved = true
            refreshNowPlaying()
        }
    }

    private var mediaContext: BellMediaSession.Context? {
        guard case .signedIn = phase, observedIdentity == core.identityRevision,
              !remote.transferBusy, !listening.busy else { return nil }
        if let device = remoteTargetID {
            guard !remote.hasConnectionIssue, let target = remote.presentation,
                  target.id == device, let item = target.item else { return nil }
            return .init(identity: observedIdentity, session: sessionEpoch, device: device, group: nil,
                         groupEpoch: 0, item: item.id, occurrence: target.playingEntryID,
                         generation: 0, revision: 0)
        }
        guard let item = presentedItem, playerState.status != .failed, playerState.status != .idle else { return nil }
        if listening.group != nil {
            guard listening.connected, listening.hasConfirmedQueue, listening.confirmationEpoch > 0 else { return nil }
        }
        return .init(identity: observedIdentity, session: sessionEpoch, device: nil, group: listening.group?.id,
                     groupEpoch: listening.confirmationEpoch, item: item.id, occurrence: queue.currentID,
                     generation: currentGeneration, revision: currentTransportRevision)
    }

    private func performMediaCommand(_ action: BellMediaSession.Action, context: BellMediaSession.Context) {
        guard mediaContext == context else { return }
        let command: RemoteControl
        let position: TimeInterval
        switch action {
        case .play: command = .play; position = 0
        case .pause: command = .pause; position = 0
        case .toggle: command = .toggle; position = 0
        case .next: command = .next; position = 0
        case .previous: command = .previous; position = 0
        case .seek(let value):
            guard value.isFinite, value >= 0, displayCanSeek else { return }
            command = .seek; position = value
        }
        if let device = context.device {
            reportOperation {
                guard self.mediaContext == context else { throw CancellationError() }
                try await self.core.remoteMediaTransport(device: device, itemID: context.item,
                    entryID: context.occurrence, owner: context.identity, command: command, position: position)
            }
            return
        }
        if let group = context.group {
            guard let occurrence = context.occurrence else { return }
            reportOperation {
                guard self.mediaContext == context else { throw CancellationError() }
                try await self.core.listeningMediaTransport(group: group, groupEpoch: context.groupEpoch,
                    itemID: context.item, entryID: occurrence, owner: context.identity,
                    command: command.groupCommand, position: position)
            }
            return
        }
        switch action {
        case .play: resume()
        case .pause: pause()
        case .toggle: toggle()
        case .next: step(1)
        case .previous: step(-1)
        case .seek(let value): seek(value)
        }
    }

    private func releaseRemoteMediaSession() {
        let wasActive = remoteMediaActive
        remoteMediaActive = false
        remoteMediaOwner = nil
        remoteMediaActivationAttempted = false
        if wasActive && !audioActive { mediaSession.deactivate() }
    }

    private func beginModernRouteMutation() {
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) {
            modernRouteMutation += 1
            clearModernMedia()
        }
        #endif
    }

    private func finishModernRouteMutation(contactEpoch: UInt64) {
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *), contactEpoch == sessionEpoch {
            modernRouteMutation = max(0, modernRouteMutation - 1)
            refreshNowPlaying()
        }
        #endif
    }

    #if canImport(NowPlaying)
    @available(iOS 27.0, *)
    private func clearModernMedia() {
        guard modernRemoteRole != nil || modernPublication != nil else { return }
        let local = mediaSession.localNowPlaying
        local.clear()
        let localDrain = local.claimDrainFence()
        modernPublisher.revoke()
        let remoteDrain = modernPublisher.drainFence()
        let predecessor = modernRoleFence
        modernRoleFence = Task { await predecessor?.value; await localDrain?.value; await remoteDrain?.value }
        modernPublication = nil
        modernRemoteRole = nil
    }

    @available(iOS 27.0, *)
    private func setModernMediaRole(remote: Bool) {
        guard modernRemoteRole != remote else { return }
        let predecessor = modernRoleFence
        if remote {
            let local = mediaSession.localNowPlaying
            local.clear()
            let drain = local.claimDrainFence()
            modernRoleFence = Task { await predecessor?.value; await drain?.value }
        } else {
            modernPublisher.revoke()
            let drain = modernPublisher.drainFence()
            modernRoleFence = Task { await predecessor?.value; await drain?.value }
            modernPublication = nil
        }
        modernRemoteRole = remote
    }

    @available(iOS 27.0, *)
    private func refreshModernRemote(context: BellMediaSession.Context, item: Item) {
        guard let owner = RemoteMediaOwner(context), let target = outputDevice,
              target.id == owner.device, target.item?.id == item.id,
              !remote.hasConnectionIssue, !remote.transferBusy, !listening.busy, listening.group == nil else {
            clearModernMedia(); return
        }
        setModernMediaRole(remote: true)
        let prior = modernPublication
        if prior?.owner != owner || prior?.context != context {
            let sameRoute = prior?.owner == owner
            modernPublication = RemoteMediaPublication(owner: owner, context: context,
                sessionID: sameRoute ? prior!.sessionID : UUID().uuidString,
                deviceID: sameRoute ? prior!.deviceID : UUID().uuidString,
                trackID: UUID().uuidString, grant: nil)
            // Keep the remote session itself across track/occurrence changes.
            // publish() revokes the previous grant before installing the new one;
            // the old command closures cannot act on the new occurrence.
            if prior != nil && !sameRoute { modernPublisher.revoke() }
        }
        guard var publication = modernPublication else { return }
        if publication.roster != target.rosterStampMs || publication.grant == nil {
            publication.roster = target.rosterStampMs
            if let authorization = core.remoteMediaAuthorization(deviceID: target.id, itemID: item.id,
                entryID: context.occurrence, owner: context.identity) {
                let old = publication.grant
                let renewal = old == nil || old?.sessionJSON != authorization || (old?.expiresAt.timeIntervalSinceNow ?? 0) < 13 * 60
                if renewal {
                    publication.grant = BellRemoteMediaGrant(sessionID: publication.sessionID, trackID: publication.trackID,
                        sessionJSON: authorization, deviceID: target.id, itemID: item.id,
                        entryID: context.occurrence, expiresAt: Date().addingTimeInterval(15 * 60))
                }
            } else {
                publication.grant = nil
                modernPublisher.revoke()
            }
        }
        if publication.sampleStamp != target.sampledAtMs {
            publication.sampleStamp = target.sampledAtMs
            let age = core.remoteMediaSampleAge(sampledAt: target.sampledAtMs)
            publication.sampleTime = age < 0 ? nil : Date().addingTimeInterval(-Double(age)/1000)
        }
        if publication.artworkImage !== remoteArtwork {
            publication.artworkImage = remoteArtwork
            publication.artworkID = nil
            publication.artworkData = nil
            if let image = remoteArtwork, image.size.width > 0, image.size.height > 0 {
                // Small transport thumbnail, bounded once per artwork change.
                // No media URL or credential enters the system's attributes.
                let ratio = min(1, 256 / max(image.size.width, image.size.height))
                let size = CGSize(width: max(1, image.size.width * ratio), height: max(1, image.size.height * ratio))
                let format = UIGraphicsImageRendererFormat()
                format.scale = 1
                let thumbnail = UIGraphicsImageRenderer(size: size, format: format).image { _ in
                    image.draw(in: CGRect(origin: .zero, size: size))
                }
                if let data = thumbnail.jpegData(compressionQuality: 0.72), data.count <= 48 * 1024 {
                    publication.artworkID = UUID().uuidString
                    publication.artworkData = data
                }
            }
        }
        modernPublication = publication
        let attributes = BellRemoteMediaAttributes(id: publication.sessionID,
            track: .init(id: publication.trackID, title: item.title, artist: item.subtitle,
                album: item.album ?? "", duration: item.duration.flatMap { $0.isFinite && $0 >= 0 ? $0 : nil },
                artworkID: publication.artworkID),
            deviceID: publication.deviceID, deviceName: target.name, paused: target.paused,
            elapsed: target.position, timestamp: target.position == nil ? nil : publication.sampleTime,
            canSeek: displayCanSeek, canNext: displayCanNext, canPrevious: displayCanPrevious,
            volume: target.volume.map { Double($0)/100 }, canSetVolume: target.canSetVolume)
        let artwork: BellRemoteMediaArtwork?
        if let id = publication.artworkID, let bytes = publication.artworkData {
            artwork = .init(sessionID: publication.sessionID, trackID: publication.trackID, artworkID: id, bytes: bytes)
        } else { artwork = nil }
        modernPublisher.publish(attributes, authorization: publication.grant, foreground: sceneActive,
            priorRoleFence: modernRoleFence, artwork: artwork)
    }
    #endif

    private func clearMediaPresentation() {
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) { clearModernMedia(); return }
        #endif
        mediaSession.clear()
        releaseRemoteMediaSession()
    }

    private func refreshNowPlaying() {
        guard let context = mediaContext, let item = displayItem, item.id == context.item else {
            clearMediaPresentation(); return
        }
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) {
            // Do not touch MPNowPlayingInfoCenter or MPRemoteCommandCenter on iOS27.
            guard modernRouteMutation == 0 else { clearModernMedia(); return }
            if context.device == nil {
                setModernMediaRole(remote: false)
                mediaSession.localNowPlaying.update(context: context, item: item, image: currentArtworkImage,
                    snapshot: displayPlayback, canPrevious: displayCanPrevious, canNext: displayCanNext,
                    canSeek: displayCanSeek, audioActive: audioActive, foreground: sceneActive, priorRoleFence: modernRoleFence) { [weak self] action, owner in
                        self?.performMediaCommand(action, context: owner)
                    }
            } else {
                refreshModernRemote(context: context, item: item)
            }
            return
        }
        #endif
        let owner = RemoteMediaOwner(context)
        if owner != remoteMediaOwner { releaseRemoteMediaSession(); remoteMediaOwner = owner }
        mediaSession.update(context: context, item: item, image: currentArtworkImage, snapshot: displayPlayback,
                            canPrevious: displayCanPrevious, canNext: displayCanNext, canSeek: displayCanSeek)
        // The shared MediaPlayer center is the local system media session for
        // our Zig engine and remote targets alike. Only claim a session once
        // for a confirmed target while the app is foregrounded. Retain it
        // through track changes, pause and background updates.
        guard owner != nil, !audioActive, !remoteMediaActive,
              !remoteMediaActivationAttempted, !systemInterrupted, sceneActive else { return }
        remoteMediaActivationAttempted = true
        do {
            try mediaSession.activate()
            remoteMediaActive = true
        } catch {
            // Metadata and command registration remain valid even when iOS
            // refuses activation; do not retry on every remote progress tick.
        }
    }

    private func updateMediaCommands() { refreshNowPlaying() }

    private func handle(_ event: BellMediaSession.SystemEvent) {
        switch event {
        case .interrupted:
            if BellMediaSession.usesModernNowPlaying, remoteTargetID != nil, !audioActive { return }
            #if canImport(NowPlaying)
            if #available(iOS 27.0, *) { mediaSession.localNowPlaying.audioSessionDeactivated() }
            #endif
            systemInterrupted = true
            if remoteMediaOwner != nil && !audioActive {
                // iOS has already deactivated the remote-only session. Do not
                // pause the remote device or invoke native local transport.
                remoteMediaActive = false
                return
            }
            let shouldResume = wantsPlayback && playerState.status == .playing
            audioActive = false  // iOS interrupted the active session.
            player.setAudioSessionActive(false)
            beginPause(emergency: true, allowSystemResume: shouldResume)
        case .interruptionEnded(let canResume):
            guard systemInterrupted else { return }
            systemInterrupted = false
            if remoteMediaOwner != nil && !audioActive {
                interruptionPermit = nil
                if canResume {
                    remoteMediaActivationAttempted = false
                    refreshNowPlaying()
                }
                return
            }
            let permit = interruptionPermit
            interruptionPermit = nil
            if canResume, let permit {
                let pendingPark = pauseTask
                Task { [weak self] in
                    await pendingPark?.value
                    guard let self, owns(permit.source, session: permit.session, intent: permit.intent),
                          confirmedInterruptionPark == permit.intent, !systemInterrupted else { return }
                    resumeLocal()
                }
            }
        case .routeDisconnected:
            if BellMediaSession.usesModernNowPlaying, remoteTargetID != nil, !audioActive { return }
            if remoteMediaOwner != nil && !audioActive { return }
            beginPause(emergency: true, reprobe: true)
        case .routeChanged:
            if BellMediaSession.usesModernNowPlaying, remoteTargetID != nil, !audioActive { return }
            if remoteMediaOwner != nil && !audioActive { return }
            if !systemInterrupted {
                beginPause(emergency: true, reprobe: true,
                           resumeRoute: wantsPlayback && playerState.status == .playing)
            }
        case .mediaServicesReset:
            systemInterrupted = false
            if BellMediaSession.usesModernNowPlaying, remoteTargetID != nil, !audioActive { refreshNowPlaying(); return }
            #if canImport(NowPlaying)
            if #available(iOS 27.0, *) { mediaSession.localNowPlaying.audioSessionDeactivated() }
            #endif
            remoteMediaActive = false
            remoteMediaActivationAttempted = false
            audioActive = false
            player.setAudioSessionActive(false)
            resetPlayer()
        }
    }

    func message(_ error: Error) -> String {
        if let displayError = error as? BellScreenError { return displayError.localizedDescription }
        return String(localized: "Something went wrong. Please try again.")
    }
}

