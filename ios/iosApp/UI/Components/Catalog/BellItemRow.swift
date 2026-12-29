// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

struct BellItemRow: View {
    let model: BellModel
    let item: Item
    let items: [Item]
    var number: Int? = nil
    var rowSubtitle: String? = nil
    private var byline:String { rowSubtitle ?? item.subtitle }
    var rowInsets: CGFloat = 0
    var rowMinHeight: CGFloat = 0
    var searchResult = false
    var selectedIndex: Int? = nil
    var showsLyricShare = false
    var albumInk = false
    var onDidSelect: () -> Void = {}
    var albumSwipeActions = false
    var onDeleted: () async -> Void = {}
    /// Credits uses the exact catalog track menu, without its recursive credits action.
    var creditsToolbar = false
    @State private var showingPlaylists = false
    @State private var collectionSongs:[Item]=[]
    @State private var showingLyricShare = false
    @State private var actionAccount: Int?
    @State private var deleteTarget: BellConfirmationTarget?
    @Environment(\.bellOpenCatalogArtist) private var openCatalogDetail
    @Environment(\.bellOpenCatalogCredits) private var openCatalogCredits

    var body: some View {
        if item.kind == .track && creditsToolbar {
            BellNativeCatalogMenuButton { anchor in nativeTrackMenu(anchor) }
                .frame(width:44,height:44)
                .accessibilityLabel(Text("More",tableName:"BellCatalog"))
                .modifier(BellTrackDeleteConfirmation(model:model,item:item,target:$deleteTarget,onDeleted:onDeleted))
                .bellSheet(isPresented:$showingPlaylists) {
                    if let actionAccount { BellPlaylistChoicePage(model:model,item:item,ownerEpoch:actionAccount) }
                }
        } else if item.kind == .track {
            HStack(spacing: 0) {
                Button {
                    guard model.canQueue(item) else { return }
                    onDidSelect(); model.play(items, starting: item, selectedIndex: selectedIndex)
                } label: { content.padding(.leading,rowInsets).contentShape(Rectangle()) }
                .buttonStyle(.plain)
                if albumSwipeActions && openCatalogDetail != nil && openCatalogCredits != nil {
                    BellNativeCatalogMenuButton { anchor in nativeTrackMenu(anchor) }
                        .frame(width:40,height:44).padding(.trailing,rowInsets)
                        .accessibilityLabel(Text("More",tableName:"BellCatalog"))
                } else {
                    Menu { actions } label: {
                        Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold))
                            .frame(width:40,height:44).padding(.trailing,rowInsets).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityLabel(Text("More",tableName:"BellCatalog"))
                }
            }
                .contextMenu { actions }
                .modifier(BellTrackDeleteConfirmation(model:model,item:item,target:$deleteTarget,onDeleted:onDeleted))
                // Music's ContainerDetail registers native list action
                // providers for its track section. This row is already hosted
                // by SwiftUI List, so use its native swipe action integration
                // rather than a second pan recognizer, fake capsule actions,
                // or a nested scrolling collection.
                .swipeActions(edge:.leading,allowsFullSwipe:true) {
                    let scope=BellPlaybackContactOwner(model).scope
                    let canQueue=model.canQueue(item)
                    if albumSwipeActions {
                        // Shared MusicSwipeRow.kt presents Play Last nearest
                        // the leading edge only when a manual queue exists.
                        // The remote device contract does not export that
                        // count; preserve available remote actions instead.
                        if canQueue && (model.queue.manualUpcomingCount>0 || model.remoteTargetID != nil || !model.canInsertNext) {
                            Button { enqueueFromSwipe(next:false,scope:scope) } label:{
                                Image(systemName:"text.line.last.and.arrowtriangle.forward")
                            }.accessibilityLabel(Text("Add to end of queue",tableName:"BellCatalog")).tint(Color(uiColor:.systemOrange))
                        }
                        if canQueue && model.canInsertNext {
                            Button { enqueueFromSwipe(next:true,scope:scope) } label:{
                                Image(systemName:"text.line.first.and.arrowtriangle.forward")
                            }.accessibilityLabel(Text("Play Next",tableName:"BellCatalog")).tint(Color(uiColor:.systemIndigo))
                        }
                    } else {
                        if canQueue && model.canInsertNext {
                            Button(String(localized:"Play Next",table:"BellCatalog"),systemImage:"text.line.first.and.arrowtriangle.forward") { enqueueFromSwipe(next:true,scope:scope) }
                        }
                        if canQueue {
                            Button(String(localized:"Add to Queue",table:"BellCatalog"),systemImage:"text.append") { enqueueFromSwipe(next:false,scope:scope) }
                        }
                    }
                }
                .swipeActions(edge:.trailing,allowsFullSwipe:albumSwipeActions && !model.downloadedIDs.contains(item.id)) {
                    let epoch=model.accountEpoch
                    if model.downloadedIDs.contains(item.id) {
                        // Local removal is not Android's LibraryDialog.Delete
                        // (server media deletion). Keep the existing distinct
                        // Remove Download action and never full-swipe it.
                        Button(role:.destructive) {
                            Task { @MainActor in
                                guard epoch==model.accountEpoch,model.downloadedIDs.contains(item.id) else{return}
                                await model.removeDownload(item)
                            }
                        } label: {
                            if albumSwipeActions { Image(systemName:"trash.fill") }
                            else { Label(String(localized:"Remove Download",table:"BellCatalog"),systemImage:"trash") }
                        }.accessibilityLabel(Text("Remove Download",tableName:"BellCatalog"))
                         .disabled(model.downloadProgress[item.id] != nil)
                    } else if model.canDownload && item.allowsServerActions && model.downloadProgress[item.id]==nil {
                        Button {
                            guard epoch==model.accountEpoch,model.canDownload,item.allowsServerActions,
                                  !model.downloadedIDs.contains(item.id),model.downloadProgress[item.id]==nil else{return}
                            model.download(item)
                        } label: {
                            if albumSwipeActions { Image(systemName:"arrow.down") }
                            else { Label(String(localized:"Download",table:"BellCatalog"),systemImage:"arrow.down") }
                        }.accessibilityLabel(Text("Download",tableName:"BellCatalog"))
                         .tint(albumSwipeActions ? Color(uiColor:.systemBlue):Color.accentColor)
                    }
                }
                .bellSheet(isPresented:$showingPlaylists) {
                    if let actionAccount {
                        BellPlaylistChoicePage(model:model,item:item,ownerEpoch:actionAccount)
                    }
                }
                .bellSheet(isPresented:$showingLyricShare) {
                    if let actionAccount {
                        BellCatalogLyricsPage(model:model,item:item,ownerEpoch:actionAccount)
                    }
                }
        } else {
            HStack(spacing:0) {
                BellCoverLink(item:item) {
                    content.padding(.leading,rowInsets).padding(.trailing,searchResult ? 0:rowInsets).contentShape(Rectangle())
                }.buttonStyle(.plain).simultaneousGesture(TapGesture().onEnded { onDidSelect() })
                if searchResult {
                    Menu { collectionActions } label:{
                        Image(systemName:"ellipsis").font(.system(size:18,weight:.semibold))
                            .frame(width:40,height:44).padding(.trailing,rowInsets).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityLabel(Text("More",tableName:"BellCatalog"))
                }
            }.contextMenu { collectionActions }
            .bellSheet(isPresented:$showingPlaylists) {
                if let epoch=actionAccount,epoch==model.accountEpoch,let first=collectionSongs.first {
                    BellPlaylistChoicePage(model:model,item:first,ownerEpoch:epoch,additional:Array(collectionSongs.dropFirst()))
                }
            }
        }
    }

