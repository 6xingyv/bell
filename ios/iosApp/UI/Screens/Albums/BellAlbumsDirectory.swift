// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellAlbumDirectory: View {
    let model: BellModel; let kind: CollectionKind; let items:[Item]; var offline = false
    var body: some View {
        CatalogSortedCollection(model:model,kind:kind,items:items,offline:offline) { grid,shown in
            if grid { ScrollView { BellCatalogGrid(model:model,items:shown).padding(20) } }
            else {
                List {
                    ForEach(shown) { item in
                        BellItemRow(model:model,item:item,items:shown,rowInsets:20,rowMinHeight:80).bellCollectionSeparator(inset:20)
                    }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
                }.listStyle(.plain)
            }
        }
    }
}
