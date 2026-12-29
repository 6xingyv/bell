// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI

extension BellRichDetail {
    @ViewBuilder func albumSections(_ value: CatalogDetail) -> some View {
        let discs = Dictionary(grouping:value.tracks.indices) { max(1,value.tracks[$0].discNumber ?? 1) }
        Rectangle().fill(.white.opacity(0.15)).frame(height:0.5).padding(.horizontal,20).accessibilityHidden(true).allowsHitTesting(false)
        ForEach(discs.keys.sorted(),id:\.self) { disc in
            if discs.count > 1 { Text("DISC \(String(disc))",tableName:"BellCatalog").font(.system(size:17,weight:.semibold)).padding(.horizontal,20).padding(.top,20).padding(.bottom,12) }
            if let indices = discs[disc] { songRows(full:value.tracks,numbered:true,indices:indices,albumArtists:value.item.artistLinks.isEmpty ? [value.item.subtitle] : value.item.artistLinks.map(\.title)) }
        }
        albumFooter(value)
    }
    func albumFooter(_ value:CatalogDetail)->some View {
        VStack(alignment:.leading,spacing:0) {
            let seconds=value.tracks.compactMap(\.duration).filter { $0.isFinite && $0 > 0 }
            let n=String(localized:"\(Int64(value.tracks.count)) tracks",table:"BellCatalog")
            let totalMinutes=(seconds.reduce(0,+)/60).rounded(.towardZero)
            if seconds.count == value.tracks.count, totalMinutes.isFinite, let count=Int64(exactly:totalMinutes) {
                let m=String(localized:"\(count) minutes",table:"BellCatalog")
                Text("\(n) · \(m)",tableName:"BellCatalog")
            } else {
                Text(verbatim:n)
            }
            if let release=bellReleaseText(value.item.releaseDate,year:value.year) { Text(verbatim:release) }
        }.font(.system(size:15)).foregroundStyle(.white.opacity(0.5)).bellVibrantForeground().padding(.horizontal,20).padding(.top,18)
    }

}