    private func nativeTrackMenu(_ anchor:UIButton) -> UIMenu {
        let epoch=model.accountEpoch
        func current() -> Bool { epoch == model.accountEpoch }
        func title(_ value:String.LocalizationValue) -> String { String(localized:value,table:"BellCatalog") }
        let busy=model.downloadProgress[item.id] != nil
        let saved=model.downloadedIDs.contains(item.id)
        let favorite=model.favorite(item)
        let server=item.allowsServerActions && !item.offlineCatalog
        var children:[UIMenuElement] = [
            bellNativeMenuAction(title(busy ? "Downloading":saved ? "Downloaded":"Download"),saved ? "checkmark":"arrow.down.circle.fill",
                enabled:!busy && !saved && model.canDownload && server) { if current() { model.download(item) } },
            bellNativeMenuAction(title(favorite ? "Remove from favorites":"Favorites"),favorite ? "star.fill":"star",enabled:server) {
                if current() { Task { await model.toggleFavorite(item) } }
            },
            bellNativeShareAction(title("Share"),url:model.catalogShareURL(item),anchor:anchor)
        ]
        if server {
            children += [
                bellNativeMenuAction(title(model.isPinned(item) ? "Unpin":"Pin song"),"pin") {
                    if current() { model.togglePin(item) }
                },
                bellNativeMenuAction(title("Add to playlist"),"music.note.list",enabled:model.collections.contains(.playlists)) {
                    if current() { actionAccount=epoch;showingPlaylists=true }
                },
                bellNativeMenuAction(title("Create station"),"dot.radiowaves.left.and.right") {
                    if current() { model.createStation(item) }
                }
            ]
        }
        func navigate(_ key:DetailKey) {
            guard current() else{return}
            // Toolbar glass must finish its return-to-anchor animation
            // before pushing another page.
            if creditsToolbar,let button=anchor as? BellMenuDismissalButton {
                button.afterMenuDismissal { if current() { openCatalogDetail?(key) } }
            } else {openCatalogDetail?(key)}
        }
        var links:[UIMenuElement]=[]
        if let album=item.albumLink {
            links.append(bellNativeMenuAction(title("Go to album"),"square.stack") {
                navigate(album)
            })
        }
        let artists=item.artistLinks.filter { !$0.id.isEmpty }
        if artists.count == 1,let artist=artists.first {
            links.append(bellNativeMenuAction(title("Go to artist"),"music.microphone") {
                navigate(artist)
            })
        } else if !artists.isEmpty {
            links.append(UIMenu(title:title("Go to artist"),image:UIImage(systemName:"music.microphone"),children:artists.map { artist in
                bellNativeMenuAction(artist.title,nil) { navigate(artist) }
            }))
        }
        if !creditsToolbar {
            links.append(bellNativeMenuAction(title("View credits"),"info.circle") {
                if current() { openCatalogCredits?(item.detailKey) }
            })
        }
        links.append(bellNativeMenuAction(title("Share lyrics"),"quote.bubble",enabled:showsLyricShare && model.supportsLyrics) {
            if current() { actionAccount=epoch;showingLyricShare=true }
        })
        children.append(UIMenu(title:"",options:.displayInline,children:links))
        var ending:[UIMenuElement]=[]
        if saved {
            ending.append(bellNativeMenuAction(title("Remove download"),"xmark.circle",enabled:!busy) {
                if current() { Task { await model.removeDownload(item) } }
            })
        }
        if item.bellCanDeleteTrack && !model.deletedCatalogTrackIDs.contains(item.id) {
            ending.append(bellNativeMenuAction(title("Delete from library"),"trash",destructive:true) {
                if current() { deleteTarget = .init(epoch:epoch,id:item.id) }
            })
        }
        if !ending.isEmpty { children.append(UIMenu(title:"",options:.displayInline,children:ending)) }
        return bellNativeQuickMenu(children)
    }

