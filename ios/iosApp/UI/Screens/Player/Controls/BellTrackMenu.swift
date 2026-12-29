// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVKit
import MediaPlayer
import SwiftUI
import UIKit

@MainActor
struct BellTrackMenu: View {
    let model: BellModel
    let item: Item
    var meshSource:BellMeshSelectionSource? = nil
    var onSheet: (Bool) -> Void = { _ in }
    @Environment(\.bellOpenPlayerCatalogDetail) private var openCatalogDetail
    var hasShareableLyrics: Bool? = nil
    @State private var miniLyricOwner:BellPlaybackContactOwner?
    @State private var miniCanShare = false
    private enum Destination: Identifiable {
        case playlist(Item, Int), lyrics(Item, Int)
        var id: String {
            switch self {
            case .lyrics(let item,let epoch): "lyrics:"+String(epoch)+":"+item.id
            case .playlist(let item, let epoch): "playlist:" + String(epoch) + ":" + item.id
            }
        }
    }
    @State private var destination: Destination?
    @State private var deleteTarget: BellConfirmationTarget?
    var body: some View {
        Menu {
            ControlGroup {
                let busy = model.downloadProgress[item.id] != nil
                let saved = model.downloadedIDs.contains(item.id)
                Button(busy ? LocalizedStringKey("Downloading") : saved ? LocalizedStringKey("Downloaded") : LocalizedStringKey("Download"),
                       systemImage:saved ? "checkmark" : "arrow.down.circle.fill") {model.download(item)}
                    .disabled(busy || saved || !model.canDownload || !item.allowsServerActions)
                Button(model.favorite(item) ? LocalizedStringKey("Remove from favorites") : LocalizedStringKey("Favorites"),
                       systemImage:model.favorite(item) ? "star.fill" : "star") { Task { await model.toggleFavorite(item) } }
                if let link=trackLink { ShareLink(item:link) {Label("Share",systemImage:"square.and.arrow.up")} }
            }
            Section {
                Button(model.isPinned(item) ? LocalizedStringKey("Unpin") : LocalizedStringKey("Pin song"),systemImage:"pin") {model.togglePin(item)}
                    .disabled(!item.allowsServerActions)
                Button("Add to playlist",systemImage:"music.note.list") {destination = .playlist(item,model.accountEpoch)}
                    .disabled(!item.allowsServerActions || !model.collections.contains(.playlists))
            }
            Section {
                Button("Create station",systemImage:"dot.radiowaves.left.and.right") {model.createStation(item)}
                    .disabled(!item.allowsServerActions)
            }
            Section {
                Button("Go to album",systemImage:"square.stack") { if let link=item.albumLink { openCatalogDetail?(link) } }
                    .disabled(item.albumLink == nil)
                if item.artistLinks.count > 1 {
                    Menu("Go to artist",systemImage:"music.microphone") {
                        ForEach(item.artistLinks,id:\.self) { artist in Button(artist.title) { openCatalogDetail?(artist) } }
                    }
                } else {
                    Button("Go to artist",systemImage:"music.microphone") {
                        if let artist=item.artistLinks.first { openCatalogDetail?(artist) }
                    }.disabled(item.artistLinks.isEmpty)
                }
                Button("View credits",systemImage:"info.circle") {openCatalogDetail?(item.detailKey)}
                Button("Share lyrics",systemImage:"quote.bubble") {destination = .lyrics(item,model.accountEpoch)}
                    .disabled(!model.supportsLyrics || !(hasShareableLyrics ?? (miniLyricOwner == BellPlaybackContactOwner(model) && miniCanShare)))
            }
            if model.downloadedIDs.contains(item.id) || (item.bellCanDeleteTrack && !model.deletedCatalogTrackIDs.contains(item.id)) {
                Section {
                    if model.downloadedIDs.contains(item.id) {
                        Button("Remove download",systemImage:"xmark.circle") {Task {await model.removeDownload(item)}}
                    }
                    if item.bellCanDeleteTrack && !model.deletedCatalogTrackIDs.contains(item.id) {
                        Button(String(localized:"Delete from library",table:"BellCatalog"),systemImage:"trash",role:.destructive) {
                            deleteTarget = .init(epoch:model.accountEpoch,id:item.id)
                        }
                    }
                }
            }
        } label: {
            // Full player metadata uses Title 3 / semibold / medium at
            // Large...ExtraLarge. MiniPlayer uses Body / semibold / large.
            Group {
                if meshSource == nil {
                    Image(systemName:"ellipsis").font(.body.weight(.semibold)).imageScale(.large)
                } else {
                    Image(systemName:"ellipsis").font(.title3.weight(.semibold)).imageScale(.medium)
                        .dynamicTypeSize(.large ... .xLarge)
                }
            }.frame(maxWidth: .infinity,maxHeight:.infinity).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel("More")
        .modifier(BellTrackDeleteConfirmation(model:model,item:item,target:$deleteTarget))
        .bellSheet(item: $destination, onDismiss: {onSheet(false)}) { route in
            switch route {
            case .lyrics(let song,let epoch):
                BellMenuLyricShare(model:model,item:song,epoch:epoch,source:meshSource)
            case .playlist(let song, let epoch):
                BellPlaylistChoicePage(model:model,item:song,ownerEpoch:epoch)
            }
        }
        .task(id:hasShareableLyrics == nil ? BellPlaybackContactOwner(model) : nil) {
            guard hasShareableLyrics == nil, model.supportsLyrics, model.displayItem?.id == item.id else { return }
            let owner=BellPlaybackContactOwner(model)
            miniCanShare=false; miniLyricOwner=owner
            let doc=try? await model.lyrics(for:item,translation:nil)
            guard !Task.isCancelled, owner==BellPlaybackContactOwner(model) else {return}
            miniCanShare=doc?.lines.contains(where:{!$0.text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty}) == true
        }
        .onChange(of: destination?.id) { _, id in if id != nil { onSheet(true) } }
        .onChange(of: model.accountEpoch) { _, _ in destination = nil }
        .onDisappear { onSheet(false) }
    }

    // Share only the public catalog route for protocols with a known web client.
    // Never carry credentials, query tokens or the internal stream URL into a share sheet.
    private var trackLink:URL? {
        guard item.allowsServerActions, case .signedIn(let account)=model.phase,
              ["jellyfin","emby"].contains(account.service.lowercased()),
              var parts=URLComponents(string:account.address),let host=parts.host,!host.isEmpty,
              ["http","https"].contains(parts.scheme?.lowercased() ?? "") else {return nil}
        parts.user=nil; parts.password=nil; parts.query=nil; parts.fragment=nil
        guard let base=parts.url else {return nil}
        var destination=URLComponents(url:base.appendingPathComponent("web",isDirectory:true),resolvingAgainstBaseURL:false)
        var route=URLComponents();route.path="/details";route.queryItems=[URLQueryItem(name:"id",value:item.id)]
        destination?.percentEncodedFragment=route.string
        return destination?.url
    }


}

@MainActor
private struct BellMenuLyricShare:View {
    let model:BellModel
    let item:Item
    let epoch:Int
    let source:BellMeshSelectionSource?
    @State private var thumb:UIImage?
    @State private var lines:[Lyrics.Line]=[]
    @State private var initial=""
    @State private var loading=true
    @State private var error:String?
    @State private var attempt=0
    var body:some View {
        let current=model.displayItem?.id==item.id
        let artItem=model.meshItem ?? item
        BellLyricShareView(item:item,artwork:thumb ?? (current ? model.currentArtworkImage : nil),lines:lines,initialID:initial,
                           pending:loading,emptyMessage:error,retry:error == nil ? nil : {attempt += 1},
                           selectionSource:current ? source : nil,meshIdentity:"\(epoch):\(artItem.id):\(artItem.artworkKey ?? "")")
        .task(id:item.artworkKey) {
            thumb=nil
            guard epoch==model.accountEpoch else{return}
            let image=await model.image(for:item,pixels:132)
            if !Task.isCancelled && epoch==model.accountEpoch {thumb=image}
        }.task(id:attempt) {
            guard model.accountEpoch==epoch else {return}
            loading=true;error=nil
            do {
                let body=try await model.catalogLyrics(for:item)
                guard !Task.isCancelled,model.accountEpoch==epoch else {return}
                lines=body?.lines.filter{!$0.isBackground && !$0.text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty} ?? []
                let at=model.displayItem?.id==item.id ? model.displayPlayback.position : 0
                initial=lines.last(where:{($0.start ?? .infinity)<=at})?.id ?? lines.first?.id ?? ""
                loading=false
            } catch is CancellationError {} catch {
                guard !Task.isCancelled,model.accountEpoch==epoch else {return}
                self.error=model.message(error);loading=false
            }
        }
    }
}
