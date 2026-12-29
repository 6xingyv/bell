// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

@MainActor
struct BellLibraryView: View {
    let model: BellModel
    var offline = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var editor: Bool?

    private var pins: [Item] {
        guard offline else { return model.pins }
        guard let shelf = model.offlineLibrary else { return [] }
        let allowed = Set((shelf.songs+shelf.albums+shelf.playlists+shelf.artists).map(\.id))
        return model.pins.filter { allowed.contains($0.id) }.map { $0.forCatalog(offline:true) }
    }

    private var sections: [CollectionKind] {
        if offline {
            return model.offlineLibrarySectionOrder.filter {
                model.shownOfflineLibraryShelves.contains($0) && [.albums,.artists,.playlists,.songs,.favorites].contains($0)
            }
        }
        return model.shownLibraryShelves.filter { $0 != .recentlyAdded }
    }

    private var showsRecent: Bool {
        offline ? model.offlineLibrary != nil : model.collections.contains(.recentlyAdded)
    }

    private var offlineRecent: [Item] {
        guard let shelf = model.offlineLibrary, !shelf.songs.isEmpty else { return [] }
        let albumIDs = Set(shelf.albums.map(\.id))
        // Locally imported or standalone songs may not have an album.
        let standalone = shelf.songs.filter { song in
            song.albumLink.map { !albumIDs.contains($0.id) } ?? true
        }
        return (shelf.albums + standalone).sorted {
            let first = $0.createdDate ?? ""
            let second = $1.createdDate ?? ""
            return first == second ? $0.id < $1.id : first > second
        }.map { $0.forCatalog(offline:true) }
    }

    private func setEditor(_ value: Bool?) {
        withAnimation(reduceMotion ? nil : .default) { editor = value }
    }

    var body: some View {
        Group {
            if editor == false {
                BellLibraryEditor(model:model,offlineSections:offline,finishEditing:{ setEditor(nil) })
            } else {
                GeometryReader { proxy in library(BellCatalogPageMetrics(proxy)) }
            }
        }
        .bellNavigationToolbarForeground()
        .task(id:model.accountEpoch) {
            if !offline && model.collections.contains(.recentlyAdded) { await model.load(.recentlyAdded) }
        }
        .task(id:offline ? model.offlineRevision : 0) {
            guard offline else { return }
            do {
                try await Task.sleep(for:.milliseconds(150))
                await model.refreshOffline()
            } catch is CancellationError {} catch { model.show(error) }
        }
    }

