// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import BellAudioLink

enum BellScreenError: LocalizedError {
    case offline, unauthorized, configuration, unavailable, playback, badResponse, queueEnd, other(String)
    case plexAuthorizationRequired, usernameRequired
    var errorDescription: String? {
        switch self {
        case .offline: String(localized: "Bell couldn’t reach your music server.")
        case .unauthorized: String(localized: "The server rejected your sign-in. Check your username and password.")
        case .configuration: String(localized: "Enter a valid server address.")
        case .plexAuthorizationRequired: String(localized: "Choose Plex and authorize this app in your browser.")
        case .usernameRequired: String(localized: "Enter your username to sign in.")
        case .unavailable: String(localized: "This operation is not available on this server.")
        case .playback: String(localized: "Bell couldn’t start playback.")
        case .queueEnd: String(localized: "There are no more tracks in this queue.")
        case .badResponse: String(localized: "The server returned a response Bell couldn’t read.")
        case .other(let validatedMessage): validatedMessage
        }
    }
}

@MainActor
protocol BellCore: AnyObject {
    var supportsLyrics: Bool { get }
    var canDownload: Bool { get }
    var identityRevision: Int64 { get }
    var collections: [CollectionKind] { get }
    func observe(_ action: @escaping @MainActor (Account?, Queue, Int64) -> Void)
    func observeCatalog(_ action: @escaping @MainActor (Int64, Int64) -> Void)
    func observeQueueStructure(_ action: @escaping @MainActor (Queue) -> Void)
    func projectCatalog(_ kinds: [CollectionKind], identity: Int64, revision: Int64) -> [CollectionKind: [Item]]?
    func observeDirectOverlap(_ action: @escaping @MainActor (RemoteMixPoint?) -> Void)
    func reportDirectOverlap(transitionId: Int64, generation: Int64, transportRevision: Int64,
                             point: PlaybackSnapshot.DirectOverlap, progress: Float, autoMix: Bool)
    func observeRemote(_ action: @escaping @MainActor (RemoteModelState) -> Void)
    func observeListening(_ action: @escaping @MainActor (ListeningModelState) -> Void)
    func observeNativeVolumeIntents(_ action: @escaping @MainActor (NativeVolumeIntent) -> Void)
    func isNativeVolumeIntentCurrent(_ event: NativeVolumeIntent) -> Bool
    func reportNativeVolume(identity: Int64, percent: Int)
    func observePlaybackDirectives(_ action: @escaping @MainActor (PlaybackDirective) -> Void)
    func directiveIsCurrent(_ event: PlaybackDirective) -> Bool
    func acknowledge(_ event: PlaybackDirective, accepted: Bool)
    func showRemoteBrowser(_ visible: Bool)
    func showCatalog(_ visible: Bool)
    func updateDeviceAppearance(deviceType: String, rotation: Int)
    func refreshRemoteDevices() async throws
    func selectRemoteDevice(_ id: String?) async throws
    func enableNativeHandoff(_ enabled: Bool)
    func transferListeningOutput(_ id: String?) async throws
    func remotePlay(device: String, items: [Item], start: Int, mode: RemoteInsert) async throws
    func remoteMediaSampleAge(sampledAt: Int64) -> Int64
    func remoteMediaAuthorization(deviceID: String, itemID: String, entryID: String?, owner: Int64) -> String?
    func remoteTransport(device: String, command: RemoteControl, position: TimeInterval) async throws
    func remoteMediaTransport(device: String, itemID: String, entryID: String?, owner: Int64,
                              command: RemoteControl, position: TimeInterval) async throws
    func remoteVolume(device: String, percent: Int) async throws
    func remoteJump(device: String, entry: String) async throws
    func refreshListening() async throws
    func createListening(_ name: String) async throws
    func joinListening(_ id: String) async throws
    func leaveListening(group: String, owner: Int64, groupEpoch: Int64) async throws
    func listeningQueue(_ items: [Item], start: Int, position: TimeInterval) async throws
    func selectListeningEntry(_ entry: String, itemID: String, group: String, owner: Int64) async throws
    func listeningControl(_ command: String, position: TimeInterval) async throws
    func listeningMediaTransport(group: String, groupEpoch: Int64, itemID: String, entryID: String,
                                 owner: Int64, command: String, position: TimeInterval) async throws
    func observeTransitionWithdrawals(_ action: @escaping @MainActor (TransitionWithdrawal) -> Void)
    func enableNativeTransitions(_ enabled: Bool)
    func transitionConfiguration() -> TransitionConfiguration
    func updateTransitionMode(_ mode: TransitionMode, seconds: Int) async throws
    func reserveTransition() async throws -> TransitionTicket?
    func discardTransition(_ withdrawal: TransitionWithdrawal)
    func confirmTransition(_ ticket: TransitionTicket, position: TimeInterval) -> TransitionCommit?
    func releaseRetiredNativeMedia(_ identity: Int64)
    func releaseFailedNativeMedia(generation: Int64, transportRevision: Int64)
    func restore() async throws -> Account?
    func detectLoginProtocol(address: String) async throws -> ServerKind?
    func signIn(address: String, username: String, password: String, service: ServerKind) async throws -> Account
    func authorizePlex(address: String?, open: @escaping @MainActor (URL) -> Void) async throws -> [AccountChoice]
    func selectPlexServer(_ id: String) async throws
    func savedAccounts() async throws -> [AccountChoice]
    func useSavedAccount(_ id: String) async throws
    func accountServerName() async throws -> String
    func refreshAccountServerName() async throws -> String
    func accountProfile() async throws -> AccountProfile
    func accountAvatar() async throws -> Data?
    func updateAccountAvatar(_ jpeg: Data) async throws
    func updatePassword(current: String, replacement: String) async throws
    func accountDevices() async throws -> [AccountDevice]
    func removeAccountDevice(_ id: String) async throws
    func authorizeQuickConnect(_ code: String) async throws
    func serverConfiguration() -> ServerConfiguration?
    func addServerAddress(_ address: String) async throws
    func useServerAddress(_ address: String) async throws
    func removeServerAddress(_ address: String) async throws
    func reorderServerAddresses(_ addresses: [String]) async throws
    func setAddressAssist(_ enabled: Bool) async throws
    func setForeground(_ active: Bool)
    func updateNetwork(connected: Bool, expensive: Bool)
    func signOut(identity: Int64) async throws
    func refreshCatalog(force: Bool) async throws
    func collection(_ kind: CollectionKind, start: Int, limit: Int) async throws -> [Item]
    func detail(_ key: DetailKey, start: Int, limit: Int) async throws -> [Item]
    func search(_ term: String) async throws -> [Item]
    func artistBackdrop(for item: Item,pixels: Int) async throws -> Data?
    func artistLogo(for item: Item,pixels: Int) async throws -> Data?
    func artwork(for item: Item, pixels: Int) async throws -> Data?
    func lyrics(for item: Item, translation: String?) async throws -> Lyrics?
    func browseMixes() async throws -> [BrowseMix]
    func browseDiscovery() async throws -> BrowseDiscovery
    func catalogDetail(_ id: String,offline: Bool) async throws -> CatalogDetail
    func artistSongPage(artistID: String, start: Int, count: Int) async throws -> ArtistSongPage
    func libraryShelves() -> LibraryShelves
    func saveLibraryShelves(_ section: [String]) async throws
    func setPinned(_ item: Item, pinned: Bool) async throws
    func editPinnedItems(order: [String], removing: [String], expectedOrder: [String]) async throws
    func suggestLess(_ item: Item) async throws
    func searchHistory() async throws -> [Item]
    func updateSearchHistory(_ item: Item, remember: Bool) async throws
    func renamePlaylist(_ item: Item, name: String) async throws
    func setPlaylistCover(_ item: Item, jpeg: Data) async throws
    func deleteCollection(_ item: Item, identity: Int64) async throws
    func deleteTrack(_ item: Item, identity: Int64) async throws
    func storageUsage() async throws -> StorageUsage
    func clearStreamingCache(identity: Int64) async throws
    func clearArtworkCache() async throws
    func offlineShelves() async throws -> OfflineShelves
    func pendingDownloads() async throws -> [PendingDownload]
    func importAudio(_ url: URL, progress: @escaping @MainActor (Int64, Int64) -> Void) async throws -> Item
    func downloadCollection(_ item: Item, progress: @escaping @MainActor (Int64, Int64) -> Void) async throws
    func settings() -> [NativeSetting]
    func queue() -> Queue
    func checkpoint() -> (position: TimeInterval, generation: Int64)
    func replaceQueue(with items: [Item], startIndex: Int) async throws -> QueueSelection
    func enqueue(_ item: Item, next: Bool) async throws -> Queue
    func remove(entryID: String) async throws -> Queue
    func move(entryID: String, to index: Int) async throws -> Queue
    func select(entryID: String) async throws -> QueueSelection
    func resumeSelection() async throws -> QueueSelection
    func seekSelection(position: TimeInterval, generation: Int64) async throws -> QueueSelection
    func beginLocalSeek(position: TimeInterval, generation: Int64, transportRevision: Int64) async throws -> LocalSeekTicket
    func rejectLocalSeek(generation: Int64, transportRevision: Int64) -> Bool
    func acknowledgePausedSeek(generation: Int64, transportRevision: Int64,
                               requestedPositionMs: Int64, decodedPositionUs: Int64) -> Bool
    func step(_ delta: Int) async throws -> QueueSelection
    func shuffleQueue() async throws -> Queue
    func repeatQueue() async throws -> Queue
    func setAutoPlay(_ enabled: Bool) async throws -> Queue
    func clearConfirmedQueue(history: Bool, stamp: Queue.Stamp, group: String?, groupEpoch: Int64, occurrence: String?) async throws -> Queue
    func createStation(_ seed: Item) async throws -> QueueSelection?
    func playHistory(_ id: String) async throws -> QueueSelection?
    func advanceAfterTrack(_ generation: Int64) async throws -> QueueSelection?
    func report(generation: Int64, transportRevision: Int64, position: TimeInterval, paused: Bool, ended: Bool)
    func reportNativeBuffering(generation: Int64, transportRevision: Int64, buffering: Bool, latencyMs: Int64)
    func canReopenByTime(generation: Int64, transportRevision: Int64) -> Bool
    func reportSeekability(generation: Int64, transportRevision: Int64, seekable: Bool)
    func saveCheckpoint()
    func download(_ item: Item, progress: @escaping @MainActor (Int64, Int64) -> Void) async throws
    func downloadedCollectionIDs(identity: Int64) -> Set<String>
    func removeDownload(_ item: Item, identity: Int64) async throws
    func removeCollectionDownload(_ item: Item, identity: Int64) async throws
    func setFavorite(_ item: Item, favorite: Bool) async throws
    func addToPlaylist(_ items: [Item], playlistID: String) async throws
    func createPlaylist(_ name: String, items: [Item]) async throws -> String
    func setting(_ key: String) -> String?
    func setSetting(_ key: String, value: String) async throws
    func setAccountSetting(_ key: String, value: String, identity: Int64) async throws
}
