// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

extension CollectionKind {
    var title: LocalizedStringKey {
        switch self {
        case .playlists: "Playlists"; case .artists: "Artists"; case .albums: "Albums"; case .songs: "Songs"
        case .genres: "Genres"; case .favorites: "Favorites"; case .downloaded: "Downloaded"
        case .recentlyAdded: "Recently Added"; case .recentlyPlayed: "Recently Played"; case .recommendations: "Recommendations"
        }
    }

    var symbol: String {
        switch self {
        case .playlists: "music.note.list"; case .artists: "music.mic"; case .albums: "square.stack"
        case .songs: "music.note"; case .genres: "guitars"; case .favorites: "heart"
        case .downloaded: "arrow.down.circle"; case .recentlyAdded: "clock.badge.plus"
        case .recentlyPlayed: "clock.arrow.circlepath"; case .recommendations: "sparkles"
        }
    }
}

struct BellCollectionView: View {
    let model: BellModel; let kind: CollectionKind
    var body: some View {
        ZStack {
            Color.clear.allowsHitTesting(false).accessibilityHidden(true)
            switch model.shelf[kind] ?? .idle {
            case .idle,.loading: EmptyView()
            case .failed(let failure): BellLoadError(detail:failure) { await model.load(kind,refresh:true) }
            case .loaded(let items):
                if kind == .albums || kind == .recentlyAdded {
                    BellAlbumDirectory(model:model,kind:kind,items:items)
                } else if kind == .playlists {
                    BellPlaylistsDirectory(model:model,items:items)
                } else if [.songs,.favorites,.recentlyPlayed].contains(kind) {
                    BellSongsDirectory(model:model,items:items,favorites:kind == .favorites).refreshable { await model.load(kind,refresh:true) }
                } else if kind == .artists && items.isEmpty {
                    BellCatalogEmpty(title:"No artists",description:"Artists in your music library will appear here.")
                } else if kind == .genres && items.isEmpty {
                    BellCatalogEmpty(title:"Browse music",description:"Genres in your library will appear here.")
                } else if kind == .artists {
                    CatalogArtistDirectory(model:model,items:items)
                } else if kind == .recommendations {
                    ScrollView { BellCatalogGrid(model:model,items:items).padding(20) }.refreshable { await model.load(kind,refresh:true) }
                } else if kind == .genres {
                    BellGenreBrowser(model:model,genres:items)
                } else {
                    BellSongsDirectory(model:model,items:items).refreshable { await model.load(kind,refresh:true) }
                }
            }
        }.navigationTitle(Text(kind == .favorites ? "Favorite Songs" : kind.title, tableName:"BellCatalog")).task(id:kind) { await model.load(kind) }
    }
}

