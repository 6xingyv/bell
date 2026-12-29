// SPDX-License-Identifier: LicenseRef-Mocha-1.0
#if canImport(NowPlaying)
import Foundation
import Observation
import NowPlaying
import OSLog
import UIKit

@available(iOS 27.0, *)
@MainActor
final class BellLocalNowPlaying27 {
    @MainActor @Observable
    final class Representation: MediaSessionRepresentable {
        struct State {
            let owner: BellMediaSession.Context
            let music: MusicContent
            var playback: MediaPlaybackSnapshot
            let elapsed: TimeInterval?
            let timestamp: Date?
            var allowed: Set<BellMediaSession.Action.Kind>
            let artworkID: String?
        }
        let id = UUID().uuidString
        let identity: Int64
        let accountSession: UInt64
        var state: State?
        @ObservationIgnored var onAction: (@MainActor (BellMediaSession.Action, BellMediaSession.Context) -> Void)?
        init(owner: BellMediaSession.Context) {
            identity = owner.identity
            accountSession = owner.session
        }
        var content: (any MediaContentRepresentable)? { state?.music }
        var playbackSnapshot: MediaPlaybackSnapshot? { state?.playback }
        func acceptsArtwork(_ id: String) -> Bool { state?.artworkID == id }
        private func dispatch(_ action: BellMediaSession.Action, owner: BellMediaSession.Context) throws {
            guard let state, state.owner == owner, state.allowed.contains(action.kind), let onAction else {
                throw CancellationError()
            }
            if case let .seek(position) = action { guard position.isFinite, position >= 0 else { throw CancellationError() } }
            onAction(action, owner)
        }
        var commands: [MediaCommand] {
            guard let state else { return [] }
            let owner = state.owner
            return [
                .play { [weak self] in guard let self else { throw CancellationError() }; try await self.dispatch(.play, owner: owner) }.enabled(state.allowed.contains(.play)),
                .pause { [weak self] in guard let self else { throw CancellationError() }; try await self.dispatch(.pause, owner: owner) }.enabled(state.allowed.contains(.pause)),
                .togglePlayPause { [weak self] in guard let self else { throw CancellationError() }; try await self.dispatch(.toggle, owner: owner) }.enabled(state.allowed.contains(.toggle)),
                .next { [weak self] in guard let self else { throw CancellationError() }; try await self.dispatch(.next, owner: owner) }.enabled(state.allowed.contains(.next)),
                .previous { [weak self] in guard let self else { throw CancellationError() }; try await self.dispatch(.previous, owner: owner) }.enabled(state.allowed.contains(.previous)),
                .seekToPosition { [weak self] value in guard let self else { throw CancellationError() }; try await self.dispatch(.seek(value), owner: owner) }.enabled(state.allowed.contains(.seek))
            ]
        }
    }
    private var representation: Representation?
    private var session: MediaSession<Representation>?
    private var artworkItem: String?
    private var artworkImage: UIImage?
    private var artworkID: String?
    private var artwork: Artwork?
    private var audioActive = false
    private var audible = false
    private var foreground = false
    private var claimEpoch: UInt64 = 0
    private static let logger = Logger(subsystem: "com.mocharealm.bell", category: "NowPlaying")
    private var applicationAttempts = 0
    private var systemAttempts = 0
    private var claimTask: Task<Void, Never>?
    private var priorRoleFence: Task<Void, Never>?

    func update(context: BellMediaSession.Context, item: Item, image: UIImage?, snapshot: PlaybackSnapshot,
                canPrevious: Bool, canNext: Bool, canSeek: Bool, audioActive: Bool, foreground: Bool,
                priorRoleFence: Task<Void, Never>? = nil,
                onAction: @escaping @MainActor (BellMediaSession.Action, BellMediaSession.Context) -> Void) {
        guard context.device == nil, item.id == context.item,
              snapshot.status != .idle, snapshot.status != .failed, snapshot.status != .ended else { clear(); return }
        if representation?.identity != context.identity || representation?.accountSession != context.session {
            clear()
            representation = Representation(owner: context)
        }
        guard let model = representation else { return }
        self.priorRoleFence = priorRoleFence
        updateAudioActive(audioActive)
        if foreground && !self.foreground {
            systemAttempts = 0
            if session?.isApplicationPrimary != true { applicationAttempts = 0 }
        }
        self.foreground = foreground
        model.onAction = onAction
        let duration = (snapshot.duration ?? item.duration).flatMap { $0.isFinite && $0 > 0 ? $0 : nil }
        let actual = snapshot.presentation
        let hasPosition = snapshot.elapsedKnown && snapshot.position.isFinite && snapshot.position >= 0
        let playing = audioActive && snapshot.status == .playing && !snapshot.outputQuiescent && actual != nil && hasPosition
        audible = playing
        let elapsed = hasPosition ? min(duration ?? .greatestFiniteMagnitude, max(0, snapshot.position)) : nil
        let time: Date? = elapsed.map { _ in
            guard let actual else { return Date() }
            let age = actual.receivedAt.duration(to: ContinuousClock().now).components
            let seconds = max(0, Double(age.seconds) + Double(age.attoseconds) / 1e18)
            return Date().addingTimeInterval(-seconds)
        }
        if artworkItem != item.id || artworkImage !== image {
            artworkItem = item.id
            artworkImage = image
            artworkID = nil
            artwork = nil
            if let bytes = image?.pngData() {
                let key = UUID().uuidString
                artworkID = key
                artwork = Artwork(id: key) { [weak model] _ in
                    guard await model?.acceptsArtwork(key) == true else { throw CancellationError() }
                    return try ArtworkRepresentation(data: bytes)
                }
            }
        }
        let content = MusicContent(id: model.id + "/" + item.id, songTitle: item.title,
                                   artistName: item.subtitle, albumName: item.album ?? "", type: .audio,
                                   duration: duration.map { .finite($0) }, artwork: artwork)
        let loading = snapshot.status == .loading
        var allowed: Set<BellMediaSession.Action.Kind> = [.toggle]
        if !playing && !loading { allowed.insert(.play) }
        if playing || loading { allowed.insert(.pause) }
        if canPrevious { allowed.insert(.previous) }
        if canNext { allowed.insert(.next) }
        if canSeek && !loading && duration != nil { allowed.insert(.seek) }
        model.state = .init(owner: context, music: content,
                            playback: .init(state: playing ? .playing(rate: 1) : .paused,
                                            defaultPlaybackRate: 1, elapsedTime: elapsed, timestamp: time),
                            elapsed: elapsed, timestamp: time, allowed: allowed, artworkID: artworkID)
        if playing && session == nil { session = MediaSession(model) }
        driveClaim()
    }

