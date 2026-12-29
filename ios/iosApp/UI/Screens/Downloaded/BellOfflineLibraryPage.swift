// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import ImageIO
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import UIKit

@MainActor
struct BellOfflineLibraryPage: View {
    let model: BellModel
    var body: some View {
        BellLibraryView(model:model,offline:true)
    }
}

@MainActor
struct BellDownloadManagement: View {
    let model: BellModel
    @State private var importing = false
    @State private var clearOwner: Int?

    private func usage(_ title: LocalizedStringKey, _ bytes: Int64) -> some View {
        LabeledContent {Text(verbatim:ByteCountFormatter.string(fromByteCount:max(0,bytes),countStyle:.file))} label:{Text(title,tableName:"BellCatalog")}
    }

    var body: some View {
        List {
            if let used = model.storage {
                Section(String(localized:"Storage",table:"BellCatalog")) {
                    usage("Downloaded Music", used.audio)
                    usage("Cached Artwork", used.artwork)
                    usage("Cached Streaming Music", used.streaming)
                    usage("Incomplete Downloads", used.incomplete)
                    Button(String(localized:"Clear Artwork Cache",table:"BellCatalog"), role: .destructive) { clearOwner = model.accountEpoch }.disabled(used.artwork == 0)
                        .confirmationDialog(String(localized:"Clear Bell’s cached artwork?",table:"BellCatalog"), isPresented: $clearOwner.bellPresents(model.accountEpoch),
                                            presenting: clearOwner) { owner in
                            Button(String(localized:"Clear Artwork Cache",table:"BellCatalog"), role: .destructive) {
                                Task { if owner == model.accountEpoch { await model.clearArtworkCache() } }
                            }
                        }
                }
            }
            Section(String(localized:"On This Device",table:"BellCatalog")) {
                if let progress = model.importProgress { ProgressView(String(localized:"Importing Audio",table:"BellCatalog"), value: progress) }
                else { Button(String(localized:"Import Audio from Files",table:"BellCatalog"), systemImage: "square.and.arrow.down") { importing = true } }
            }
            if !model.pendingTransfers.isEmpty {
                Section(String(localized:"Incomplete Downloads",table:"BellCatalog")) {
                    ForEach(model.pendingTransfers) { pending in
                        HStack {
                            VStack(alignment: .leading) {
                                Text(pending.title.isEmpty ? String(localized:"Track",table:"BellCatalog") : pending.title)
                                if let total = pending.expected {
                                    ProgressView(value: Double(pending.received), total: Double(max(1,total)))
                                }
                            }
                            Spacer()
                            Button(String(localized:"Resume",table:"BellCatalog")) {
                                model.download(Item(id: pending.id, kind: .track, title: pending.title, subtitle: "",
                                                    album: nil, duration: nil, artworkKey: nil, favorite: false))
                            }.buttonStyle(.borderless).disabled(model.downloadProgress[pending.id] != nil)
                        }
                    }
                }
            }
        }.navigationTitle(String(localized:"Downloads",table:"BellCatalog"))
        .bellNavigationToolbarForeground()
        .fileImporter(isPresented: $importing, allowedContentTypes: [.audio], allowsMultipleSelection: false) { result in
            switch result {
            case .success(let urls):
                if let url = urls.first { Task { await model.importAudio(url) } }
            case .failure(let error):
                if (error as NSError).code != NSUserCancelledError { model.show(error) }
            }
        }
    }
}

struct OfflineCollection: View {
    let model: BellModel; let kind: CollectionKind
    var body: some View {
        Group {
            if let shelf=model.offlineLibrary {
                let items:[Item] = switch kind {
                case .albums: shelf.albums
                case .artists: shelf.artists
                case .playlists: shelf.playlists
                case .favorites: shelf.songs.filter { model.favorite($0) }
                default: shelf.songs
                }
                if kind == .playlists { BellPlaylistsDirectory(model:model,items:items,offline:true) }
                else if kind == .songs || kind == .favorites { BellSongsDirectory(model:model,items:items,favorites:kind == .favorites) }
                else if kind == .artists && items.isEmpty { BellCatalogEmpty(title:"No artists",description:"Artists in your music library will appear here.") }
                else if kind == .albums { BellAlbumDirectory(model:model,kind:kind,items:items,offline:true) }
                else if kind == .artists { CatalogArtistDirectory(model:model,items:items,offline:true) }
                else { BellSongsDirectory(model:model,items:items) }
            }
        }.navigationTitle(Text(kind == .favorites ? "Favorite Songs" : kind.title, tableName:"BellCatalog")).refreshable { await model.refreshOffline() }
    }
}
