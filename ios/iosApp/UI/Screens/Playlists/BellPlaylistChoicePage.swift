// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

@MainActor
struct BellPlaylistChoicePage: View {
    let model: BellModel; let item: Item; let ownerEpoch: Int
    var additional:[Item]=[]
    @Environment(\.dismiss) private var dismiss
    @State private var changing = false
    @State private var create = false
    @State private var failure: String?
    var body: some View {
        Group {
            if create {
                BellNewPlaylistPage(model:model,owner:ownerEpoch,seed:item,additional:additional) { dismiss() }
            } else {
                VStack(alignment:.leading,spacing:0) {
                    Text("Add to playlist",tableName:"BellCatalog").font(.system(size:22,weight:.bold)).accessibilityAddTraits(.isHeader)
                    Button { create=true } label:{Text("New Playlist",tableName:"BellCatalog").frame(maxWidth:.infinity,minHeight:44)}
                        .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).padding(.top,20)
                    if let failure {Text(verbatim:failure).foregroundStyle(.secondary)}
                    switch model.shelf[.playlists] ?? .idle {
                    case .idle,.loading: EmptyView()
                    case .failed(let detail): BellLoadError(detail:detail){await load(true)}
                    case .loaded(let items):
                        ScrollView {
                            LazyVStack(spacing:0) {
                                ForEach(items) { playlist in
                                    Button {
                                guard ownerEpoch == model.accountEpoch, !changing else { return }
                                changing = true; failure = nil
                                Task {
                                    guard ownerEpoch == model.accountEpoch else { return }
                                    let saved = await model.addToPlaylist([item]+additional,playlistID:playlist.id)
                                    guard ownerEpoch == model.accountEpoch else { return }
                                    changing = false
                                    if saved { dismiss() } else { failure = model.notice }
                                }
                                    } label:{
                                        HStack(spacing:12) {BellArtwork(model:model,item:playlist,size:44,radius:5);Text(verbatim:playlist.title);Spacer()}
                                            .frame(maxWidth:.infinity,minHeight:52,alignment:.leading).contentShape(Rectangle())
                                    }.buttonStyle(.plain)
                                }
                            }
                        }.frame(maxHeight:440)
                    }
                    Spacer(minLength:0)
                }.padding(.horizontal,20).padding(.bottom,24)
                  .frame(maxWidth:.infinity,alignment:.topLeading).disabled(changing)
                  .bellModal(.large)
            .task { await load(false) }
            }
        }
        .onChange(of:model.accountEpoch) { _, epoch in if epoch != ownerEpoch { dismiss() } }
    }

    private func load(_ refresh:Bool) async {
        guard ownerEpoch == model.accountEpoch, item.allowsServerActions else { return }
        await model.load(.playlists,refresh:refresh)
    }
}

/// Android LibraryDialog.AddMusic: search the library, select tracks and add
/// the selected batch to the playlist that opened this sheet.
@MainActor
struct BellPlaylistAddMusicPage: View {
    let model: BellModel
    let playlist: Item
    let ownerEpoch: Int
    let completed: () async -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var selected = Set<String>()
    @State private var changing = false
    @State private var failure: String?

    private var songs: [Item] {
        guard case .loaded(let items)=model.shelf[.songs] else { return [] }
        return items.filter { $0.kind == .track && $0.allowsServerActions &&
            !$0.offlineCatalog && !model.deletedCatalogTrackIDs.contains($0.id) }
    }
    private var filtered: [Item] {
        let term=query.trimmingCharacters(in:.whitespacesAndNewlines)
        return songs.filter { term.isEmpty || $0.title.localizedCaseInsensitiveContains(term) ||
            $0.subtitle.localizedCaseInsensitiveContains(term) }
    }
    private var count: Int { songs.filter { selected.contains($0.id) }.count }

    var body: some View {
        VStack(alignment:.leading,spacing:0) {
            Text("Add music",tableName:"BellCatalog").font(.system(size:22,weight:.bold))
                .accessibilityAddTraits(.isHeader).padding(.bottom,20)
            TextField(String(localized:"Search library",table:"BellCatalog"),text:$query)
                .textFieldStyle(.roundedBorder)
            ScrollView {
                LazyVStack(alignment:.leading,spacing:0) {
                    switch model.shelf[.songs] ?? .idle {
                    case .idle,.loading: EmptyView()
                    case .failed(let detail):
                        BellLoadError(detail:detail) { await model.load(.songs,refresh:true) }
                    case .loaded:
                        ForEach(filtered) { track in
                            Button {
                                if selected.contains(track.id) { selected.remove(track.id) }
                                else { selected.insert(track.id) }
                            } label: {
                                HStack(spacing:10) {
                                    BellArtwork(model:model,item:track,size:44,radius:5)
                                    VStack(alignment:.leading,spacing:1) {
                                        Text(verbatim:track.title).font(.system(size:16)).lineLimit(1)
                                        Text(verbatim:track.subtitle).font(.system(size:14)).foregroundStyle(.secondary).lineLimit(1)
                                    }
                                    Spacer()
                                    Image(systemName:selected.contains(track.id) ? "checkmark" : "plus")
                                        .font(.system(size:22)).foregroundStyle(Color.accentColor)
                                }.frame(minHeight:56).contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityAddTraits(selected.contains(track.id) ? [.isSelected] : [])
                        }
                    }
                }
            }.frame(maxHeight:360)
            if let failure { Text(verbatim:failure).font(.footnote).foregroundStyle(.secondary) }
            Button {
                let batch=songs.filter { selected.contains($0.id) }
                guard !changing,ownerEpoch == model.accountEpoch,!batch.isEmpty else { return }
                changing=true;failure=nil
                Task { @MainActor in
                    defer { changing=false }
                    guard ownerEpoch == model.accountEpoch else { return }
                    let saved=await model.addToPlaylist(batch,playlistID:playlist.id)
                    guard ownerEpoch == model.accountEpoch else { return }
                    if saved { await completed() }
                    else { failure=model.notice }
                }
            } label: {
                Text("Add \(count) songs",tableName:"BellCatalog").frame(maxWidth:.infinity,minHeight:44)
            }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
             .disabled(count == 0 || changing).padding(.top,12)
            Spacer(minLength:0)
        }.padding(.horizontal,20).padding(.bottom,24)
        .frame(maxWidth:.infinity,alignment:.topLeading)
        .disabled(changing)
        .bellModal(.large,dismissDisabled:changing)
        .task(id:ownerEpoch) { if ownerEpoch == model.accountEpoch { await model.load(.songs) } }
        .onChange(of:model.accountEpoch) { _,epoch in if epoch != ownerEpoch { dismiss() } }
    }
}
