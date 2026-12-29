// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
@preconcurrency import BellCore

// Stateless translations from exported BellCore values to native presentation types.
extension KotlinBellCore {
    nonisolated static func makeItem(_ source: BellItem) -> Item {
        let kind: Item.Kind
        switch source.kind.lowercased() {
        case "audio", "song", "track": kind = .track
        case "musicalbum", "album": kind = .album
        case "musicartist", "artist": kind = .artist
        case "playlist": kind = .playlist
        case "musicgenre", "genre": kind = .genre
        case "folder": kind = .folder
        default: kind = .unknown
        }
        return Item(id: source.id, kind: kind, title: source.title, subtitle: source.artist,
                    album: source.albumTitle, duration: source.durationMs > 0 ? Double(source.durationMs) / 1000 : nil,
                    artworkKey: source.artworkVersion, favorite: source.isFavorite,
                    trackNumber: source.trackNumber > 0 ? Int(source.trackNumber) : nil,
                    discNumber: source.discNumber > 0 ? Int(source.discNumber) : nil, releaseDate: source.releaseDate,
                    sortName: source.sortName, createdDate: source.createdDate, lastPlayed: source.lastPlayed,
                    lastMediaAdded: source.lastMediaAdded, mediaType: source.mediaType,
                    allowsServerActions: source.allowsServerActions,
                    artistLinks: source.artistLinks.map { DetailKey(id:$0.id,kind:.artist,title:$0.title) },logoTag:source.logoTag,backdropTag:source.backdropTag,
                    albumLink:source.albumId.flatMap { id in id.isEmpty ? nil : DetailKey(id:id,kind:.album,title:source.albumTitle ?? "") },
                    canDeleteFromLibrary:source.canDeleteFromLibrary)
    }

    nonisolated static func makeQueue(_ source: BellQueue) -> Queue {
        let i = Int(source.currentIndex)
        let entries = source.entries.map { Queue.Entry(id: String($0.id), item: makeItem($0.item)) }
        let valid = entries.indices.contains(i)
        let repeatMode: Queue.Repeat
        switch source.repeatMode {
        case .None: repeatMode = .none
        case .All: repeatMode = .all
        case .One: repeatMode = .one
        }
        let upcoming = valid && (i + 1 < entries.count || repeatMode == .all || source.autoPlayEnabled || source.stationSeed != nil)
        return Queue(entries: entries, currentID: valid ? entries[i].id : nil,
                     previousAvailable: valid && (i > 0 || repeatMode == .all),
                     nextAvailable: upcoming, history: source.history.map { Queue.Entry(id: String($0.id), item: makeItem($0.item)) },
                     shuffle: source.shuffleEnabled, repeatMode: repeatMode, autoPlay: source.autoPlayEnabled,
                     canAdvance: source.canAdvance, manualUpcomingCount: Int(source.manualUpcomingCount),
                     station: source.stationSeed.map(Self.makeItem))
    }

    nonisolated static func makeError(_ failure: BellFailure) -> Error {
        if failure.httpStatus == 401 || failure.httpStatus == 403 { return BellScreenError.unauthorized }
        switch failure.code.lowercased().replacingOccurrences(of: "_", with: "") {
        case "unauthorized", "auth", "forbidden", "notloggedin": return BellScreenError.unauthorized
        case "invalidserver", "invalidurl", "invalidrequest": return BellScreenError.configuration
        case "plexauthorizationrequired": return BellScreenError.plexAuthorizationRequired
        case "usernamerequired": return BellScreenError.usernameRequired
        case "noservers": return BellScreenError.other(String(localized: "This Plex account has no available music servers."))
        case "sourcenotseekable":
            return BellScreenError.other(String(localized: "This source can’t seek to that position in its current playback state.", table: "BellSettings"))
        case "stale": return CancellationError()
        case "artistpagingchanged":
            return BellScreenError.other(String(localized:"The artist’s song list changed while loading. Try again."))
        case "pinorderchanged": return BellScreenError.other(String(localized: "Pinned items changed. Reload them before editing again."))
        case "downloadnetworkpolicy", "unmeterednetworkrequired":
            return BellScreenError.other(String(localized: "Connect to Wi-Fi to continue this download."))
        case "downloadunavailable": return BellScreenError.unavailable
        case "network", "connection", "timeout", "offline", "networkunavailable": return BellScreenError.offline
        case "invalidplaybacksource": return BellScreenError.playback
        case "queueend": return BellScreenError.queueEnd
        case "handoffbusy": return BellScreenError.other(String(localized: "Playback is already moving to another device."))
        case "deleteforbidden": return BellScreenError.other(String(localized:"The server doesn’t allow this playlist to be deleted."))
        case "unsupported", "notfound", "currententry", "alreadydownloading": return BellScreenError.unavailable
        default: return BellScreenError.badResponse
        }
    }
}
