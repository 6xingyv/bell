// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct CatalogArtistDirectory: View {
    let model: BellModel; let items: [Item]
    var offline = false
    // Precompute once per catalog value, not on the playback clock. Localized collation is
    // for presentation only; canonical artist IDs remain navigation identity.
    private struct SectionData: Identifiable, Sendable { let id: String; let items: [Item] }
    @State private var sections: [SectionData] = []
    @State private var openedArtist: DetailKey?
    private var descending: Bool { model.appliedSettings["library.artists.direction"] == "descending" }
    private struct SortInput: Equatable { let items: [Item]; let descending: Bool }

    var body: some View {
        List {
            ForEach(sections) { group in
                Section {
                    ForEach(group.items) { item in
                        Button {
                            openedArtist = item.forCatalog(offline:offline || item.offlineCatalog).detailKey
                        } label: {
                            HStack(spacing:12) {
                                BellArtwork(model:model,item:item,size:48,round:true)
                                Text(verbatim:item.title).font(.body).lineLimit(1)
                                Spacer(minLength:0)
                                Image(systemName:"chevron.forward").font(.system(size:19))
                                    .foregroundStyle(Color(uiColor:.tertiaryLabel))
                            }
                            .padding(.horizontal,20).frame(maxWidth:.infinity,minHeight:56)
                            .overlay(alignment:.bottom) {
                                Rectangle().fill(Color(uiColor:.separator)).frame(height:0.5)
                                    .padding(.leading,80).padding(.trailing,20).allowsHitTesting(false)
                            }.contentShape(Rectangle())
                        }
                        .buttonStyle(.plain).accessibilityAddTraits(.isLink)
                        .listRowInsets(EdgeInsets()).listRowSeparator(.hidden)
                    }
                } header: {
                    Text(verbatim:group.id).font(.system(size:18,weight:.semibold)).textCase(nil)
                }
                .sectionIndexLabel(Text(verbatim:group.id))
            }
        }
        .listStyle(.plain).listSectionIndexVisibility(.visible)
        .environment(\.defaultMinListRowHeight,0)
        .refreshable { if offline { await model.refreshOffline() } else { await model.load(.artists,refresh:true) } }
        .toolbar {
            ToolbarItem(id: "bell.bar.sort", placement: .topBarTrailing, showsByDefault: true) {
                Menu {
                    Picker(String(localized:"Sort",table:"BellCatalog"),selection:Binding(
                        get:{ descending },set:{ model.setNativeSetting("library.artists.direction",value:$0 ? "descending":"ascending") }
                    )) {
                        Text("Name, ascending",tableName:"BellCatalog").tag(false)
                        Text("Name, descending",tableName:"BellCatalog").tag(true)
                    }
                } label: {
                    Label(String(localized:"Sort",table:"BellCatalog"),systemImage:"arrow.up.arrow.down").foregroundStyle(.primary)
                }
            }
        }
        .navigationDestination(item:$openedArtist) { artist in
            BellDetailView(model:model,detail:artist).bellShellRoute(title:artist.title)
                .modifier(BellLocationMarker(place:.item(artist.id)))
        }
        .task(id:SortInput(items:items,descending:descending)) {
            let reverse = descending
            let ordered = await Task.detached(priority:.userInitiated) {
                let grouped = Dictionary(grouping:items) { (item:Item) -> String in
                    let name = Self.artistOrder(item)
                    let first = name.prefix(1).uppercased()
                    return first.first?.isLetter == true ? first : "#"
                }
                return grouped.keys.sorted { a,b in a == "#" ? false : b == "#" || a.localizedStandardCompare(b) == .orderedAscending }
                    .map { letter in SectionData(id:letter,items:(grouped[letter] ?? []).sorted {
                        let a = Self.artistOrder($0), b = Self.artistOrder($1)
                        let order = a.localizedStandardCompare(b)
                        return order == .orderedSame ? $0.id < $1.id : order == .orderedAscending
                    }) }
            }.value
            if !Task.isCancelled {
                sections = reverse ? ordered.reversed().map { SectionData(id:$0.id,items:Array($0.items.reversed())) } : ordered
            }
        }
    }
    nonisolated private static func artistOrder(_ item: Item) -> String {
        let trimmed = item.sortName?.trimmingCharacters(in:.whitespacesAndNewlines) ?? ""
        let name = trimmed.isEmpty ? item.title.trimmingCharacters(in:.whitespacesAndNewlines) : trimmed
        return name.lowercased().hasPrefix("the ") ? String(name.dropFirst(4)) : name
    }
}

