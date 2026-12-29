// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellSongsDirectory: View {
    let model: BellModel; let items:[Item];var favorites=false
    @Environment(\.colorScheme) private var scheme
    private var visibleItems:[Item] { items.filter { $0.offlineCatalog || !model.deletedCatalogTrackIDs.contains($0.id) } }
    private var favoriteDetail: CatalogDetail {
        let page = Item(id: "bell-favorite-songs", kind: .playlist,
                        title: String(localized: "Favorite Songs", table: "BellCatalog"),
                        subtitle: "", album: nil, duration: nil, artworkKey: nil,
                        favorite: false, allowsServerActions: false)
        return CatalogDetail(item: page, overview: nil, year: nil, genres: [],
                             tracks: visibleItems, albums: [], credits: [],
                             canEditPlaylist: false, playlistPublic: false, canDeleteCollection: false,
                             artistTracksCapped: false, artistTracksCached: false, artistPagingAvailable: false)
    }

    private var favoritePage: some View {
        GeometryReader { geometry in
            List {
                BellCatalogHero(model: model, value: favoriteDetail, width: geometry.size.width, isFavoriteSongs: true)
                    .listRowInsets(EdgeInsets()).listRowSeparator(.hidden).listRowBackground(Color.clear)
                BellPlaylistHeaderDivider()
                    .listRowInsets(EdgeInsets()).listRowSeparator(.hidden).listRowBackground(Color.clear)
                ForEach(Array(visibleItems.enumerated()), id: \.offset) { index, item in
                    BellItemRow(model:model,item:item,items:visibleItems,rowSubtitle:item.subtitle,
                                rowInsets:20,rowMinHeight:56,selectedIndex:index,showsLyricShare:true,albumInk:true,albumSwipeActions:true)
                        .overlay(alignment: .bottom) {
                            Rectangle().fill(.white.opacity(0.13)).frame(height:0.5)
                                .padding(.leading,index == visibleItems.count-1 ? 20 : 80).padding(.trailing,20)
                                .allowsHitTesting(false).accessibilityHidden(true)
                        }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden).listRowBackground(Color.clear)
                }
                let seconds = visibleItems.compactMap(\.duration).filter { $0.isFinite && $0 > 0 }.reduce(0,+)
                let minutes = Int64(exactly: (seconds / 60).rounded(.towardZero)) ?? Int64.max
                let n=String(localized:"\(Int64(visibleItems.count)) tracks",table:"BellCatalog")
                let m=String(localized:"\(minutes) minutes",table:"BellCatalog")
                Text("\(n) · \(m)",tableName:"BellCatalog")
                    .font(.system(size:15)).foregroundStyle(.white.opacity(0.5)).bellVibrantForeground()
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal,20).padding(.top,18)
                    .listRowInsets(EdgeInsets()).listRowSeparator(.hidden).listRowBackground(Color.clear)
            }
            .environment(\.defaultMinListRowHeight, 0)
            .listStyle(.plain).scrollContentBackground(.hidden)
            .background(LinearGradient(colors: [CatalogRGB.neutral.color, CatalogRGB.neutral.dark], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
            .scrollEdgeEffectStyle(.soft, for: .top)
        }
        .environment(\.colorScheme, .dark)
        .toolbarColorScheme(.dark, for: .navigationBar)
        .navigationBarTitleDisplayMode(.inline)
    }

    private var songsPage: some View {
        List {
            if visibleItems.isEmpty {
                BellCatalogEmpty(title:"No songs",description:favorites ? "Songs you favorite will appear here.":"Refresh your music library to get started.")
                    .padding(.horizontal,20).listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
            }
            ForEach(Array(visibleItems.enumerated()),id:\.offset) { index,item in
                BellItemRow(model:model,item:item,items:visibleItems,rowInsets:20,selectedIndex:index)
                    .overlay(alignment:.bottom) {
                        Rectangle().fill(.primary.opacity(scheme == .dark ? 0.13:0.12)).frame(height:0.5)
                            .padding(.leading,80).padding(.trailing,20).allowsHitTesting(false)
                    }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
            }
        }.listStyle(.plain)
    }
    var body: some View {
        Group {
            if favorites { favoritePage }
            else { songsPage }
        }
        .toolbar { ToolbarItem(id: "bell.bar.more", placement: .topBarTrailing, showsByDefault: true) {
            Menu {
                Button { if let first=visibleItems.first { model.play(visibleItems,starting:first,selectedIndex:0) } } label:{Label {Text("Play all",tableName:"BellCatalog")} icon:{Image(systemName:"play")}}
                Button(String(localized:"Shuffle",table:"BellCatalog"),systemImage:"shuffle") { let songs=visibleItems.shuffled(); if let first=songs.first { model.play(songs,starting:first,selectedIndex:0) } }
            } label: { Label(String(localized:"More",table:"BellCatalog"),systemImage:"ellipsis").foregroundStyle(.primary) }.disabled(visibleItems.isEmpty)
        } }
    }
}