    private func enqueueFromSwipe(next:Bool,scope:BellPlaybackContactOwner.Scope) {
        Task { @MainActor in
            guard BellPlaybackContactOwner(model).scope==scope, model.canQueue(item),
                  !next || model.canInsertNext else{return}
            await model.enqueue(item,next:next)
        }
    }

    @ViewBuilder private var collectionActions:some View {
        if item.kind == .artist {
            Button { model.createStation(item) } label:{Label {Text("Create station",tableName:"BellCatalog")} icon:{Image(systemName:"dot.radiowaves.left.and.right")}}
                .disabled(!item.allowsServerActions)
            if let url=model.catalogShareURL(item) { ShareLink(item:url) { Label {Text("Share artist",tableName:"BellCatalog")} icon:{Image(systemName:"square.and.arrow.up")} } }
            Button { model.hideRecommendation(item) } label:{Label {Text("Show fewer recommendations",tableName:"BellCatalog")} icon:{Image(systemName:"hand.thumbsdown")}}.disabled(!item.allowsServerActions)
        } else if item.kind == .album {
            ControlGroup {
                Button {model.downloadWholeCollection(item)} label:{Label(model.downloadedCollectionIDs.contains(item.id) ? String(localized:"Downloaded",table:"BellCatalog") : String(localized:"Download",table:"BellCatalog"),systemImage:"arrow.down.circle.fill")}
                    .disabled(!item.allowsServerActions || !model.canDownload || model.downloadedCollectionIDs.contains(item.id) || model.downloadProgress[item.id] != nil)
                favoriteAction
                if let url=model.catalogShareURL(item) { ShareLink(item:url) { Label(String(localized:"Share",table:"BellCatalog"),systemImage:"square.and.arrow.up") } }
            }.controlGroupStyle(.compactMenu).labelStyle(.titleAndIcon)
            Button {model.togglePin(item)} label:{Label {Text(model.isPinned(item) ? "Unpin":"Pin album",tableName:"BellCatalog")} icon:{Image(systemName:"pin")}}.disabled(!item.allowsServerActions)
            Button {
                let epoch=model.accountEpoch
                Task {
                    do {
                        let tracks=try await model.catalogDetail(item.id).tracks
                        guard epoch==model.accountEpoch,!tracks.isEmpty,tracks.allSatisfy(\.allowsServerActions) else{return}
                        actionAccount=epoch;collectionSongs=tracks;showingPlaylists=true
                    } catch is CancellationError {} catch { if epoch==model.accountEpoch { model.show(error) } }
                }
            } label:{Label {Text("Add to playlist",tableName:"BellCatalog")} icon:{Image(systemName:"music.note.list")}}.disabled(!item.allowsServerActions)
            Divider()
            Button {model.hideRecommendation(item)} label:{Label {Text("Show fewer recommendations",tableName:"BellCatalog")} icon:{Image(systemName:"hand.thumbsdown")}}.disabled(!item.allowsServerActions)
        } else {
            NavigationLink(value:item.detailKey) { Label(String(localized:"Open",table:"BellCatalog"),systemImage:"play") }
            favoriteAction
        }
        if [.album,.playlist].contains(item.kind),model.downloadedCollectionIDs.contains(item.id) {
            Divider()
            BellRemoveCollectionDownloadAction(model:model,item:item)
        }
    }
    private var favoriteAction:some View {
        Button { Task { await model.toggleFavorite(item) } } label: {
            Label {Text(model.favorite(item) ? "Remove from favorites":"Favorites",tableName:"BellCatalog")} icon:{Image(systemName:model.favorite(item) ? "star.fill":"star")}
        }.disabled(!item.allowsServerActions)
    }
    @ViewBuilder private var actions: some View {
        ControlGroup {
            Button { model.download(item) } label: {
                Label(model.downloadProgress[item.id] != nil ? String(localized:"Downloading",table:"BellCatalog") : model.downloadedIDs.contains(item.id) ? String(localized:"Downloaded",table:"BellCatalog") : String(localized:"Download",table:"BellCatalog"),
                      systemImage:model.downloadedIDs.contains(item.id) ? "checkmark":"arrow.down.circle.fill")
            }.disabled(!model.canDownload || !item.allowsServerActions || model.downloadProgress[item.id] != nil || model.downloadedIDs.contains(item.id))
            Button { Task { await model.toggleFavorite(item) } } label: {
                Label { Text(model.favorite(item) ? "Remove from favorites":"Favorites",tableName:"BellCatalog") } icon:{Image(systemName:model.favorite(item) ? "star.fill":"star")}
            }
            if let url=model.catalogShareURL(item) { ShareLink(item:url) { Label(String(localized:"Share",table:"BellCatalog"),systemImage:"square.and.arrow.up") } }
        }.controlGroupStyle(.compactMenu).labelStyle(.titleAndIcon)
        if item.allowsServerActions {
            Button { model.togglePin(item) } label: { Label {Text(model.isPinned(item) ? "Unpin":"Pin song",tableName:"BellCatalog")} icon:{Image(systemName:"pin")} }
            Button { actionAccount=model.accountEpoch;showingPlaylists=true } label: { Label {Text("Add to playlist",tableName:"BellCatalog")} icon:{Image(systemName:"music.note.list")} }
            Divider()
            Button { model.createStation(item) } label:{Label {Text("Create station",tableName:"BellCatalog")} icon:{Image(systemName:"dot.radiowaves.left.and.right")}}
        }
        Divider()
        if let album=item.albumLink {
            NavigationLink(value:album) { Label {Text("Go to album",tableName:"BellCatalog")} icon:{Image(systemName:"square.stack")} }
        }
        let artists=item.artistLinks.filter { !$0.id.isEmpty }
        if artists.count == 1,let artist=artists.first {
            NavigationLink(value:artist) { Label { Text("Go to artist",tableName:"BellCatalog") } icon:{ Image(systemName:"music.microphone") } }
        } else if !artists.isEmpty {
            Menu { ForEach(artists,id:\.self) { a in NavigationLink(a.title,value:a) } } label: { Label {Text("Go to artist",tableName:"BellCatalog")} icon:{Image(systemName:"music.microphone")} }
        }
        NavigationLink(value:BellCatalogLeaf.creditsItem(item.detailKey)) {
            Label {Text("View credits",tableName:"BellCatalog")} icon:{Image(systemName:"info.circle")}
        }
        Button { actionAccount=model.accountEpoch;showingLyricShare=true } label: { Label {Text("Share lyrics",tableName:"BellCatalog")} icon:{Image(systemName:"quote.bubble")} }
            .disabled(!showsLyricShare || !model.supportsLyrics)
        if model.downloadedIDs.contains(item.id) {
            Divider()
            Button(role:.destructive) { Task { await model.removeDownload(item) } } label:{Label {Text("Remove download",tableName:"BellCatalog")} icon:{Image(systemName:"xmark.circle")}}
                .disabled(model.downloadProgress[item.id] != nil)
        }
        if item.bellCanDeleteTrack && !model.deletedCatalogTrackIDs.contains(item.id) {
            if !model.downloadedIDs.contains(item.id) { Divider() }
            Button(String(localized:"Delete from library",table:"BellCatalog"),systemImage:"trash",role:.destructive) {
                deleteTarget = .init(epoch:model.accountEpoch,id:item.id)
            }
        }
    }
    @ScaledMetric(relativeTo: .body) private var nameSize: CGFloat = 17
    @ScaledMetric(relativeTo: .footnote) private var subSize: CGFloat = 14
    private var collectionRow: Bool { !searchResult && item.kind != .track && rowMinHeight >= 58 }
    private var content: some View {
        HStack(spacing: 0) {
            if let number {
                Text(number.formatted()).monospacedDigit().foregroundStyle(albumInk ? Color.white.opacity(0.50):Color.secondary).bellVibrantForegroundIf(albumInk).frame(width:31)
            } else {
                BellArtwork(model:model,item:item,size:searchResult ? 56 : collectionRow ? 64 : 48,round:item.kind == .artist,radius:5).bellCoverArtwork()
                    .padding(.trailing,12)
            }
            VStack(alignment:.leading,spacing:0) {
                Text(verbatim:item.title).font(.system(size:nameSize)).foregroundStyle(.primary).lineLimit(1)
                if searchResult {
                    let type: LocalizedStringKey = switch item.kind {
                    case .track: "Songs"; case .album: "Albums"; case .playlist: "Playlists"; case .artist: "Artists"; case .genre: "Genre"; default: "Music"
                    }
                    HStack(spacing:3) { Text(type,tableName:"BellCatalog"); if !item.subtitle.isEmpty { Text("·"); Text(verbatim:item.subtitle) } }
                        .font(.system(size:13)).foregroundStyle(.gray).lineLimit(1)
                } else if !byline.isEmpty {
                    Text(verbatim:byline).font(.system(size:collectionRow ? subSize * 13 / 14 : subSize)).foregroundStyle(albumInk ? Color.white.opacity(0.50):Color.secondary).bellVibrantForegroundIf(albumInk)
                        .lineLimit(number == nil ? 1 : 2)
                }
            }
            Spacer(minLength: 0)
            if collectionRow { Image(systemName:"chevron.forward").font(.system(size:20)).foregroundStyle(Color(red:197/255,green:197/255,blue:199/255)) }
            else if let progress = model.downloadProgress[item.id] {
                BellDownloadRing(progress:progress,color:albumInk ? .white.opacity(0.5) : .secondary,side:12)
                    .frame(width:22)
                    .accessibilityLabel(Text("Downloading",tableName:"BellCatalog"))
                    .accessibilityValue(progress.formatted(.percent))
            } else if model.downloadedIDs.contains(item.id) {
                Image(systemName:"arrow.down.circle.fill").font(.caption).foregroundStyle(.secondary).bellVibrantForegroundIf(albumInk).accessibilityLabel(String(localized:"Downloaded",table:"BellCatalog"))
            }
        }.padding(.vertical,number != nil && !byline.isEmpty ? 10 : 0)
            .frame(maxWidth:.infinity,minHeight:max(rowMinHeight,collectionRow ? 80 : number == nil ? 56 : 52),alignment:.leading)
            .contentShape(Rectangle()).accessibilityElement(children:.combine)
    }
}


