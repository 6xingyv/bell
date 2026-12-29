// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import NowPlaying
import UIKit
import OSLog

/// Serializes system operations across suspensions. Clearing or changing route
/// revokes credentials synchronously, before any asynchronous system cleanup.
@available(iOS 27.0, *)
@MainActor
final class BellRemoteMediaPublisher {
    private typealias Session = RemoteMediaSession<BellRemoteMediaAttributes>
    private var session: Session?
    private var desired: BellRemoteMediaAttributes?
    private var applied: BellRemoteMediaAttributes?
    private var grant: BellRemoteMediaGrant?
    private var artworkID: String?
    private var foreground = false
    private var needsPrimary = false
    private var primaryAttempts = 0
    private static let logger = Logger(subsystem: "com.mocharealm.bell", category: "RemoteMediaPublisher")
    private var task: Task<Void, Never>?
    private var initialized = false
    private var revision: UInt64 = 0

    /// Remove a previous process's grant and schedule removal of orphan sessions.
    init() { revoke() }

    /// Renew authority only with an authenticated fresh roster observation.
    /// Revoke before changes of account, active route or listening group.
    func publish(_ attributes: BellRemoteMediaAttributes?,
                 authorization: BellRemoteMediaGrant?, foreground: Bool,
                 priorRoleFence: Task<Void, Never>? = nil,
                 artwork: BellRemoteMediaArtwork? = nil) {
        let becameForeground = foreground && !self.foreground
        self.foreground = foreground
        guard let attributes, attributes.isValid, let authorization,
              attributes.id == authorization.sessionID,
              attributes.track.id == authorization.trackID, authorization.valid else {
            revoke()
            return
        }
        do {
            if let grant, !grant.sameAuthority(authorization) {
                artworkID = nil
                guard BellRemoteMediaAuthorization.revoke() else {
                    throw BellRemoteMediaError.unauthorized
                }
            }
            if grant != authorization {
                try BellRemoteMediaAuthorization.write(authorization)
            }
        } catch {
            Self.logger.error("remote grant write or revoke rejected")
            revoke()
            return
        }
        if let artwork, artworkID != artwork.artworkID {
            do {
                try BellRemoteMediaAuthorization.writeArtwork(artwork)
                artworkID = artwork.artworkID
            } catch {
                Self.logger.error("remote artwork cache write rejected")
            }
        } else if artwork == nil && artworkID != nil {
            BellRemoteMediaAuthorization.clearArtwork()
            artworkID = nil
        }
        if desired?.id != attributes.id || becameForeground {
            needsPrimary = true
            primaryAttempts = 0
        }
        let changed = desired != attributes || becameForeground || grant == nil ||
            !initialized || (needsPrimary && primaryAttempts < 3 && foreground &&
                             UIApplication.shared.applicationState == .active && task == nil)
        grant = authorization
        desired = attributes
        guard changed else { return }

        revision &+= 1
        let request = revision
        let predecessor = task
        task = Task { @MainActor [weak self] in
            await predecessor?.value
            await priorRoleFence?.value
            guard let self, self.revision == request else { return }
            await self.apply(attributes, request: request)
        }
    }

    func revoke() {
        guard grant != nil || desired != nil || !initialized || session != nil else { return }
        BellRemoteMediaAuthorization.revoke()
        grant = nil
        artworkID = nil
        desired = nil
        needsPrimary = false
        primaryAttempts = 0
        revision &+= 1
        let request = revision
        let predecessor = task
        // This immutable fence always completes its own end, even when a new
        // remote role is requested while a local claim is waiting on this end.
        // A new publish appends a DIFFERENT task after this one; no role cycle.
        task = Task { @MainActor [weak self] in
            await predecessor?.value
            guard let self else { return }
            await self.endExisting(request: request)
        }
    }

    /// Capture immediately after revoke, before creating the local claim task.
    /// It does not include subsequent publications or their own role fences.
    func drainFence() -> Task<Void, Never>? { task }
    func awaitDrain() async { await task?.value }

    private func cleanPreviousProcess() async throws {
        if !initialized {
            for existing in try await Session.sessions() { try await existing.end() }
            initialized = true
            session = nil
            applied = nil
        }
    }

    private func endExisting(request: UInt64) async {
        do {
            try await cleanPreviousProcess()
            if let session { try await session.end() }
            session = nil
            applied = nil
        } catch {
            Self.logger.error("remote session end failed code=\((error as NSError).code, privacy: .public)")
            // Credentials were already revoked; a future publication retries
            // cleanup. Never revoke a newer grant written after this fence.
            initialized = false
            session = nil
            applied = nil
        }
        if revision == request { task = nil }
    }

    private func apply(_ attributes: BellRemoteMediaAttributes, request: UInt64) async {
        defer { if revision == request { task = nil } }
        do {
            try await cleanPreviousProcess()
            guard revision == request else { return }
            if let current = session, current.id != attributes.id {
                try await current.end()
                session = nil
                applied = nil
            }
            guard revision == request else { return }
            guard let grant, BellRemoteMediaAuthorization.read()?.sameAuthority(grant) == true else {
                throw BellRemoteMediaError.unauthorized
            }
            if session == nil {
                session = try await Session.start(attributes: attributes)
                applied = attributes
                Self.logger.info("remote session started")
            } else if applied != attributes, let current = session {
                try await current.update(attributes)
                applied = attributes
            }
            guard revision == request else { return }
            if needsPrimary && primaryAttempts < 3 && foreground,
               UIApplication.shared.applicationState == .active, let current = session {
                primaryAttempts += 1
                do {
                    try await current.requestToBecomeSystemPrimary()
                    guard revision == request else { return }
                    Self.logger.info("remote system primary requested; observed=\(current.isSystemPrimary)")
                    needsPrimary = false
                } catch {
                    // A claim failure must not erase the already registered
                    // remote session. Retry at a later real observation.
                    if revision == request {
                        Self.logger.error("remote system primary failed code=\((error as NSError).code, privacy: .public)")
                    }
                }
            }
        } catch {
            Self.logger.error("remote session publication failed code=\((error as NSError).code, privacy: .public)")
            // No fabricated local session. Don't clear authority belonging to
            // an operation subsequently queued by the host.
            if revision == request {
                BellRemoteMediaAuthorization.revoke()
                grant = nil
                artworkID = nil
            }
            initialized = false
            session = nil
            applied = nil
        }
    }
}
