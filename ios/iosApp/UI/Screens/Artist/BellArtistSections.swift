// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI

extension BellRichDetail {
    @ViewBuilder func artistSections(_ value: CatalogDetail,wide: Bool) -> some View {
        if !value.tracks.isEmpty {
            let strideSize = wide ? 3 : 5
            Text("Popular songs",tableName:"BellCatalog")
                .font(.system(size:24,weight:.bold)).padding(.horizontal,20).padding(.top,12).padding(.bottom,12)
            ScrollView(.horizontal) {
                LazyHStack(alignment:.top, spacing:12) {
                    ForEach(Array(stride(from:0,to:min(30,value.tracks.count),by:strideSize)), id:\.self) { start in
                        VStack(spacing:0) {
                            ForEach(start..<min(start+strideSize,min(30,value.tracks.count)), id:\.self) { index in
                                BellItemRow(model:model,item:value.tracks[index],items:value.tracks,rowSubtitle:[value.tracks[index].album,value.tracks[index].releaseDate.map { String($0.prefix(4)) }].compactMap{$0}.joined(separator:" · "),selectedIndex:index,onDeleted:{ await refresh() }).frame(minHeight:56)
                                Rectangle().fill(.white.opacity(0.13)).frame(height:0.5).padding(.leading,56)
                            }
                        }.containerRelativeFrame(.horizontal) { length,_ in wide ? min(325,length-40) : max(1,length-40) }
                    }
                }.scrollTargetLayout()
            }.contentMargins(.horizontal,20,for:.scrollContent).scrollTargetBehavior(.viewAligned).scrollIndicators(.hidden)
        }
        if let latest=value.albums.first {
            HStack(spacing:12) {
                BellCoverLink(item:latest,sharedOrigin:latestCoverOrigin) { BellArtwork(model:model,item:latest,size:96,radius:7).bellCoverArtwork() }
                VStack(alignment:.leading,spacing:0) {
                    BellCoverLink(item:latest,sharedOrigin:latestCoverOrigin) {
                        VStack(alignment:.leading,spacing:5) {
                            if let date=latest.releaseDate { Text(verbatim:String(date.prefix(10))) }
                            else { Text("Latest album",tableName:"BellCatalog") }
                            Text(verbatim:latest.title).font(.system(size:18)).foregroundStyle(.white).lineLimit(2)
                        }.font(.system(size:12,weight:.semibold)).foregroundStyle(.white.opacity(0.72))
                    }
                    Button { Task { await model.toggleFavorite(latest) } } label: {
                        Image(systemName:model.favorite(latest) ? "star.fill" : "star")
                            .font(.system(size:19)).foregroundStyle(.tint).frame(width:32,height:32).background(.white.opacity(0.12),in:Circle())
                    }.padding(.top,8).disabled(!latest.allowsServerActions)
                }
            }.buttonStyle(.plain).padding(.horizontal,20).padding(.vertical,28)
            BellBrowseRail(model:model,title:Text("Albums",tableName:"BellCatalog"),items:value.albums)
        }
        if value.albums.isEmpty && value.tracks.isEmpty {
            BellCatalogEmpty(title:"No music",description:"There are no songs or albums by this artist in your library.")
        }
    }

}