extension View {
    func bellCollectionSeparator(inset:CGFloat) -> some View {
        overlay(alignment:.bottom) {
            Rectangle().fill(Color(red:228/255,green:228/255,blue:230/255)).frame(height:0.5)
                .padding(.leading,inset+76).padding(.trailing,inset).allowsHitTesting(false)
        }
    }
}

extension Item {
    var bellCanDeleteTrack: Bool {
        kind == .track && canDeleteFromLibrary && allowsServerActions && !offlineCatalog
    }
}

@MainActor
struct BellTrackDeleteConfirmation: ViewModifier {
    let model: BellModel
    let item: Item
    @Binding var target: BellConfirmationTarget?
    var onDeleted: () async -> Void = {}
    @State private var deleting = false

    func body(content: Content) -> some View {
        let source = BellConfirmationTarget(epoch:model.accountEpoch,id:item.id)
        content.alert(Text("Delete “\(item.title)”?",tableName:"BellCatalog"),
                      isPresented:$target.bellPresents(source),presenting:target) { selected in
            Button(String(localized:"Delete from library",table:"BellCatalog"),role:.destructive) {
                guard selected == source, selected.epoch == model.accountEpoch, !deleting,
                      item.bellCanDeleteTrack, !model.deletedCatalogTrackIDs.contains(item.id) else { return }
                deleting = true
                Task { @MainActor in
                    defer { deleting = false }
                    guard selected.epoch == model.accountEpoch else { return }
                    do {
                        try await model.deleteTrack(item)
                        if selected.epoch == model.accountEpoch { await onDeleted() }
                    } catch is CancellationError {} catch {
                        if selected.epoch == model.accountEpoch { model.show(error) }
                    }
                }
            }
            Button(String(localized:"Cancel",table:"BellCatalog"),role:.cancel) {}
        } message: { _ in
            Text("The server will delete this item and may also delete its media file. This action can’t be undone.",tableName:"BellCatalog")
        }
        .onChange(of:model.accountEpoch) { _,_ in target=nil }
    }
}

