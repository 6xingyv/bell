// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import ExtensionFoundation
import Foundation
import NowPlaying
import Observation
import OSLog
@preconcurrency import BellCore

private let remoteLogger = Logger(subsystem: "com.mocharealm.bell", category: "RemoteMediaExtension")

@main
struct BellRemoteMediaExtension: RemoteMediaSessionExtension {
    var configuration: RemoteMediaSessionExtensionConfiguration<Self> {
        .init(extension: self)
    }

    func session(_ attributes: BellRemoteMediaAttributes) async throws -> BellRemoteMediaRepresentation {
        guard attributes.isValid, let grant = BellRemoteMediaAuthorization.read(),
              grant.sessionID == attributes.id, grant.trackID == attributes.track.id else {
            remoteLogger.error("remote extension session denied: missing or stale authorization")
            throw BellRemoteMediaError.unauthorized
        }
        remoteLogger.info("remote extension session admitted")
        return BellRemoteMediaRepresentation(attributes: attributes)
    }
}

@Observable
final class BellRemoteMediaRepresentation: @MainActor RemoteMediaSessionRepresentable {
    let id: String
    private var attributes: BellRemoteMediaAttributes
    @ObservationIgnored private let transport = BellRemoteExtensionTransport()

    init(attributes: BellRemoteMediaAttributes) {
        self.id = attributes.id
        self.attributes = attributes
    }

    deinit { transport.close() }

    func update(_ attributes: BellRemoteMediaAttributes) {
        guard attributes.id == id, attributes.isValid else { return }
        self.attributes = attributes
    }

    var content: (any MediaContentRepresentable)? {
        let track = attributes.track
        let artwork: Artwork?
        if let id = track.artworkID {
            let sessionID = attributes.id
            artwork = Artwork(id: id) { [weak self] _ in
                guard await self?.acceptsArtwork(id) == true,
                      let bytes = BellRemoteMediaAuthorization.readArtwork(sessionID: sessionID,
                          trackID: track.id, artworkID: id) else { throw CancellationError() }
                return try ArtworkRepresentation(data: bytes)
            }
        } else { artwork = nil }
        return MusicContent(id: track.id, songTitle: track.title, artistName: track.artist,
                            albumName: track.album, type: .audio, duration: track.duration.map { .finite($0) }, artwork: artwork)
    }

    private func acceptsArtwork(_ id: String) -> Bool { attributes.track.artworkID == id }

    var playbackSnapshot: MediaPlaybackSnapshot? {
        let elapsed = attributes.elapsed.map { value in
            attributes.track.duration.map { min(value, $0) } ?? value
        }
        return MediaPlaybackSnapshot(state: attributes.paused ? .paused : .playing(),
                                     elapsedTime: elapsed, timestamp: attributes.timestamp)
    }

    var devices: [MediaDevice] {
        let snapshot = attributes
        let capabilities: [MediaDevice.Capability]
        if snapshot.canSetVolume, let volume = snapshot.volume {
            capabilities = [.absoluteVolume(Float(volume)) { level in
                guard level.isFinite, (0...1).contains(level) else {
                    throw BellRemoteMediaError.unavailable
                }
                try await self.send("SetVolume", snapshot: snapshot, volume: Int32((level * 100).rounded()))
            }]
        } else {
            capabilities = []
        }
        return [MediaDevice(id: snapshot.deviceID, name: snapshot.deviceName,
                            type: .speaker, capabilities: capabilities)]
    }

    var commands: [MediaCommand] {
        let snapshot = attributes
        return [
            .play { try await self.send("Unpause", snapshot: snapshot) },
            .pause { try await self.send("Pause", snapshot: snapshot) },
            .next { try await self.send("NextTrack", snapshot: snapshot) }.enabled(snapshot.canNext),
            .previous { try await self.send("PreviousTrack", snapshot: snapshot) }.enabled(snapshot.canPrevious),
            .seekToPosition { time in
                guard time.isFinite, time >= 0, snapshot.track.duration.map({ time <= $0 }) ?? true,
                      time < Double(Int64.max) / 1000 else { throw BellRemoteMediaError.unavailable }
                try await self.send("Seek", snapshot: snapshot, positionMs: Int64(time * 1000))
            }.enabled(snapshot.canSeek)
        ]
    }

    private func send(_ command: String, snapshot: BellRemoteMediaAttributes,
                      positionMs: Int64 = 0, volume: Int32 = 0) async throws {
        guard snapshot.id == attributes.id, snapshot.track.id == attributes.track.id,
              let captured = BellRemoteMediaAuthorization.read(),
              captured.sessionID == snapshot.id, captured.trackID == snapshot.track.id else {
            throw BellRemoteMediaError.unauthorized
        }
        let accepted = try? await transport.dispatch(sessionJson: captured.sessionJSON,
            deviceId: captured.deviceID, itemId: captured.itemID, entryId: captured.entryID,
            command: command, positionMs: positionMs, volumePercent: volume,
            isAuthorized: {
                BellRemoteMediaAuthorization.read()?.sameAuthority(captured) == true
            })
        guard accepted == true else {
            remoteLogger.error("remote extension transport rejected")
            throw BellRemoteMediaError.unavailable
        }
        // The next authenticated host roster update remains the source of
        // truth for current item/position. Never invent success metadata.
    }
}
