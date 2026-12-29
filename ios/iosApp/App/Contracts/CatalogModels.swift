// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

struct Item: Identifiable, Hashable, Sendable {
    enum Kind: String, Sendable { case track, album, artist, playlist, genre, folder, unknown }
    let id: String
    let kind: Kind
    let title: String
    let subtitle: String
    let album: String?
    let duration: TimeInterval?
    let artworkKey: String?
    let favorite: Bool
    var trackNumber: Int? = nil
    var discNumber: Int? = nil
    var releaseDate: String? = nil
    var sortName: String? = nil
    var createdDate: String? = nil
    var lastPlayed: String? = nil
    var lastMediaAdded: String? = nil
    var mediaType: String? = nil
    var allowsServerActions: Bool = true
    var artistLinks: [DetailKey] = []
    var logoTag: String? = nil
    var backdropTag: String? = nil
    var albumLink:DetailKey? = nil
    var offlineCatalog = false
    var canDeleteFromLibrary = false
    func forCatalog(offline: Bool) -> Self {
        var copy=self
        copy.offlineCatalog=offline
        if offline {
            copy.canDeleteFromLibrary=false
            if let link=albumLink {copy.albumLink=DetailKey(id:link.id,kind:link.kind,title:link.title,offline:true)}
            copy.artistLinks = artistLinks.map { DetailKey(id:$0.id,kind:$0.kind,title:$0.title,offline:true) }
        }
        return copy
    }
    var detailKey: DetailKey { .init(id:id,kind:kind,title:title,offline:offlineCatalog) }
}

struct DetailKey: Hashable, Sendable {
    let id: String
    let kind: Item.Kind
    let title: String
    var offline = false
    var coverOrigin: UUID? = nil
}

enum CollectionKind: String, CaseIterable, Identifiable, Sendable {
    case playlists, artists, albums, songs, genres, favorites, downloaded, recentlyAdded, recentlyPlayed, recommendations
    var id: String { rawValue }
}