/// Apple's public medium element size renders the first three actions with
/// icons and titles in a horizontal row; the rest remain full-width items.
@MainActor
func bellNativeQuickMenu(_ children:[UIMenuElement]) -> UIMenu {
    let menu=UIMenu(title:"",children:children)
    menu.preferredElementSize = .medium
    return menu
}
@MainActor
func bellNativeMenuAction(_ title:String,_ symbol:String?,enabled:Bool=true,destructive:Bool=false,
                          action:@escaping @MainActor () -> Void) -> UIAction {
    var attributes:UIMenuElement.Attributes=[]
    if !enabled { attributes.insert(.disabled) }
    if destructive { attributes.insert(.destructive) }
    return UIAction(title:title,image:symbol.flatMap{UIImage(systemName:$0)},attributes:attributes) { _ in
        Task { @MainActor in action() }
    }
}
@MainActor
func bellNativeShareAction(_ title:String,url:URL?,anchor:UIButton) -> UIAction {
    bellNativeMenuAction(title,"square.and.arrow.up",enabled:url != nil) { [weak anchor] in
        guard let url,let anchor,let window=anchor.window else { return }
        var responder:UIResponder?=anchor
        var presenter:UIViewController?
        while let candidate=responder {
            if let controller=candidate as? UIViewController { presenter=controller;break }
            responder=candidate.next
        }
        guard var presenter=presenter ?? window.rootViewController else { return }
        while let top=presenter.presentedViewController, !top.isBeingDismissed { presenter=top }
        let sheet=UIActivityViewController(activityItems:[url],applicationActivities:nil)
        sheet.popoverPresentationController?.sourceView=anchor
        sheet.popoverPresentationController?.sourceRect=anchor.bounds
        presenter.present(sheet,animated:true)
    }
}

