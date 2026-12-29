// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
@preconcurrency import BellCore
@_spi(BellPlaybackDiagnostics) import BellAudioLink

@MainActor
final class KotlinBellCore: BellCore {
    private let client: BellCoreClient
    private var observation: Task<Void, Never>?
    private var directObservation: Task<Void, Never>?
    private var remoteObservation: Task<Void, Never>?
    private var listeningObservation: Task<Void, Never>?
    private var playbackObservation: Task<Void, Never>?
    private var volumeObservation: Task<Void, Never>?
    private var withdrawalObservation: Task<Void, Never>?
    private var deliveredIdentity: Int64 = -1
    private var queueObservation: Task<Void, Never>?
    private var cachedQueue: Queue?
    private var catalogObservation: Task<Void, Never>?
    private var catalogIdentity: Int64?
    private var catalogFlightID: UInt64 = 0
    private struct CatalogFlight: Sendable {
        let id: UInt64
        let identity: Int64
        let task: Task<Void, Error>
    }
    private var catalogFlight: CatalogFlight?
    private var lastRefresh: ContinuousClock.Instant?
    private let clock = ContinuousClock()

    init(deviceName: String) { client = BellCoreClient(deviceName: deviceName) }

    deinit {
        observation?.cancel()
        directObservation?.cancel()
        remoteObservation?.cancel()
        listeningObservation?.cancel()
        playbackObservation?.cancel()
        volumeObservation?.cancel()
        withdrawalObservation?.cancel()
        queueObservation?.cancel()
        catalogObservation?.cancel()
        catalogFlight?.task.cancel()
    }
    var supportsLyrics: Bool { true }
    var canDownload: Bool { client.snapshot().canDownload }
    var identityRevision: Int64 { client.snapshot().identityRevision }
    var collections: [CollectionKind] {
        [.playlists, .artists, .albums, .songs, .genres, .favorites, .downloaded, .recentlyAdded, .recentlyPlayed, .recommendations]
    }

