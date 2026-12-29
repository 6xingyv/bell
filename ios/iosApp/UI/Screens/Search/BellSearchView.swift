// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

private struct CatalogGenreGrid: View {
    let model: BellModel; let genres: [Item]; let artwork: [String:Item]
    @State private var width: CGFloat = 0
    var body: some View {
        let grid = max(2,Int((width+12)/176))
        let count = grid >= 4 ? grid-1 : grid
        LazyVGrid(columns:Array(repeating:GridItem(.flexible(),spacing:12),count:count),alignment:.leading,spacing:12) {
            ForEach(genres) { genre in
                let tone = CatalogRGB.genre(genre.title)
                NavigationLink(value:genre.detailKey) {
                    Rectangle().fill(tone.color).aspectRatio(1.38,contentMode:.fit)
                        .overlay { GeometryReader { rect in
                            CatalogImageSurface(model:model,item:artwork[genre.id] ?? genre,points:rect.size.width,mode:.duotone(tone),fallback:genre) { image,paint in
                                ZStack {
                                    if let tinted = paint.extra {
                                        Image(decorative:tinted,scale:1).resizable().scaledToFill()
                                    } else if let image {
                                        Image(uiImage:image).resizable().scaledToFill()
                                            .saturation(0).colorMultiply(tone.color)
                                    } else {
                                        Image(systemName:"music.note").font(.system(size:min(rect.size.width,rect.size.height)*0.38))
                                            .foregroundStyle(.white.opacity(0.45))
                                    }
                                }
                                .frame(width:rect.size.width,height:rect.size.height).clipped().accessibilityHidden(true)
                            }
                        } }
                        .overlay(LinearGradient(colors:[.clear,.black.opacity(0.52)],startPoint:.top,endPoint:.bottom))
                        .overlay(alignment:.bottomLeading) { Text(genre.title).font(.system(size:20,weight:.bold)).foregroundStyle(.white).lineLimit(2).padding(12) }
                        .clipShape(RoundedRectangle(cornerRadius:14,style:.continuous))
                }.buttonStyle(.plain).frame(maxWidth:.infinity).accessibilityLabel(Text(verbatim:genre.title))
            }
        }.onGeometryChange(for:CGFloat.self) { $0.size.width } action:{ width=$0 }
    }
}

struct BellGenreBrowser: View {
    let model: BellModel; let genres: [Item]
    @State private var covers: [String:Item] = [:]
    var body: some View {
        ScrollView { CatalogGenreGrid(model:model,genres:genres,artwork:covers).padding(20) }
            .task(id:"\(model.accountEpoch)/\(model.catalogVersion)") { await load(true) }
            .refreshable { await model.load(.genres,refresh:true) }
    }
    private func load(_ refresh: Bool) async {
        do { let value = try await model.browseDiscovery(refresh:refresh)
            if !Task.isCancelled { covers = value.genreCovers }
        } catch { /* Actual genre artwork remains usable without the optional cross-catalog match. */ }
    }
}

