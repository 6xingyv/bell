// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellPlaylistsDirectory: View {
    let model: BellModel; let items:[Item]; var offline = false
    @State private var creating = false
    var body: some View {
        CatalogSortedCollection(model:model,kind:.playlists,items:items,offline:offline) { grid,shown in
            if grid {
                ScrollView { BellCatalogGrid(model:model,items:shown,showsFavoriteSongs:offline || model.collections.contains(.favorites),offlineFavorites:offline).padding(20) }
            } else {
                List {
                    if offline || model.collections.contains(.favorites) { BellFavoritesEntry(grid:false,offlineModel:offline ? model : nil).bellCollectionSeparator(inset:20).listRowInsets(EdgeInsets()).listRowSeparator(.hidden) }
                    ForEach(shown) { item in BellItemRow(model:model,item:item,items:shown,rowInsets:20,rowMinHeight:80).bellCollectionSeparator(inset:20) }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
                }.listStyle(.plain).environment(\.defaultMinListRowHeight,0)
            }
        }.toolbar { if !offline { ToolbarItem(id: "bell.bar.newPlaylist", placement: .topBarTrailing, showsByDefault: true) {
            Button(String(localized:"New Playlist",table:"BellCatalog"),systemImage:"plus") { creating=true }.tint(.primary)
        } } }.bellSheet(isPresented:$creating) { BellNewPlaylistPage(model:model,owner:model.accountEpoch,seed:nil) { creating=false } }
    }
}

struct BellFavoritesEntry: View {
    let grid: Bool
    var offlineModel: BellModel? = nil
    var body: some View {
        Group {
            if let model=offlineModel { NavigationLink { OfflineCollection(model:model,kind:.favorites) } label:{ face } }
            else { NavigationLink(value:CollectionKind.favorites) { face } }
        }.buttonStyle(.plain).accessibilityLabel(String(localized:"Favorite Songs",table:"BellCatalog"))
    }
    @ViewBuilder private var face: some View {
            if grid {
                VStack(alignment:.leading,spacing:5) {
                    cover.aspectRatio(1,contentMode:.fit)
                    HStack(spacing: 4) {
                        Text("Favorite Songs",tableName:"BellCatalog").font(.system(size: 14)).lineLimit(1)
                        Image(systemName: "star.fill").font(.system(size: 12)).foregroundStyle(BellChrome.accent)
                            .accessibilityHidden(true)
                        Spacer(minLength: 0)
                    }
                }
            } else {
                HStack(spacing:12) { cover.frame(width:64,height:64); Text("Favorite Songs",tableName:"BellCatalog");Spacer();Image(systemName:"chevron.forward").foregroundStyle(.secondary) }.padding(.horizontal,20).frame(minHeight:80).contentShape(Rectangle())
            }
    }
    private var cover: some View {
        BellFavoriteSongsCover(radius: grid ? 9 : 5, shadow: 0)
    }
}

/// Android FavoriteSongsCover: fixed light placeholder, accent SF Symbol,
/// and optional elevation used in the detail header rather than directory tiles.
struct BellFavoriteSongsCover: View {
    let radius: CGFloat
    var shadow: CGFloat = 0
    var body: some View {
        Color(red: 238.0 / 255, green: 238.0 / 255, blue: 239.0 / 255)
            .overlay {
                GeometryReader { g in
                    Image(systemName: "star.fill")
                        .font(.system(size: min(g.size.width, g.size.height) * 0.30))
                        .foregroundStyle(BellChrome.accent)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
            .shadow(color: .black.opacity(shadow > 0 ? 0.22 : 0), radius: shadow, y: shadow / 2)
            .accessibilityHidden(true)
    }
}