    func observe(_ action: @escaping @MainActor (Account?, Queue, Int64) -> Void) {
        observation?.cancel()
        observation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeState() else { return }
            do {
                for try await state in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    let value = state
                    guard value.identityRevision > deliveredIdentity, value.identityRevision == identityRevision else { continue }
                    deliveredIdentity = value.identityRevision
                    resetCatalogScope(to: value.identityRevision)
                    let account = try? account(from: value)
                    // Identity callbacks can be delivered after a same-account queue edit.
                    action(account ?? nil, queue(), value.identityRevision)
                }
            } catch {}
        }
    }

    func observeQueueStructure(_ action: @escaping @MainActor (Queue) -> Void) {
        queueObservation?.cancel()
        queueObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeQueueStructure() else { return }
            do {
                for try await state in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    guard state.account != nil else { continue }
                    let owner = state.identityRevision, revision = state.queueRevision
                    let live = client.snapshot()
                    guard live.account != nil, live.identityRevision == owner, live.queueRevision == revision else { continue }
                    action(projectQueue(live))
                }
            } catch {}
        }
    }

    func observeCatalog(_ action: @escaping @MainActor (Int64, Int64) -> Void) {
        catalogObservation?.cancel()
        catalogObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeCatalog() else { return }
            do {
                for try await state in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    guard state.account != nil, state.catalogFetched || state.library.isCached else { continue }
                    let identity = state.identityRevision, revision = state.catalogRevision
                    let active = client.snapshot()
                    guard active.identityRevision == identity, active.catalogRevision == revision else { continue }
                    action(identity, revision)
                }
            } catch {}
        }
    }

    func projectCatalog(_ kinds: [CollectionKind], identity: Int64, revision: Int64) -> [CollectionKind: [Item]]? {
        let state = client.snapshot()
        guard state.account != nil, state.identityRevision == identity, state.catalogRevision == revision else { return nil }
        return Dictionary(uniqueKeysWithValues: Set(kinds).map { kind in
            (kind, items(from: state, kind: kind, start: 0, limit: .max))
        })
    }

    func observeDirectOverlap(_ action: @escaping @MainActor (RemoteMixPoint?) -> Void) {
        directObservation?.cancel()
        directObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeDirectOverlap() else { return }
            do {
                for try await _ in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    // Re-read after the actor hop, never deliver a captured previous account/route.
                    let now = ContinuousClock().now
                    guard let p = client.directOverlapSnapshot(), p.identity == identityRevision,
                          (1...600).contains(p.remainingMs) else { action(nil); continue }
                    action(RemoteMixPoint(identity: p.identity, device: p.device, epoch: p.epoch,
                        fromID: p.fromId, fromEntry: p.fromEntry, toID: p.toId, toEntry: p.toEntry,
                        outgoingMs: p.outgoingMs, incomingMs: p.incomingMs, progress: p.progress,
                        autoMix: p.autoMix, validThrough: now.advanced(by: .milliseconds(p.remainingMs)),sampledAtMs:p.sampledAtMs))
                }
            } catch {}
        }
    }
    func reportDirectOverlap(transitionId: Int64, generation: Int64, transportRevision: Int64,
                             point: PlaybackSnapshot.DirectOverlap, progress: Float, autoMix: Bool) {
        let delta = ContinuousClock().now.duration(to: point.presentation)
        guard delta >= .milliseconds(-250), delta <= .milliseconds(250),
              let stamp = Int64(exactly: point.renderStamp) else { return }
        // The delta is strictly subsecond, including negative values.
        let offset = delta.components.attoseconds / 1_000_000_000_000_000
        client.reportNativeOverlap(transitionId: transitionId, generation: generation, transportRevision: transportRevision,
                                   renderStamp: stamp, outgoingMs: point.outgoingMs, incomingMs: point.incomingMs,
                                   progress: progress, autoMix: autoMix, offsetMs: offset)
    }

    func observeRemote(_ action: @escaping @MainActor (RemoteModelState) -> Void) {
        remoteObservation?.cancel()
        remoteObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeRemoteState() else { return }
            do {
                for try await _ in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    // Read the current owner on the main actor, never display a
                    // former session's captured device list after account switch.
                    let value = client.remoteSnapshot()
                    action(RemoteModelState(outputs: value.outputs.map(Self.mapDevice), selectedID: value.selectedId,
                                            presentation: value.presentationTarget.map(Self.mapDevice),
                                            canDiscover: value.canDiscover, explicitOutput: value.explicitOutput,
                                            hasConnectionIssue: value.failure != nil, transferBusy: value.transferBusy,
                                            canReturn: value.canReturnFromTransfer, canTakeHere: value.canTakePlaybackHere,
                                            seekPositionMs:value.seekPositionMs,seekRequestedAtMs:value.seekRequestedAtMs))
                }
            } catch {}
        }
    }

    nonisolated private static func mapDevice(_ input: BellRemoteDevice) -> RemoteDevice {
        RemoteDevice(id: input.id, name: input.name, client: input.client, symbol: input.symbol,
                     rotation: Int(input.symbolRotation), item: input.item.map(Self.makeItem),
                     position: input.positionMs >= 0 ? Double(input.positionMs) / 1000 : nil,
                     paused: input.isPaused, canSeek: input.canSeek,
                     volume: input.volumePercent >= 0 ? Int(input.volumePercent) : nil,
                     canSetVolume: input.canSetVolume, canInsertNext: input.canInsertNext,
                     supportsBellHandoff: input.supportsBellHandoff,
                     queue: input.queue.enumerated().map { index, entry in
                         RemoteQueueItem(id: "entry:\(index):\(entry.entryId ?? entry.itemId)", itemID: entry.itemId, entryID: entry.entryId,
                                         item: entry.item.map(Self.makeItem))
                     }, playingEntryID: input.playingEntryId,sampledAtMs:input.sampledAtMs,rosterStampMs:input.rosterStampMs)
    }

    func observeListening(_ action: @escaping @MainActor (ListeningModelState) -> Void) {
        listeningObservation?.cancel()
        listeningObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeListeningState() else { return }
            do {
                for try await _ in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    let value = client.listeningSnapshot()
                    func group(_ value: BellListeningGroup) -> ListeningGroup {
                        ListeningGroup(id: value.id, name: value.name, participants: value.participants)
                    }
                    action(ListeningModelState(supported: value.supported, connected: value.connected, busy: value.busy,
                        group: value.group.map(group), groups: value.groups.map(group), repeatMode: value.repeatMode,
                        shuffle: value.shuffle, confirmationEpoch: value.confirmationEpoch, hasConfirmedQueue: value.hasConfirmedQueue))
                }
            } catch {}
        }
    }

    func observeNativeVolumeIntents(_ action: @escaping @MainActor (NativeVolumeIntent) -> Void) {
        volumeObservation?.cancel()
        volumeObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeNativeVolumeIntents() else { return }
            do {
                for try await event in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    guard identityRevision == event.identityRevision else { continue }
                    action(NativeVolumeIntent(id: event.id, identity: event.identityRevision, percent: Int(event.percent)))
                }
            } catch {}
        }
    }

    func isNativeVolumeIntentCurrent(_ event: NativeVolumeIntent) -> Bool {
        client.isNativeVolumeIntentCurrent(id: event.id, identityRevision: event.identity)
    }

    func reportNativeVolume(identity: Int64, percent: Int) {
        guard (0...100).contains(percent) else { return }
        client.reportNativeVolume(identityRevision: identity, percent: Int32(percent))
    }

    func observePlaybackDirectives(_ action: @escaping @MainActor (PlaybackDirective) -> Void) {
        playbackObservation?.cancel()
        playbackObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeNativePlaybackIntents() else { return }
            do {
                for try await instruction in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    guard identityRevision == instruction.identityRevision,
                          let command = PlaybackDirective.Command(rawValue: instruction.command) else { continue }
                    let value = instruction
                    let choice = value.load.flatMap { try? mapSelection(BridgeObject($0)) }
                    action(PlaybackDirective(id: value.id, identity: value.identityRevision, generation: value.generation,
                                             command: command, selection: choice, shouldPlay: value.shouldPlay))
                }
            } catch {}
        }
    }

    func directiveIsCurrent(_ event: PlaybackDirective) -> Bool {
        client.isNativePlaybackIntentCurrent(id: event.id, identityRevision: event.identity, generation: event.generation)
    }

    func acknowledge(_ event: PlaybackDirective, accepted: Bool) {
        client.acknowledgeNativePlaybackIntent(id: event.id, identityRevision: event.identity,
                                               generation: event.generation, accepted: accepted)
    }

    func showRemoteBrowser(_ visible: Bool) { client.setRemoteBrowserVisible(value: visible) }
    func showCatalog(_ visible: Bool) { client.setCatalogVisible(value: visible) }
    func updateDeviceAppearance(deviceType: String, rotation: Int) {
        client.updateDeviceAppearance(deviceType: deviceType, rotationDegrees: Int32(rotation))
    }
    func refreshRemoteDevices() async throws {
        try await action { try await self.client.refreshRemoteDevices() }
    }

    func selectRemoteDevice(_ id: String?) async throws {
        try await action { try await self.client.selectRemoteDevice(deviceId: id) }
    }

    func enableNativeHandoff(_ enabled: Bool) { client.setNativeHandoffAvailable(available: enabled) }

    func transferListeningOutput(_ id: String?) async throws {
        try await action { try await self.client.transferListeningOutput(deviceId: id) }
    }

    func remotePlay(device: String, items: [Item], start: Int, mode: RemoteInsert) async throws {
        guard items.indices.contains(start), start <= Int(Int32.max) else { throw BellScreenError.badResponse }
        try await action {
            try await self.client.remotePlay(deviceId: device, itemIds: items.map(\.id), index: Int32(start),
                                   positionMs: 0, mode: mode.rawValue)
        }
    }

    func remoteMediaSampleAge(sampledAt: Int64) -> Int64 { client.remoteMediaSampleAge(sampledAtMs: sampledAt) }

    func remoteMediaAuthorization(deviceID: String, itemID: String, entryID: String?, owner: Int64) -> String? {
        client.remoteMediaAuthorization(deviceId: deviceID, itemId: itemID, entryId: entryID, expectedIdentity: owner)
    }

    func remoteTransport(device: String, command: RemoteControl, position: TimeInterval) async throws {
        let milliseconds = Int64(max(0, min(position, 31_536_000))*1000)
        try await action {
            try await self.client.remoteTransport(deviceId: device, command: command.rawValue, positionMs: milliseconds)
        }
    }

    func remoteMediaTransport(device: String, itemID: String, entryID: String?, owner: Int64,
                              command: RemoteControl, position: TimeInterval) async throws {
        guard owner == identityRevision, position.isFinite else { throw CancellationError() }
        let milliseconds = Int64(max(0, min(position, 31_536_000))*1000)
        try await action {
            try await self.client.remoteMediaTransport(deviceId: device, itemId: itemID, entryId: entryID,
                expectedIdentity: owner, command: command.rawValue, positionMs: milliseconds)
        }
    }

    func remoteVolume(device: String, percent: Int) async throws {
        try await action { try await self.client.setRemoteVolume(deviceId: device, percent: Int32(min(100,max(0,percent)))) }
    }

    func remoteJump(device: String, entry: String) async throws {
        try await action { try await self.client.jumpRemoteQueue(deviceId: device, entryId: entry) }
    }

    func refreshListening() async throws { try await action { try await self.client.refreshListeningGroups() } }
    func createListening(_ name: String) async throws {
        try await action { try await self.client.createListeningGroup(name: name) }
    }
    func joinListening(_ id: String) async throws {
        try await action { try await self.client.joinListeningGroup(id: id) }
    }
    func leaveListening(group: String, owner: Int64, groupEpoch: Int64) async throws {
        guard !group.isEmpty, owner == identityRevision else { throw CancellationError() }
        try await action { try await self.client.leaveListeningGroup(expectedIdentity: owner, groupId: group, expectedGroupEpoch: groupEpoch) }
    }
    func listeningQueue(_ items: [Item], start: Int, position: TimeInterval) async throws {
        guard items.indices.contains(start), start <= Int(Int32.max), position.isFinite else { throw BellScreenError.badResponse }
        let milliseconds = Int64(max(0, min(position, 31_536_000))*1000)
        try await action {
            try await self.client.setListeningQueue(itemIds: items.map(\.id), index: Int32(start), positionMs: milliseconds)
        }
    }
    func selectListeningEntry(_ entry: String, itemID: String, group: String, owner: Int64) async throws {
        guard let id = Int64(entry), id > 0, !itemID.isEmpty, !group.isEmpty,
              owner == identityRevision else { throw BellScreenError.unavailable }
        try await action {
            try await self.client.selectListeningEntry(expectedIdentity: owner, groupId: group, entryId: id,
                                             itemId: itemID)
        }
    }
    func listeningControl(_ command: String, position: TimeInterval) async throws {
        guard position.isFinite else { throw BellScreenError.badResponse }
        let milliseconds = Int64(max(0, min(position, 31_536_000))*1000)
        try await action { try await self.client.listeningTransport(command: command, positionMs: milliseconds) }
    }

    func listeningMediaTransport(group: String, groupEpoch: Int64, itemID: String, entryID: String,
                                 owner: Int64, command: String, position: TimeInterval) async throws {
        guard owner == identityRevision, position.isFinite, let entry = Int64(entryID) else { throw CancellationError() }
        let milliseconds = Int64(max(0, min(position, 31_536_000))*1000)
        try await action {
            try await self.client.listeningMediaTransport(expectedIdentity: owner, groupId: group, expectedGroupEpoch: groupEpoch,
                itemId: itemID, entryId: entry, command: command, positionMs: milliseconds)
        }
    }

    func observeTransitionWithdrawals(_ action: @escaping @MainActor (TransitionWithdrawal) -> Void) {
        withdrawalObservation?.cancel()
        withdrawalObservation = Task { @MainActor [weak self] in
            guard let stream = self?.client.observeTransitionWithdrawals() else { return }
            do {
                for try await event in stream.asAsyncSequence() {
                    guard !Task.isCancelled, let self else { return }
                    let message = TransitionWithdrawal(id: event.id, generation: event.generation, transportRevision: event.transportRevision)
                    action(message)
                }
            } catch {}
        }
    }

    func enableNativeTransitions(_ enabled: Bool) { client.setNativeTransitionsAvailable(available: enabled) }

    func transitionConfiguration() -> TransitionConfiguration {
        let config = client.transitionConfiguration()
        let mode = Self.mapTransitionMode(config.mode)
        return TransitionConfiguration(mode: mode, seconds: Int(config.crossfadeSeconds), available: config.available)
    }

    nonisolated private static func mapTransitionMode(_ mode: BellTransitionMode) -> TransitionMode {
        switch mode {
        case .Gapless: .gapless
        case .Crossfade: .crossfade
        case .AutoMix: .autoMix
        }
    }

    func updateTransitionMode(_ mode: TransitionMode, seconds: Int) async throws {
        let nativeMode: BellTransitionMode
        switch mode {
        case .gapless: nativeMode = .Gapless
        case .crossfade: nativeMode = .Crossfade
        case .autoMix: nativeMode = .AutoMix
        }
        try await action { try await self.client.setTransitionMode(mode: nativeMode, crossfadeSeconds: Int32(max(0,min(seconds,12)))) }
    }

    func reserveTransition() async throws -> TransitionTicket? {
        let box: BridgeObject<BellPreparedTransition>? = try await request {
            let ticket = try await self.client.reserveUpcomingTransition()
            return .some(ticket.map(BridgeObject.init))
        }
        guard let box else { return nil }
        let ticket = box.value
        let identity = identityRevision
        let mode = Self.mapTransitionMode(ticket.mode)
        let stream = Stream { @MainActor [weak self] in
            guard let self, self.identityRevision == identity else { return nil }
            var input: Stream.Input?
            let consumed = box.value.withTransport { path, remote, name, value, user, salt, token in
                input = Self.mapPrivateTransport(path: path, remote: remote, name: name, value: value,
                                                 user: user, salt: salt, token: token, cacheKey: box.value.cacheKey)
                return
            }
            return consumed ? input : nil
        }
        return TransitionTicket(id: ticket.id, generation: ticket.generation, transportRevision: ticket.transportRevision,
                                entryID: String(ticket.entryId), item: Self.makeItem(ticket.item),
                                mode: mode, fadeMs: Int(ticket.fadeDurationMs),
                                requiresRange: ticket.requiresSeekableSource,
                                hints: ticket.hasHints ? (0..<10).map { ticket.hintAt(index: Int32($0)) } : nil,
                                stream: stream)
    }

    func discardTransition(_ withdrawal: TransitionWithdrawal) {
        client.discardPreparedTransition(id: withdrawal.id, generation: withdrawal.generation,
                                         transportRevision: withdrawal.transportRevision)
    }

    func confirmTransition(_ ticket: TransitionTicket, position: TimeInterval) -> TransitionCommit? {
        guard position.isFinite, position >= 0 else { return nil }
        let ms = Int64(min(position, 31_536_000) * 1000)
        guard let result = client.confirmPreparedTransition(id: ticket.id, generation: ticket.generation,
                        transportRevision: ticket.transportRevision, positionMs: ms) else { return nil }
        return TransitionCommit(generation: result.generation, transportRevision: result.transportRevision,
                                entryID: String(result.entryId), queue: queue())
    }

    func releaseRetiredNativeMedia(_ identity: Int64) { client.releaseRetiredNativeMedia(identityRevision: identity) }
    func releaseFailedNativeMedia(generation: Int64, transportRevision: Int64) {
        client.releaseFailedNativeMedia(generation: generation, transportRevision: transportRevision)
    }

    func restore() async throws -> Account? {
        try await action { try await self.client.restore() }
        return try account(from: client.snapshot())
    }

    func detectLoginProtocol(address: String) async throws -> ServerKind? {
        let name: String = try await request {
            let value = try await self.client.detectLoginProtocol(serverURL: address)
            return value
        }
        return name.isEmpty ? nil : ServerKind(rawValue: name)
    }

    func signIn(address: String, username: String, password: String, service: ServerKind) async throws -> Account {
        try await action {
            try await self.client.signInProtocol(serverURL: address, username: username, password: password,
                                       protocolName: service.rawValue)
        }
        guard let account = try account(from: client.snapshot()) else { throw BellScreenError.badResponse }
        return account
    }

    func authorizePlex(address: String?, open: @escaping @MainActor (URL) -> Void) async throws -> [AccountChoice] {
        let browser: (String) -> Void = { value in
            if let url = URL(string: value), url.scheme == "https", url.host == "app.plex.tv",
               url.path == "/auth", url.user == nil, url.password == nil {
                Task { @MainActor in open(url) }
            }
            return
        }
        if let address {
            try await action { try await self.client.authorizePlex(serverURL: address, openBrowser: browser) }
            return []
        }
        return try await request {
            let choices = try await self.client.authorizePlexServers(openBrowser: browser)
            return choices?.map(Self.mapAccountChoice)
        }
    }

    nonisolated private static func mapAccountChoice(_ value: BellAccountChoice) -> AccountChoice {
        AccountChoice(id: value.id, name: value.userName, server: value.serverName,
                      service: value.protocolName, isCurrent: value.isCurrent)
    }

    func selectPlexServer(_ id: String) async throws {
        try await action { try await self.client.selectPlexServer(choiceId: id, address: nil) }
    }

    func savedAccounts() async throws -> [AccountChoice] {
        try await request {
            let choices = try await self.client.savedAccounts()
            return choices?.map(Self.mapAccountChoice)
        }
    }

    func useSavedAccount(_ id: String) async throws {
        try await action { try await self.client.selectSavedAccount(choiceId: id) }
    }

    func accountServerName() async throws -> String {
        let name: String = try await request {
            let value = try await self.client.accountServerName()
            return value
        }
        return name
    }

    func refreshAccountServerName() async throws -> String {
        try await request { try await self.client.refreshAccountServerName() }
    }

    func accountProfile() async throws -> AccountProfile {
        try await request {
            let item = try await self.client.accountProfile()
            return item.map { AccountProfile(isAdministrator:$0.isAdministrator,serverName:$0.serverName, hasQuickConnect: $0.hasQuickConnect,
                                canChangePassword: $0.canChangePassword, canEditAvatar: $0.canEditAvatar,
                                canManageDevices: $0.canManageDevices) }
        }
    }

    func accountAvatar() async throws -> Data? {
        try await request {
            let data = try await self.client.accountAvatar()
            return .some(data.map { $0 as Data })
        }
    }

    func updateAccountAvatar(_ jpeg: Data) async throws {
        try await action { try await self.client.updateAccountAvatar(jpeg: jpeg as NSData) }
    }

    func updatePassword(current: String, replacement: String) async throws {
        try await action { try await self.client.updatePassword(current: current, replacement: replacement) }
    }

    func accountDevices() async throws -> [AccountDevice] {
        try await request {
            let items = try await self.client.accountDevices()
            return items?.map { AccountDevice(id: $0.id, name: $0.name, app: $0.appName,
                                isCurrent: $0.isCurrent, symbol: $0.symbol, rotation: Int($0.rotation)) }
        }
    }

    func removeAccountDevice(_ id: String) async throws {
        try await action { try await self.client.removeAccountDevice(deviceId: id) }
    }

    func authorizeQuickConnect(_ code: String) async throws {
        try await action { try await self.client.authorizeQuickConnect(code: code) }
    }

    func serverConfiguration() -> ServerConfiguration? {
        client.serverConfiguration().map { ServerConfiguration(active: $0.activeAddress, addresses: $0.addresses,
                                                                 addressAssist: $0.addressAssist) }
    }

    func addServerAddress(_ address: String) async throws {
        try await action { try await self.client.addServerAddress(address: address) }
    }

    func useServerAddress(_ address: String) async throws {
        try await action { try await self.client.selectServerAddress(address: address) }
    }

    func removeServerAddress(_ address: String) async throws {
        try await action { try await self.client.removeServerAddress(address: address) }
    }

    func reorderServerAddresses(_ addresses: [String]) async throws {
        try await action { try await self.client.reorderServerAddresses(addresses: addresses) }
    }

    func setAddressAssist(_ enabled: Bool) async throws {
        try await action { try await self.client.setAddressAssist(enabled: enabled) }
    }

    func setForeground(_ active: Bool) { client.setApplicationForeground(value: active) }
    func updateNetwork(connected: Bool, expensive: Bool) {
        client.reportNetworkPath(connected: connected, cellularOrExpensive: expensive)
    }

    func signOut(identity: Int64) async throws {
        guard identityRevision == identity else { throw CancellationError() }
        try await action { try await self.client.signOutAtIdentity(expectedIdentity: identity) }
        if identityRevision == identity + 1 { resetCatalogScope(to: nil) }
    }

    private func account(from value: BellCoreState) throws -> Account? {
        guard let source = value.account else { return nil }
        guard let url = URLComponents(string: source.serverURL), let host = url.host, !host.isEmpty, url.user == nil,
              url.password == nil, url.query == nil, url.fragment == nil else { throw BellScreenError.badResponse }
        return Account(name: source.userName,
                       serverName:source.serverName.trimmingCharacters(in:.whitespacesAndNewlines),
                       address:source.serverURL,service:source.protocolName)
    }

    private func resetCatalogScope(to identity: Int64?) {
        guard catalogIdentity != identity else { return }
        catalogFlight?.task.cancel()
        catalogFlight = nil
        catalogIdentity = identity
        lastRefresh = nil
    }

    func refreshCatalog(force: Bool) async throws {
        try Task.checkCancellation()
        let state = client.snapshot()
        guard state.account != nil else { throw BellScreenError.unauthorized }
        let identity = state.identityRevision
        resetCatalogScope(to: identity)
        if let catalogFlight {
            try await finishCatalogFlight(catalogFlight)
            return
        }
        // A successful same-identity refresh scheduled by visible WebSocket updates also satisfies this read.
        if state.catalogFetched && !force { return }
        if let lastRefresh, clock.now - lastRefresh < .seconds(1) { return }
        catalogFlightID &+= 1
        let task = Task { @MainActor [weak self] in
            guard let self, self.identityRevision == identity else { throw CancellationError() }
            try await self.action {
                try await self.client.refreshLibraryForIdentity(identityRevision: identity)
            }
        }
        let flight = CatalogFlight(id: catalogFlightID, identity: identity, task: task)
        catalogFlight = flight
        try await finishCatalogFlight(flight)
    }

    private func finishCatalogFlight(_ flight: CatalogFlight) async throws {
        let result = await flight.task.result
        if catalogFlight?.id == flight.id { catalogFlight = nil }
        let current = client.snapshot()
        guard !Task.isCancelled, current.identityRevision == flight.identity, catalogIdentity == flight.identity else {
            throw CancellationError()
        }
        do {
            try result.get()
            lastRefresh = clock.now
        } catch is CancellationError { throw CancellationError() }
        catch { if !current.library.isCached { throw error } }
    }

    func collection(_ kind: CollectionKind, start: Int, limit: Int) async throws -> [Item] {
        let owner = identityRevision
        if kind != .downloaded { try await refreshCatalog(force: false) }
        let state = client.snapshot()
        guard !Task.isCancelled, owner == state.identityRevision else { throw CancellationError() }
        return items(from: state, kind: kind, start: start, limit: limit)
    }

    private func items(from state: BellCoreState, kind: CollectionKind, start: Int, limit: Int) -> [Item] {
        let library = state.library
        let source: [BellItem]
        switch kind {
        case .playlists: source = library.playlists
        case .artists: source = library.artists
        case .albums: source = library.albums
        case .songs: source = library.songs
        case .genres: source = library.genres
        case .favorites: source = library.songs.filter(\.isFavorite)
        case .downloaded: source = state.downloadedItems
        case .recentlyAdded: source = library.latest
        case .recentlyPlayed: source = library.recentlyPlayed
        case .recommendations: source = library.recommendations
        }
        return source.dropFirst(max(0, start)).prefix(max(0, limit)).map(Self.makeItem)
    }

    func detail(_ key: DetailKey, start: Int, limit: Int) async throws -> [Item] {
        let result: [Item] = try await request {
            let items = try await self.client.tracks(itemId: key.id)
            return items?.map(Self.makeItem)
        }
        return Array(result.dropFirst(max(0, start)).prefix(max(0, limit)))
    }

    func search(_ term: String) async throws -> [Item] {
        try await request {
            let items = try await self.client.search(query: term)
            return items?.map(Self.makeItem)
        }
    }

    func artwork(for item: Item, pixels: Int) async throws -> Data? {
        let result: Data? = try await request {
            let bytes = try await self.client.artwork(itemId:item.id,width:Int32(pixels),offlineOnly:item.offlineCatalog)
            let result = bytes.map { $0 as Data }
            return .some(result)
        }
        return result
    }

    func artistLogo(for item: Item, pixels: Int) async throws -> Data? {
        let result: Data? = try await request {
            let bytes = try await self.client.artistLogo(itemId:item.id,width:Int32(pixels),offlineOnly:item.offlineCatalog)
            let result = bytes.map { $0 as Data }
            return .some(result)
        }
        return result
    }

    func artistBackdrop(for item: Item, pixels: Int) async throws -> Data? {
        let result: Data? = try await request {
            let bytes = try await self.client.artistBackdrop(itemId:item.id,width:Int32(pixels),offlineOnly:item.offlineCatalog)
            let result = bytes.map { $0 as Data }
            return .some(result)
        }
        return result
    }

    func lyrics(for item: Item, translation: String?) async throws -> Lyrics? {
        let result: Lyrics? = try await request {
            let document = try await self.client.lyricsDetails(itemId: item.id, translationLanguage: translation)
            let result = document.map { source in
                Lyrics(kind: Lyrics.Kind(rawValue: source.kind) ?? .unsynced,
                       language: source.language, translationLanguage: source.translationLanguage,
                       translationLanguages: source.translationLanguages,
                       lines: source.lines.map { line in
                           Lyrics.Line(id: line.id, text: line.text, start: Self.lyricTime(line.startMs),
                                       end: Self.lyricTime(line.endMs), translation: line.translation,
                                       romanization: line.romanization, alignRight: line.alignRight,
                                       isBackground: line.isBackground, language: line.language ?? source.language, parentID: line.parentId,
                                       words: line.words.map { word in
                                           Lyrics.Word(text: word.text, textStartUtf16: Int(word.textStartUtf16),
                                                       textLengthUtf16: Int(word.textLengthUtf16),
                                                       start: Self.lyricTime(word.startMs), end: Self.lyricTime(word.endMs),
                                                       phonetic: word.phonetic)
                                       })
                       })
            }
            return .some(result)
        }
        return result
    }

    nonisolated private static func lyricTime(_ value: Int64) -> TimeInterval? {
        value >= 0 ? Double(value) / 1000 : nil
    }

    func browseMixes() async throws -> [BrowseMix] {
        try await request {
            let list = try await self.client.browseMixes()
            return list?.map { BrowseMix(seed: Self.makeItem($0.seed), tracks: $0.tracks.map(Self.makeItem)) }
        }
    }
    func browseDiscovery() async throws -> BrowseDiscovery {
        let owner = identityRevision
        try await refreshCatalog(force: false)
        guard !Task.isCancelled, owner == identityRevision else { throw CancellationError() }
        let result: BrowseDiscovery = try await request {
            let data = try await self.client.browseDiscovery()
            let value = data.map { data -> BrowseDiscovery in
                var covers: [String: Item] = [:]
                for cover in data.genreCovers { covers[cover.genreId] = Self.makeItem(cover.item) }
                return BrowseDiscovery(
                    station: data.station.map { .init(seed: Self.makeItem($0.seed), companions: $0.companions.map(Self.makeItem)) },
                    related: data.related.map { .init(seed: Self.makeItem($0.seed), albums: $0.albums.map(Self.makeItem)) },
                    genres: data.genres.map { .init(id: $0.key, title: $0.title, albums: $0.albums.map(Self.makeItem)) },
                    genreCovers: covers)
            }
            return value
        }
        guard !Task.isCancelled, owner == identityRevision else { throw CancellationError() }
        return result
    }

    func catalogDetail(_ id: String,offline: Bool) async throws -> CatalogDetail {
        try await request {
            let details = try await self.client.catalogDetails(itemId:id,offlineOnly:offline)
            let value = details.map { item in
                CatalogDetail(item: Self.makeItem(item.item).forCatalog(offline:offline), overview: item.overview,
                    overviewRuns: item.overviewRuns.map { .init(text:$0.text,style:Int($0.style)) },
                    year: item.year.map(Int.init), genres: item.genres, tracks: item.tracks.map { Self.makeItem($0).forCatalog(offline:offline) },
                    albums: item.albums.map { Self.makeItem($0).forCatalog(offline:offline) }, credits: item.credits.enumerated().map { index, group in
                        CatalogDetail.Credits(id: "\(index):\(group.kind)", kind:group.kind,title:group.title,
                            people: group.people.enumerated().map { i, person in
                                CatalogDetail.Person(id: "\(i):\(person.personId ?? person.name)", name: person.name, roles: person.roles,
                                    personID:person.personId,artworkKey:person.artworkKey)
                            })
                    }, canEditPlaylist: item.canEditPlaylist, playlistPublic: item.playlistPublic,
                    canDeleteCollection: item.canDeleteCollection, artistTracksCapped: item.artistTracksCapped,
                    artistTracksCached: item.artistTracksCached, artistPagingAvailable: item.artistPagingAvailable)
            }
            return value
        }
    }

    func artistSongPage(artistID: String, start: Int, count: Int) async throws -> ArtistSongPage {
        try await request {
            let page = try await self.client.artistSongPage(artistId:artistID,startIndex:Int32(start),count:Int32(count))
            return page.map { ArtistSongPage(items:$0.items.map(Self.makeItem),hasNextPage:$0.hasNextPage) }
        }
    }
    func libraryShelves() -> LibraryShelves {
        let catalog = client.snapshot().library
        return LibraryShelves(sections: catalog.librarySections,
                              pins: catalog.pins.map(Self.makeItem))
    }
    func saveLibraryShelves(_ section: [String]) async throws {
        try await action { try await self.client.saveLibrarySections(sections: section) }
    }
    func setPinned(_ item: Item, pinned: Bool) async throws {
        try await action { try await self.client.setPinned(itemId: item.id, pinned: pinned) }
    }
    func editPinnedItems(order: [String], removing: [String], expectedOrder: [String]) async throws {
        try await action { try await self.client.editPinnedItems(order: order, removing: removing,
                                                       expectedOrder: expectedOrder) }
    }
    func suggestLess(_ item: Item) async throws {
        try await action { try await self.client.suggestLess(itemId: item.id) }
    }
    func searchHistory() async throws -> [Item] {
        try await request {
            let items = try await self.client.searchHistory()
            return items?.map(Self.makeItem)
        }
    }
    func updateSearchHistory(_ item: Item, remember: Bool) async throws {
        try await action { try await self.client.updateSearchHistory(itemId: item.id, remember: remember) }
    }
    func renamePlaylist(_ item: Item, name: String) async throws {
        try await action { try await self.client.renamePlaylist(playlistId: item.id, name: name) }
    }
    func setPlaylistCover(_ item: Item, jpeg: Data) async throws {
        try await action { try await self.client.setPlaylistCover(playlistId: item.id, jpeg: jpeg as NSData) }
    }
    func deleteCollection(_ item: Item, identity: Int64) async throws {
        guard identity == identityRevision, !item.offlineCatalog, item.kind == .playlist || item.kind == .album else { throw BellScreenError.unavailable }
        try await action { try await self.client.deleteCatalogItem(itemId:item.id,expectedType:item.kind == .album ? "MusicAlbum":"Playlist",identityRevision:identity) }
    }
    func deleteTrack(_ item: Item, identity: Int64) async throws {
        guard identity==identityRevision,item.kind == .track,item.canDeleteFromLibrary,!item.offlineCatalog else {throw BellScreenError.unavailable}
        try await action {try await self.client.deleteCatalogItem(itemId:item.id,expectedType:"Audio",identityRevision:identity)}
    }
    func storageUsage() async throws -> StorageUsage {
        try await request {
            let usage = try await self.client.storageUsage()
            return usage.map { StorageUsage(audio: $0.downloadedBytes, artwork: $0.artworkCacheBytes,
                                                              streaming: $0.streamingCacheBytes, incomplete: $0.temporaryDownloadBytes) }
        }
    }
    func clearStreamingCache(identity: Int64) async throws {
        try await action { try await self.client.clearStreamingCache(expectedIdentity: identity) }
    }
    func clearArtworkCache() async throws { try await action { try await self.client.clearArtworkCache() } }
    func offlineShelves() async throws -> OfflineShelves {
        try await request {
            let value = try await self.client.offlineCatalog()
            return value.map { OfflineShelves(songs: $0.songs.map { Self.makeItem($0).forCatalog(offline:true) }, albums: $0.albums.map { Self.makeItem($0).forCatalog(offline:true) },
                                                                artists: $0.artists.map { Self.makeItem($0).forCatalog(offline:true) }, playlists: $0.playlists.map { Self.makeItem($0).forCatalog(offline:true) }) }
        }
    }
    func pendingDownloads() async throws -> [PendingDownload] {
        try await request {
            let values = try await self.client.pendingDownloads()
            return values?.map { PendingDownload(id: $0.itemId, title: $0.title, received: $0.receivedBytes,
                                                                    expected: $0.expectedBytes >= 0 ? $0.expectedBytes : nil) }
        }
    }
    func importAudio(_ url: URL, progress: @escaping @MainActor (Int64, Int64) -> Void) async throws -> Item {
        let owner = identityRevision
        return try await request {
            let item = try await self.client.importAudio(url: url as NSURL, progress: { received, total in
                Task { @MainActor [weak self] in
                    guard self?.identityRevision == owner else { return }
                    progress(received, total)
                }
            })
            return item.map(Self.makeItem)
        }
    }

    func downloadCollection(_ item: Item, progress: @escaping @MainActor (Int64, Int64) -> Void) async throws {
        let owner = identityRevision
        try await action {
            try await self.client.downloadCollection(itemId: item.id, progress: { part, total in
                let count = part, size = total
                Task { @MainActor [weak self] in
                    guard self?.identityRevision == owner else { return }
                    progress(count, size)
                }
                return
            })
        }
    }
    func settings() -> [NativeSetting] {
        client.settingDefinitions().map { NativeSetting(key: $0.key, defaultValue: $0.defaultValue,
                                                         options: $0.options, accountScoped: $0.accountScoped) }
    }

    func queue() -> Queue { projectQueue(client.snapshot()) }

    // Shared by command replies, identity restores and structure events on the main actor.
    // A 10k-entry queue must not be bridged anew for each observer of the same edge.
    private func projectQueue(_ state: BellCoreState) -> Queue {
        let stamp = Queue.Stamp(owner: state.identityRevision, revision: state.queueRevision,
                                generation: state.queue.generation)
        if let cachedQueue, cachedQueue.stamp == stamp { return cachedQueue }
        var value = Self.makeQueue(state.queue)
        value.stamp = stamp
        cachedQueue = value
        return value
    }
    func checkpoint() -> (position: TimeInterval, generation: Int64) {
        let queue = client.snapshot().queue
        return (Double(queue.positionMs) / 1000, queue.generation)
    }

    func replaceQueue(with items: [Item], startIndex: Int) async throws -> QueueSelection {
        let ids = items.map(\.id)
        return try await selection {
            try await self.client.openQueue(itemIds: ids, index: Int32(startIndex), startPositionMs: 0)
        }
    }

    func select(entryID: String) async throws -> QueueSelection {
        guard let id = Int64(entryID), id > 0 else { throw BellScreenError.badResponse }
        return try await selection { try await self.client.selectQueueEntry(entryId: id) }
    }

    func resumeSelection() async throws -> QueueSelection {
        try await selection { try await self.client.resumeSelection() }
    }

    func seekSelection(position: TimeInterval, generation: Int64) async throws -> QueueSelection {
        let milliseconds = Int64(min(max(position, 0), 31_536_000) * 1000)
        return try await selection { try await self.client.seekSelection(positionMs: milliseconds, generation: generation) }
    }

    func beginLocalSeek(position: TimeInterval, generation: Int64, transportRevision: Int64) async throws -> LocalSeekTicket {
        let ms = Int64(min(max(position, 0), 31_536_000) * 1000)
        let value: BridgeObject<BellLocalSeek> = try await request {
            let ticket = try await self.client.beginLocalSeek(positionMs: ms, generation: generation, transportRevision: transportRevision)
            return ticket.map(BridgeObject.init)
        }
        let ticket = value.value
        return LocalSeekTicket(milliseconds: ticket.positionMs, generation: ticket.generation,
                               transportRevision: ticket.transportRevision, priorRevision: ticket.priorTransportRevision,
                               wasPaused: ticket.wasPaused, admit: { value.value.admit() })
    }

    func rejectLocalSeek(generation: Int64, transportRevision: Int64) -> Bool {
        client.rejectLocalSeek(generation: generation, transportRevision: transportRevision)
    }

    func acknowledgePausedSeek(generation: Int64, transportRevision: Int64,
                               requestedPositionMs: Int64, decodedPositionUs: Int64) -> Bool {
        client.acknowledgePausedSeek(generation: generation, transportRevision: transportRevision,
                                    requestedPositionMs: requestedPositionMs, decodedPositionUs: decodedPositionUs)
    }

    func step(_ delta: Int) async throws -> QueueSelection {
        try await selection {
            if delta < 0 { return try await self.client.previous() }
            return try await self.client.next()
        }
    }

    func shuffleQueue() async throws -> Queue {
        try await action { try await self.client.toggleShuffle() }
        return queue()
    }

    func repeatQueue() async throws -> Queue {
        try await action { try await self.client.cycleRepeat() }
        return queue()
    }

    func setAutoPlay(_ enabled: Bool) async throws -> Queue {
        try await action { try await self.client.setAutoPlay(enabled: enabled) }
        return queue()
    }

    func clearConfirmedQueue(history: Bool, stamp: Queue.Stamp, group: String?, groupEpoch: Int64, occurrence: String?) async throws -> Queue {
        guard stamp.owner == identityRevision else { throw CancellationError() }
        let key: Int64
        if let occurrence {
            guard let valid = Int64(occurrence), valid > 0 else { throw CancellationError() }
            key = valid
        } else { key = 0 }   // real queue keys start at one
        try await action {
            try await self.client.clearConfirmedQueue(historyOnly: history, expectedIdentity: stamp.owner,
                expectedRevision: stamp.revision, expectedGeneration: stamp.generation, expectedOccurrence: key,
                expectedGroupId: group, expectedGroupEpoch: groupEpoch)
        }
        return queue()
    }

    func createStation(_ seed: Item) async throws -> QueueSelection? {
        try await optionalSelection { try await self.client.createStation(seedId: seed.id) }
    }

    func playHistory(_ id: String) async throws -> QueueSelection? {
        guard let entry = Int64(id), entry > 0 else { throw BellScreenError.badResponse }
        return try await optionalSelection { try await self.client.playHistory(entryId: entry) }
    }

    func advanceAfterTrack(_ generation: Int64) async throws -> QueueSelection? {
        try await optionalSelection { try await self.client.advanceAfterTrack(generation: generation) }
    }

    private func optionalSelection(_ begin: () async throws -> BellPlaybackLoad?) async throws -> QueueSelection? {
        let load: BellPlaybackLoad? = try await request { .some(try await begin()) }
        return try load.map { try mapSelection(BridgeObject($0)) }
    }

    func enqueue(_ item: Item, next: Bool) async throws -> Queue {
        try await action { try await self.client.enqueue(itemIds: [item.id], next: next) }
        return queue()
    }

    func remove(entryID: String) async throws -> Queue {
        guard let id = Int64(entryID), id > 0 else { throw BellScreenError.badResponse }
        try await action { try await self.client.removeQueueEntry(entryId: id) }
        return queue()
    }

    func move(entryID: String, to index: Int) async throws -> Queue {
        let state = client.snapshot().queue
        let first = Int(state.currentIndex) + 1
        guard let target = Int64(entryID), first >= 0, first <= state.entries.count,
              let original = state.entries.firstIndex(where: { $0.id == target }),
              original >= first, index >= first else { throw BellScreenError.unavailable }
        let remainder = state.entries.filter { $0.id != target }
        let before = index < remainder.count ? remainder[index].id : 0
        try await action { try await self.client.moveQueueEntry(entryId: target, beforeEntryId: before) }
        return queue()
    }

    func report(generation: Int64, transportRevision: Int64, position: TimeInterval, paused: Bool, ended: Bool) {
        guard position.isFinite, position >= 0 else { return }
        let milliseconds = Int64(min(position, 31_536_000) * 1000)
        client.reportNativePlayback(generation: generation, transportRevision: transportRevision,
                                    positionMs: milliseconds, paused: paused, ended: ended)
    }

    func reportNativeBuffering(generation: Int64, transportRevision: Int64, buffering: Bool, latencyMs: Int64) {
        client.reportNativeBuffering(generation: generation, transportRevision: transportRevision,
                                     buffering: buffering, processingLatencyMs: latencyMs)
    }

    func canReopenByTime(generation: Int64, transportRevision: Int64) -> Bool {
        client.canReopenByTime(generation: generation, transportRevision: transportRevision)
    }
    func reportSeekability(generation: Int64, transportRevision: Int64, seekable: Bool) {
        client.reportNativeSeekability(generation: generation, transportRevision: transportRevision, canSeek: seekable)
    }

    func saveCheckpoint() { client.savePlaybackCheckpoint() }

    func download(_ item: Item, progress: @escaping @MainActor (Int64, Int64) -> Void) async throws {
        let owner = identityRevision
        try await action {
            try await self.client.downloadItem(itemId: item.id, progress: { written, total in
                let amount = written
                let size = total
                Task { @MainActor [weak self] in
                    guard self?.identityRevision == owner else { return }
                    progress(amount, size)
                }
                return
            })
        }
    }

    func downloadedCollectionIDs(identity: Int64) -> Set<String> {
        Set(client.downloadedCollectionIds(expectedIdentity: identity))
    }

    func removeDownload(_ item: Item, identity: Int64) async throws {
        guard identity == identityRevision else { throw CancellationError() }
        try await action { try await self.client.removeDownload(itemId: item.id, expectedIdentity: identity) }
    }

    func removeCollectionDownload(_ item: Item, identity: Int64) async throws {
        guard identity==identityRevision,item.kind == .album || item.kind == .playlist else {throw BellScreenError.unavailable}
        try await action {try await self.client.removeDownload(itemId:item.id,expectedIdentity:identity)}
    }

    func setFavorite(_ item: Item, favorite: Bool) async throws {
        try await action { try await self.client.setFavorite(itemId: item.id, favorite: favorite) }
    }

    func addToPlaylist(_ items: [Item], playlistID: String) async throws {
        try await action { try await self.client.addToPlaylist(playlistId: playlistID, itemIds: items.map(\.id)) }
    }

    func createPlaylist(_ name: String, items: [Item]) async throws -> String {
        try await request {
            let value = try await self.client.createPlaylist(name:name,itemIds:items.map(\.id))
            return value
        }
    }

    func setting(_ key: String) -> String? { client.setting(key: key) }

    func setSetting(_ key: String, value: String) async throws {
        try await action { try await self.client.setSetting(key: key, value: value) }
    }

    func setAccountSetting(_ key: String, value: String, identity: Int64) async throws {
        try await action {
            try await self.client.setSettingAtIdentity(key: key, value: value, expectedIdentityRevision: identity)
        }
    }

    private func selection(_ begin: () async throws -> BellPlaybackLoad?) async throws -> QueueSelection {
        let load: BellPlaybackLoad = try await request { try await begin() }
        return try mapSelection(BridgeObject(load))
    }

    private func mapSelection(_ boxed: BridgeObject<BellPlaybackLoad>) throws -> QueueSelection {
        let load = boxed.value
        let state = client.snapshot()
        guard load.generation == state.queue.generation, load.transportRevision > 0 else { throw CancellationError() }
        let identity = state.identityRevision
        let stream = Stream(timeOriginMs: load.timeOriginMs, localFile: load.isLocalFile) { @MainActor [weak self] in
            guard let self, self.identityRevision == identity else { return nil }
            var input: Stream.Input?
            let consumed = boxed.value.withTransportV2 { path, remote, name, value, user, salt, token in
                input = Self.mapPrivateTransport(path: path, remote: remote, name: name, value: value,
                                                 user: user, salt: salt, token: token, cacheKey: boxed.value.cacheKey)
                return
            }
            BellPlaybackDiagnostics.event(consumed && input != nil ? .kmpTransportConsumed : .kmpTransportRejected)
            return consumed ? input : nil
        }
        BellPlaybackDiagnostics.event(.kmpSelectionReady)
        return QueueSelection(queue: projectQueue(state), item: Self.makeItem(load.item), stream: stream,
                              position: Double(load.positionMs) / 1000, generation: load.generation,
                              transportRevision: load.transportRevision)
    }

    nonisolated private static func mapPrivateTransport(path: String?, remote: String?, name: String?,
                                                        value: String?, user: String?, salt: String?, token: String?, cacheKey: String?) -> Stream.Input? {
        if let path, !path.isEmpty, remote == nil, name == nil, value == nil,
           user == nil, salt == nil, token == nil { return .file(URL(fileURLWithPath: path)) }
        guard let remote, let url = URL(string: remote), let host = url.host, !host.isEmpty,
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              url.user == nil, url.password == nil, url.fragment == nil else { return nil }
        if let user, let salt, let token, name == nil, value == nil {
            return .subsonic(url: url, user: user, salt: salt, token: token, cacheKey: cacheKey)
        }
        if user == nil, salt == nil, token == nil, (name == nil) == (value == nil) {
            return .authenticated(url: url, headerName: name, headerValue: value, cacheKey: cacheKey)
        }
        return nil
    }

    private func action(_ begin: () async throws -> Void) async throws {
        do { try await begin(); try Task.checkCancellation() }
        catch let error as BellRequestError { throw Self.makeError(error.failure) }
    }
    private func request<Value>(_ begin: () async throws -> Value?) async throws -> Value {
        do {
            let result = try await begin()
            try Task.checkCancellation()
            guard let result else { throw BellScreenError.badResponse }
            return result
        } catch let error as BellRequestError {
            let failure = error.failure
            BellPlaybackDiagnostics.coreFailure(failure.code, status: Int(failure.httpStatus))
            throw Self.makeError(failure)
        }
    }
}