struct BellSearchView: View {
    let model: BellModel
    @Binding var query: String
    let focused:Bool
    @State private var result: BellModel.LoadState = .idle
    @State private var recent: [Item] = []
    @State private var covers: [String:Item] = [:]
    private var term: String { query.trimmingCharacters(in:.whitespacesAndNewlines) }
    var body: some View {
        VStack(spacing:0) {
            if term.isEmpty && !focused { browse }
            else if term.isEmpty { history }
            else {
                switch result {
                case .idle,.loading: Color.clear.frame(maxWidth:.infinity,maxHeight:.infinity)
                case .failed(let detail): BellLoadError(detail:detail) { await search(query,false) }
                case .loaded(let loaded):
                    let items=loaded.filter { $0.kind != .track || !model.deletedCatalogTrackIDs.contains($0.id) }
                    if items.isEmpty { BellCatalogEmpty(title:"No music found",description:"Try another song, album, or artist.") }
                    else {
                        List { ForEach(items) { item in
                            BellItemRow(model:model,item:item,items:items,rowInsets:20,rowMinHeight:72,searchResult:true,onDidSelect:{ remember(item) }).overlay(alignment:.bottom) { Rectangle().fill(.black.opacity(0.1)).frame(height:0.5).padding(.leading,88).padding(.trailing,20).allowsHitTesting(false) }
                        }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden) }.listStyle(.plain).scrollDismissesKeyboard(.interactively)
                    }
                }
            }
        }.navigationTitle(String(localized:"Search",table:"BellCatalog"))
            .task(id:model.accountEpoch) {
                let owner=model.accountEpoch
                covers=[:]; recent=[]
                let history=await model.searchHistory();guard !Task.isCancelled,owner == model.accountEpoch else {return};recent=history
                if model.collections.contains(.genres) {
                    await model.load(.genres)

                }
            }
            .task(id:"\(model.accountEpoch)/\(model.catalogVersion)") {
                guard model.collections.contains(.genres) else { covers=[:];return }
                let epoch=model.accountEpoch
                if let x=try? await model.browseDiscovery(),!Task.isCancelled,epoch == model.accountEpoch { covers=x.genreCovers }
            }
            .task(id:query) { await search(query,true) }
    }
    private var browse: some View {
        ScrollView {
            LazyVStack(alignment:.leading,spacing:15) {
                if !model.collections.contains(.genres) {
                    BellCatalogEmpty(title:"Browse music",description:"Genres in your library will appear here.")
                } else {
                    switch model.shelf[.genres] ?? .idle {
                    case .loaded(let list) where !list.isEmpty: CatalogGenreGrid(model:model,genres:list,artwork:covers)
                    case .loaded: BellCatalogEmpty(title:"Browse music",description:"Genres in your library will appear here.")
                    case .failed(let problem): BrowseInlineFailure(detail:problem) { await model.load(.genres,refresh:true) }
                    default: BellCatalogEmpty(title:"Browse music",description:"Genres in your library will appear here.")
                    }
                }
            }.padding(20)
        }
    }
    @ViewBuilder private var history: some View {
        List {
            HStack {
                Text("Recent searches",tableName:"BellCatalog").font(.system(size:20,weight:.bold)).accessibilityAddTraits(.isHeader)
                Spacer()
                Button(String(localized:"Clear",table:"BellCatalog")) {
                    let owner=model.accountEpoch, items=recent
                    Task {
                        await model.clearRecentSearches(items,owner:owner)
                        guard owner == model.accountEpoch else { return }
                        let refreshed=await model.searchHistory()
                        if owner == model.accountEpoch { recent=refreshed }
                    }
                }.font(.system(size:16))
            }.frame(minHeight:52).listRowSeparator(.hidden)
            let visible=recent.filter { $0.kind != .track || !model.deletedCatalogTrackIDs.contains($0.id) }
            if visible.isEmpty { BellCatalogEmpty(title:"Recent searches",description:"Search results you’ve opened will appear here.").listRowSeparator(.hidden) }
            ForEach(visible) { item in
                BellItemRow(model:model,item:item,items:visible,rowInsets:20,rowMinHeight:72,searchResult:true,onDidSelect:{ remember(item) }).overlay(alignment:.bottom) { Rectangle().fill(.black.opacity(0.1)).frame(height:0.5).padding(.leading,88).padding(.trailing,20).allowsHitTesting(false) }
            }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
        }.listStyle(.plain)
    }
    private func remember(_ item: Item) {
        model.rememberSearch(item,keep:true); recent.removeAll { $0.id == item.id }; recent.insert(item,at:0)
    }
    private func search(_ input: String,_ deferRequest: Bool) async {
        guard !input.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty else { result = .idle; return }
        result = .loading
        do {
            if deferRequest { try await Task.sleep(for:.milliseconds(260)) }
            let entries = try await model.search(input)
            if !Task.isCancelled, query == input { result = .loaded(entries) }
        } catch is CancellationError {} catch { if !Task.isCancelled,query == input { result = .failed(model.message(error)) } }
    }
}
