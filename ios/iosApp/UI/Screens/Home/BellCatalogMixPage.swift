// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

struct BellCatalogMixPage: View {
    let model: BellModel; let mix: BrowseMix
    var ownsZoom=true
    @State private var chosenArtist:DetailKey?
    @State private var tone:CatalogRGB = .neutral
    private var tracks: [Item] { mix.tracks.filter { $0.offlineCatalog || !model.deletedCatalogTrackIDs.contains($0.id) } }
    var body:some View {page.bellCatalogZoom(origin:ownsZoom ? mix.coverOrigin:nil)}
    private var page:some View {
        GeometryReader { rect in
            List {
                let value=CatalogDetail(item:mix.seed,overview:nil,year:nil,genres:[],tracks:tracks,albums:[],credits:[],
                                        canEditPlaylist:false,playlistPublic:false,canDeleteCollection:false,artistTracksCapped:false,
                                        artistTracksCached:false,artistPagingAvailable:false)
                BellCatalogHero(model:model,value:value,width:rect.size.width,isMix:true,onTint:{tone=$0}).listRowBackground(Color.clear).listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
                ForEach(Array(tracks.enumerated()),id:\.offset) { index,item in
                    BellItemRow(model:model,item:item,items:tracks,number:index+1,rowInsets:20,selectedIndex:index,albumInk:true)
                        .listRowInsets(EdgeInsets()).listRowSeparator(.hidden).listRowBackground(Color.clear)
                }
            }.listStyle(.plain).scrollContentBackground(.hidden)
                .background { LinearGradient(colors:[tone.color,tone.dark],startPoint:.top,endPoint:.bottom).ignoresSafeArea() }
                .environment(\.colorScheme,.dark)
        }.navigationTitle(Text("\(mix.seed.title) Mix",tableName:"BellCatalog")).navigationBarTitleDisplayMode(.inline)
            .environment(\.bellOpenCatalogArtist,{chosenArtist=$0})
            .navigationDestination(item:$chosenArtist){ artist in BellDetailView(model:model,detail:artist).bellShellRoute(title:artist.title) }
            .bellShellRoute(title: String(localized:"\(mix.seed.title) Mix",table:"BellCatalog"))
    }
}
