// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI

extension BellRichDetail {
    @ViewBuilder func genreSections(_ value: CatalogDetail) -> some View {
        if !value.albums.isEmpty {
            detailHeading(Text("Albums",tableName:"BellCatalog")); BellCatalogGrid(model:model,items:value.albums).padding(.horizontal,20)
        }
        if !value.tracks.isEmpty { songRows(full:value.tracks,numbered:true); summary(value.tracks) }
        if value.tracks.isEmpty && value.albums.isEmpty { unavailable("No music") }
    }
}
