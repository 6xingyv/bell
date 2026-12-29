// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI

extension BellRichDetail {
    @ViewBuilder func songSections(_ value: CatalogDetail) -> some View {
        if let x = value.item.duration, x > 0 {
            LabeledContent("Duration",value:bellTime(x)).padding(.horizontal,20)
        }
        if let nr = value.item.trackNumber { LabeledContent("Track",value:String(nr)).padding(.horizontal,20) }
        if let disc = value.item.discNumber { LabeledContent("Disc",value:String(disc)).padding(.horizontal,20) }
        if !value.albums.isEmpty { BellBrowseRail(model:model,title:Text("Album",tableName:"BellCatalog"),items:value.albums) }
    }
}