    private func library(_ metrics:BellCatalogPageMetrics)->some View {
        let displayedPins = pins
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                if editor == true && !offline {
                    BellLibraryEditor(model:model,startsWithPins:true,finishEditing:{ setEditor(nil) },pinMetrics:metrics)
                } else if !displayedPins.isEmpty {
                    BellPinGrid(items:displayedPins,metrics:metrics) { _,item in
                        BellCatalogTile(model:model,item:item,playlist:displayedPins,compact:true)
                    }.accessibilityLabel(Text("Pins",tableName:"BellCatalog"))
                }
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(sections) { kind in
                        sectionLink(kind,metrics:metrics)
                    }
                }
                if showsRecent {
                    Text("Recently Added",tableName:"BellCatalog").font(.system(size:22,weight:.bold))
                        .accessibilityAddTraits(.isHeader).padding(.horizontal,metrics.inset).padding(.top,28).padding(.bottom,14)
                    recentContent(metrics)
                }
                if offline, let failure=model.offlineFailure {
                    BrowseInlineFailure(detail:failure) { await model.refreshOffline() }
                        .padding(.horizontal,metrics.inset)
                }
            }.padding(.top,(editor == true || !displayedPins.isEmpty) ? 0:12).padding(.bottom,12)
        }.navigationTitle(offline ? String(localized:"Downloaded",table:"BellCatalog") : String(localized:"Library",table:"BellCatalog"))
            .toolbar {
                if editor == nil {
                    if offline {
                        ToolbarItem(id: "bell.bar.manageDownloads", placement: .topBarTrailing, showsByDefault: true) {
                            NavigationLink { BellDownloadManagement(model:model).bellShellRoute() } label: {
                                Label(String(localized:"Downloads",table:"BellCatalog"),systemImage:"internaldrive")
                            }.tint(.primary)
                        }
                    }
                    ToolbarItem(id: "bell.bar.more", placement: .topBarTrailing, showsByDefault: true) {
                        BellNativeCatalogMenuButton(circularGlass: !offline) { anchor in
                            let owner=model.accountEpoch
                            let sections=bellNativeMenuAction(String(localized:"Edit Sections",table:"BellCatalog"),"checklist") { [weak anchor] in
                                (anchor as? BellMenuDismissalButton)?.afterMenuDismissal {
                                    if owner == model.accountEpoch && editor == nil { setEditor(false) }
                                }
                            }
                            if offline { return UIMenu(title:"",children:[sections]) }
                            let pins=bellNativeMenuAction(String(localized:"Edit Pins",table:"BellCatalog"),"pin",enabled:!model.pins.isEmpty) { [weak anchor] in
                                (anchor as? BellMenuDismissalButton)?.afterMenuDismissal {
                                    if owner == model.accountEpoch && editor == nil { setEditor(true) }
                                }
                            }
                            return UIMenu(title:"",children:[pins,sections])
                        }.frame(width:44,height:44)
                    }
                    // The online More button supplies its own single UIKit
                    // glass platter. Keep Downloaded's existing action group.
                    .sharedBackgroundVisibility(offline ? .visible : .hidden)
                    if !offline { BellRootAccountToolbarContent() }
                }
            }
            .refreshable {
                if offline { await model.refreshOffline() }
                else if model.collections.contains(.recentlyAdded) { await model.load(.recentlyAdded,refresh:true) }
            }
    }

    @ViewBuilder private func sectionLink(_ kind:CollectionKind,metrics:BellCatalogPageMetrics)->some View {
        Group {
            if offline {
                NavigationLink { OfflineCollection(model:model,kind:kind).bellShellRoute() } label: {
                    sectionRow(kind,metrics:metrics)
                }
            } else {
                NavigationLink(value:kind) { sectionRow(kind,metrics:metrics) }
            }
        }.buttonStyle(.plain)
    }

    private func sectionRow(_ kind:CollectionKind,metrics:BellCatalogPageMetrics)->some View {
        HStack(spacing: 16) {
            Image(systemName:kind.symbol).font(.system(size:25)).foregroundStyle(.tint).frame(width:25)
            Text(kind.title,tableName:"BellCatalog").font(.body)
            Spacer(); Image(systemName:"chevron.forward").font(.system(size:19,weight:.semibold)).foregroundStyle(.tertiary)
        }.padding(.horizontal,metrics.inset).frame(maxWidth:.infinity,minHeight:52,alignment:.leading).contentShape(Rectangle())
            .overlay(alignment:.bottom) {
                Rectangle().fill(scheme == .dark ? Color(white:56/255) : Color(red:228/255,green:228/255,blue:230/255))
                    .frame(height:1).padding(.leading,metrics.inset+41).padding(.trailing,max(0,metrics.inset-4)).accessibilityHidden(true)
            }
    }

    @ViewBuilder private func recentContent(_ metrics:BellCatalogPageMetrics)->some View {
        Group {
            if offline {
                let items = offlineRecent
                if !items.isEmpty { BellCatalogGrid(model:model,items:items) }
                else { BellCatalogEmpty(title:"No downloads yet",description:"Download songs or albums to listen offline here.") }
            } else {
                switch model.shelf[.recentlyAdded] ?? .idle {
                case .loaded(let items) where !items.isEmpty: BellCatalogGrid(model:model,items:items)
                case .loaded: BellCatalogEmpty(title:"Your library is empty",description:"Start by browsing the songs in your library.")
                case .failed(let detail): BrowseInlineFailure(detail:detail) { await model.load(.recentlyAdded,refresh:true) }
                default: EmptyView()
                }
            }
        }.padding(.horizontal,metrics.inset)
    }
}
