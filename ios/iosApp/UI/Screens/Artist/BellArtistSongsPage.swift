// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import ImageIO
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import UIKit

@MainActor
struct BellArtistSongsPage: View {
    let model: BellModel
    let detail: CatalogDetail
    @State private var tracks: [Item] = []
    @State private var mayHaveMore = true
    @State private var loading = false
    @State private var firstPage = false
    @State private var failure: String?
    @State private var loadNext = 0
    @State private var pagingRevision = UUID()

    init(model: BellModel, detail: CatalogDetail) { self.model = model; self.detail = detail }

    var body: some View {
        List {
            if let failure {
                Section {
                    Text(verbatim:failure).foregroundStyle(.secondary)
                    Button(String(localized:"Refresh library",table:"BellCatalog")) { reset(); loadNext &+= 1 }
                }
            }
            let items = (detail.artistPagingAvailable ? tracks : detail.tracks).filter { $0.offlineCatalog || !model.deletedCatalogTrackIDs.contains($0.id) }
            if items.isEmpty && failure == nil {
                if !(detail.artistPagingAvailable && !firstPage) {
                    ContentUnavailableView(label:{ Label {Text("No songs",tableName:"BellCatalog")} icon:{Image(systemName:"music.note")} },description:{EmptyView()},actions:{EmptyView()})
                }
            }
            ForEach(Array(items.enumerated()),id:\.element.id) { index,item in
                BellItemRow(model:model,item:item,items:items,rowInsets:20,selectedIndex:index).listRowInsets(EdgeInsets())
            }
            if detail.artistPagingAvailable, firstPage, failure == nil, mayHaveMore {
                if tracks.count >= 10_000 {
                    Text("Reached the 10,000-song browsing limit.",tableName:"BellCatalog").foregroundStyle(.secondary)
                } else if !loading {
                    Button(String(localized:"Load More",table:"BellCatalog")) { loadNext &+= 1 }
                        .onAppear { if !loading { loadNext &+= 1 } }
                }
            } else if detail.artistTracksCapped && !detail.artistPagingAvailable {
                Text("This server returned a limited song list.",tableName:"BellCatalog").font(.footnote).foregroundStyle(.secondary)
            }
        }
        .listStyle(.plain).navigationTitle(String(localized:"Songs",table:"BellCatalog")).bellShellRoute(title: String(localized:"Songs",table:"BellCatalog"))
        .task(id:"\(model.accountEpoch)/\(detail.item.id)/\(loadNext)") {
            if detail.artistPagingAvailable && mayHaveMore { await fetch() }
        }
        .refreshable {
            guard detail.artistPagingAvailable, !loading else { return }
            reset(); await fetch()
        }
        .onChange(of:model.accountEpoch) { _,_ in reset() }
        .onChange(of:model.deletedCatalogTrackIDs) { old,new in
            let removed=new.subtracting(old)
            if detail.artistPagingAvailable, tracks.contains(where:{ !$0.offlineCatalog && removed.contains($0.id) }) {
                reset();loadNext &+= 1
            }
        }
    }

    private func reset() {
        pagingRevision=UUID();loading=false
        tracks = []; firstPage = false; mayHaveMore = true; failure = nil
    }

    private func fetch() async {
        guard !loading, tracks.count < 10_000 else { return }
        let epoch = model.accountEpoch, offset = tracks.count, revision=pagingRevision
        loading = true; failure = nil
        defer { if revision==pagingRevision { loading = false } }
        do {
            let page = try await model.artistSongPage(for:detail.item,start:offset,count:min(100,10_000-offset))
            guard !Task.isCancelled, epoch == model.accountEpoch,revision==pagingRevision else { return }
            var seen = Set(tracks.map(\.id))
            guard page.items.allSatisfy({ seen.insert($0.id).inserted }) else {
                throw BellScreenError.other(String(localized:"The artist’s song list changed while loading. Try again.",table:"BellCatalog"))
            }
            tracks.append(contentsOf:page.items)
            firstPage = true
            mayHaveMore = page.hasNextPage
        } catch is CancellationError {} catch {
            if epoch == model.accountEpoch, revision==pagingRevision, !Task.isCancelled { failure = model.message(error) }
        }
    }
}
