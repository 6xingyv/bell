// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import NowPlaying

/// Only presentation data is passed through the system's Codable channel.
/// Identifiers are random, scoped to this donation, not server identifiers.
@available(iOS 27.0, *)
struct BellRemoteMediaAttributes: RemoteMediaSessionAttributes, Equatable, Sendable {
    struct Track: Codable, Equatable, Sendable {
        let id: String
        let title: String
        let artist: String
        let album: String
        let duration: TimeInterval?
        let artworkID: String?
    }
    let id: String
    let track: Track
    let deviceID: String
    let deviceName: String
    let paused: Bool
    let elapsed: TimeInterval?
    let timestamp: Date?
    let canSeek: Bool
    let canNext: Bool
    let canPrevious: Bool
    let volume: Double?
    let canSetVolume: Bool

    var isValid: Bool {
        UUID(uuidString: id) != nil && UUID(uuidString: track.id) != nil &&
        UUID(uuidString: deviceID) != nil &&
        (track.duration.map { $0.isFinite && $0 >= 0 } ?? true) &&
        (track.artworkID.map { UUID(uuidString: $0) != nil } ?? true) &&
        (elapsed.map { $0.isFinite && $0 >= 0 } ?? true) &&
        (timestamp.map { $0.timeIntervalSince1970.isFinite && $0.timeIntervalSinceNow <= 5 } ?? true) &&
        (volume.map { $0.isFinite && (0...1).contains($0) } ?? true)
    }
}