    func audioSessionDeactivated() {
        updateAudioActive(false)
        audible = false
        if var state = representation?.state {
            state.playback = .init(state: .paused, elapsedTime: state.elapsed, timestamp: state.timestamp)
            state.allowed.remove(.pause); state.allowed.insert(.play)
            representation?.state = state
        }
    }

    func claimDrainFence() -> Task<Void, Never>? { claimTask }

    func awaitClaimDrain() async {
        let pending = claimTask
        await pending?.value
    }

    func clear() {
        representation?.state = nil
        representation?.onAction = nil
        representation = nil
        artwork = nil; artworkID = nil; artworkImage = nil; artworkItem = nil
        session = nil
        audioActive = false; audible = false; foreground = false
        applicationAttempts = 0; systemAttempts = 0
        claimEpoch &+= 1
        priorRoleFence = nil
        claimTask?.cancel()
    }

    private func updateAudioActive(_ active: Bool) {
        guard active != audioActive else { return }
        audioActive = active
        claimEpoch &+= 1
        applicationAttempts = 0; systemAttempts = 0
        claimTask?.cancel()
    }

    private func claimIsValid(epoch: UInt64, target: MediaSession<Representation>) -> Bool {
        guard !Task.isCancelled else { return false }
        return claimEpoch == epoch && session === target && audioActive && audible
    }

    private func driveClaim() {
        guard claimTask == nil, audioActive, audible, let target = session else { return }
        let mayClaimSystem = foreground && UIApplication.shared.applicationState == .active
        if target.isApplicationPrimary { applicationAttempts = 3 }
        if target.isSystemPrimary { systemAttempts = 3 }
        let applicationPending = !target.isApplicationPrimary && applicationAttempts < 3
        let systemPending = mayClaimSystem && !target.isSystemPrimary && systemAttempts < 3
        guard applicationPending || systemPending else { return }
        let epoch = claimEpoch
        let previousRole = priorRoleFence
        claimTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer { self.claimTask = nil; self.driveClaim() }
            guard self.claimIsValid(epoch: epoch, target: target) else { return }
            await previousRole?.value
            guard self.claimIsValid(epoch: epoch, target: target) else { return }
            if !target.isApplicationPrimary && self.applicationAttempts < 3 {
                self.applicationAttempts += 1
                do {
                    try await target.requestToBecomeApplicationPrimary()
                    // A successful request is not a guarantee of immediate promotion.
                    guard self.claimIsValid(epoch: epoch, target: target) else { return }
                    Self.logger.info("local application primary requested; observed=\(target.isApplicationPrimary)")
                    self.applicationAttempts = 3
                } catch {
                    guard self.claimIsValid(epoch: epoch, target: target) else { return }
                    Self.logger.error("local application primary failed code=\((error as NSError).code, privacy: .public)")
                    try? await Task.sleep(for: .seconds(self.applicationAttempts))
                    return
                }
            }
            guard self.claimIsValid(epoch: epoch, target: target), self.foreground,
                  UIApplication.shared.applicationState == .active else { return }
            if !target.isSystemPrimary && self.systemAttempts < 3 {
                self.systemAttempts += 1
                do {
                    try await target.requestToBecomeSystemPrimary()
                    guard self.claimIsValid(epoch: epoch, target: target) else { return }
                    Self.logger.info("local system primary requested; observed=\(target.isSystemPrimary)")
                    // Never continually steal system primary from other apps.
                    self.systemAttempts = 3
                } catch {
                    guard self.claimIsValid(epoch: epoch, target: target) else { return }
                    Self.logger.error("local system primary failed code=\((error as NSError).code, privacy: .public)")
                    try? await Task.sleep(for: .seconds(self.systemAttempts))
                }
            }
        }
    }
}
#endif
