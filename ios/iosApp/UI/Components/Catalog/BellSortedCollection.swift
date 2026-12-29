// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

private enum CatalogSort: String, CaseIterable, Identifiable, Sendable {
    case title, recentlyAdded, lastPlayed, updated, playlistType, artist, album
    var id: String { rawValue }
    var label: LocalizedStringKey {
        switch self {
        case .title: "Title"
        case .recentlyAdded: "Date Added"
        case .lastPlayed: "Last Played Date"
        case .updated: "Updated Date"
        case .playlistType: "Playlist Type"
        case .artist: "Artists"
        case .album: "Albums"
        }
    }
    var date: Bool { self == .recentlyAdded || self == .lastPlayed || self == .updated }
    nonisolated func value(_ item: Item) -> String? {
        let raw: String? = switch self {
        case .title: item.sortName?.isEmpty == false ? item.sortName : item.title
        case .recentlyAdded: item.createdDate
        case .lastPlayed: item.lastPlayed
        case .updated: item.lastMediaAdded
        case .playlistType: item.mediaType
        case .artist: item.subtitle
        case .album: item.album
        }
        guard let raw, !raw.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty, !raw.hasPrefix("0001-") else { return nil }
        return raw
    }
    nonisolated func sorted(_ items: [Item], descending: Bool) -> [Item] {
        items.enumerated().sorted { left, right in
            let l = value(left.element), r = value(right.element)
            if l == nil && r != nil { return false }
            if l != nil && r == nil { return true }
            if let l, let r {
                let order = l.localizedStandardCompare(r)
                if order != .orderedSame { return descending ? order == .orderedDescending : order == .orderedAscending }
            }
            let title = (CatalogSort.title.value(left.element) ?? "").localizedStandardCompare(CatalogSort.title.value(right.element) ?? "")
            if title != .orderedSame { return title == .orderedAscending }
            return left.offset < right.offset
        }.map(\.element)
    }
}

struct CatalogSortedCollection<Rows: View>: View {
    let model: BellModel; let kind: CollectionKind; let items: [Item]
    let offline: Bool
    @ViewBuilder let rows: (Bool,[Item]) -> Rows
    @State private var order: [Item] = []
    @State private var orderedFor: OrderIdentity?
    private struct OrderIdentity: Equatable, Sendable {
        let epoch: Int; let items: [Item]; let key: CatalogSort; let descending: Bool
    }
    private var key: String { "library." + kind.rawValue }
    private var grid: Bool { model.appliedSettings[key + ".layout"] != "list" }
    private var favorites: Bool { kind == .playlists && (offline || model.collections.contains(.favorites)) }
    private var sortable: Bool { kind == .albums || kind == .playlists }
    private var allowed: [CatalogSort] {
        [.title,.recentlyAdded,.lastPlayed,.updated] + (kind == .playlists ? [.playlistType] : [])
    }
    private var sort: CatalogSort {
        let configured = CatalogSort(rawValue:model.appliedSettings[key + ".sort"] ?? "")
        if let configured, allowed.contains(configured) { return configured }
        return kind == .playlists ? .playlistType : .title
    }
    private var descending: Bool { sort != .playlistType && (model.appliedSettings[key + ".direction"].map { $0 == "descending" } ?? sort.date) }
    private var identity: OrderIdentity { .init(epoch:model.accountEpoch,items:items,key:sort,descending:descending) }

    var body: some View {
        Group {
            if items.isEmpty && !favorites {
                if kind == .recentlyAdded { BellCatalogEmpty(title:"Your library is empty",description:"Start by browsing the songs in your library.") } else { Color.clear }
            } else {
                let canRetainOrder = sortable && orderedFor.map {
                    $0.epoch == model.accountEpoch && $0.items == items
                } == true
                rows(grid,canRetainOrder ? order : items)
            }
        }
        .refreshable { if offline { await model.refreshOffline() } else { await model.load(kind,refresh:true) } }
        .toolbar { ToolbarItem(id: "bell.bar.more", placement: .topBarTrailing, showsByDefault: true) {
            Menu {
                ForEach([true,false],id:\.self) { wantsGrid in
                    Toggle(isOn:Binding(get:{grid==wantsGrid},set:{ _ in model.setNativeSetting(key+".layout",value:wantsGrid ? "grid":"list") })) {
                        Label {Text(wantsGrid ? "Grid":"List",tableName:"BellCatalog")} icon:{Image(systemName:wantsGrid ? "square.grid.2x2":"list.bullet")}
                    }
                }
                if sortable {
                    Divider()
                    ForEach(allowed) { option in
                        Toggle(isOn:Binding(get:{sort==option},set:{_ in
                            if option==sort,option != .playlistType {
                                model.setNativeSetting(key+".direction",value:descending ? "ascending":"descending")
                            } else {select(option)}
                        })) {
                            VStack(alignment:.leading) {
                                Text(option.label,tableName:"BellCatalog")
                                if option==sort,option != .playlistType {
                                    Text(option.date ? (descending ? "Newest first":"Oldest first"):(descending ? "Z–A":"A–Z"),tableName:"BellCatalog")
                                }
                            }
                        }
                    }
                }
            } label: { Label(String(localized:"More",table:"BellCatalog"),systemImage:"ellipsis").foregroundStyle(.primary) }
        } }
        .task(id:identity) {
            guard sortable else { return }
            let request = identity
            let sorted = await Task.detached(priority:.userInitiated) {
                request.key.sorted(request.items,descending:request.descending)
            }.value
            guard !Task.isCancelled, request.epoch == model.accountEpoch else { return }
            order = sorted; orderedFor = request
        }
    }

    private func select(_ sort: CatalogSort) {
        model.setNativeSetting(key + ".sort", value: sort.rawValue)
        if sort != .playlistType {
            model.setNativeSetting(key + ".direction", value: sort.date ? "descending" : "ascending")
        }
    }
}

