// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

struct CatalogDetail: Sendable {
    struct Person: Identifiable, Sendable {
        let id: String
        let name: String
        let roles: [String]
        var personID: String? = nil
        var artworkKey: String? = nil
    }
    struct Credits: Identifiable, Sendable {
        let id: String
        let kind: String
        let title: String
        let people: [Person]
    }
    let item: Item
    struct OverviewRun:Sendable { let text:String;let style:Int }
    let overview: String?
    var overviewRuns:[OverviewRun]=[]
    let year: Int?
    let genres: [String]
    let tracks: [Item]
    let albums: [Item]
    let credits: [Credits]
    let canEditPlaylist: Bool
    let playlistPublic: Bool
    let canDeleteCollection: Bool
    let artistTracksCapped: Bool
    let artistTracksCached: Bool
    let artistPagingAvailable: Bool
}

struct ArtistSongPage: Sendable {
    let items: [Item]
    let hasNextPage: Bool
}

struct LibraryShelves: Sendable {
    let sections: [String]
    let pins: [Item]
}

struct OfflineShelves: Sendable {
    let songs: [Item]
    let albums: [Item]
    let artists: [Item]
    let playlists: [Item]
}

struct StorageUsage: Sendable {
    let audio: Int64
    let artwork: Int64
    let streaming: Int64
    let incomplete: Int64
}

struct PendingDownload: Identifiable, Sendable {
    let id: String
    let title: String
    let received: Int64
    let expected: Int64?
}

struct NativeSetting: Identifiable, Sendable {
    let key: String
    let defaultValue: String
    let options: [String]
    let accountScoped: Bool
    var id: String { key }
}


struct BrowseMix: Identifiable, Sendable {
    let seed: Item
    let tracks: [Item]
    var coverOrigin:UUID?=nil
    var id: String { seed.id }
}

struct BrowseDiscovery: Sendable {
    struct Station: Sendable { let seed: Item; let companions: [Item] }
    struct Related: Identifiable, Sendable { let seed: Item; let albums: [Item]; var id: String { seed.id } }
    struct Genre: Identifiable, Sendable { let id: String; let title: String; let albums: [Item] }
    var station: Station?
    var related: [Related] = []
    var genres: [Genre] = []
    var genreCovers: [String: Item] = [:]
}