@MainActor
struct BellNativeCatalogMenuButton: UIViewRepresentable {
    var circularGlass = false
    let makeMenu: (UIButton) -> UIMenu
    func makeUIView(context:Context) -> BellMenuDismissalButton {
        let button=BellMenuDismissalButton(frame:.zero)
        let image=UIImage(systemName:"ellipsis",withConfiguration:UIImage.SymbolConfiguration(pointSize:18,weight:.semibold))
        if circularGlass {
            var configuration=UIButton.Configuration.glass()
            configuration.image=image
            configuration.cornerStyle = .capsule
            configuration.contentInsets = .zero
            configuration.baseForegroundColor = .label
            button.configuration=configuration
        } else {
            button.setImage(image,for:.normal)
        }
        button.showsMenuAsPrimaryAction=true
        button.tintColor = .label
        button.accessibilityLabel=String(localized:"More",table:"BellCatalog")
        return button
    }
    func updateUIView(_ button:BellMenuDismissalButton,context:Context) {
        button.updateBellMenu(makeMenu(button))
    }
}

@MainActor
final class BellMenuDismissalButton: UIButton {
    private var menuVisible=false
    private var pendingMenu:UIMenu?
    private var afterDismiss:(@MainActor () -> Void)?
    func updateBellMenu(_ updated:UIMenu) {
        if menuVisible { pendingMenu=updated }
        else { menu=updated }
    }
    func afterMenuDismissal(_ action:@escaping @MainActor () -> Void) {
        if menuVisible { afterDismiss=action }
        else if window != nil { action() }
    }
    override func contextMenuInteraction(_ interaction:UIContextMenuInteraction,
                                         willDisplayMenuFor configuration:UIContextMenuConfiguration,
                                         animator:(any UIContextMenuInteractionAnimating)?) {
        super.contextMenuInteraction(interaction,willDisplayMenuFor:configuration,animator:animator)
        menuVisible=true
    }
    override func contextMenuInteraction(_ interaction:UIContextMenuInteraction,
                                         willEndFor configuration:UIContextMenuConfiguration,
                                         animator:(any UIContextMenuInteractionAnimating)?) {
        super.contextMenuInteraction(interaction,willEndFor:configuration,animator:animator)
        let finish={ [weak self] in
            guard let self else { return }
            self.menuVisible=false
            if let updated=self.pendingMenu { self.menu=updated;self.pendingMenu=nil }
            let action=self.afterDismiss;self.afterDismiss=nil
            if self.window != nil { action?() }
        }
        if let animator { animator.addCompletion(finish) }
        else { finish() }
    }
}
