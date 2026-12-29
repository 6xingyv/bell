// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage
import ImageIO
import PhotosUI
import UniformTypeIdentifiers

struct BellDetailView: View {
    let model: BellModel; let detail: DetailKey
    var ownsZoom=true
    var body:some View {
        BellRichDetail(model:model,detail:detail)
            .bellCatalogZoom(origin:ownsZoom ? detail.coverOrigin:nil)
    }
}

@MainActor
struct BellRichDetail: View {
    let model: BellModel
    let detail: DetailKey
    @State private var response: CatalogDetail?
    @State private var responseEpoch: Int?
    @State private var pageTint: CatalogRGB?
    @State private var failure: String?
    @State private var selectedArtist:DetailKey?
    @State private var selectedCredits:DetailKey?
    @State private var refreshing = true
    @State private var request = UUID()
    @Environment(\.dismiss) private var dismiss
    @State private var deleteTarget: BellConfirmationTarget?
    @State private var deleting = false
    @State var latestCoverOrigin=UUID()
    @State var addAlbumToPlaylist=false
    @State private var addMusicTarget: BellConfirmationTarget?
    @State var rename = false
    @State var proposedName = ""
    @State private var choosingCover=false
    @State var thumbnail: PhotosPickerItem?

    var body: some View {
        ZStack {
            Color.clear.allowsHitTesting(false).accessibilityHidden(true)
            if responseEpoch == model.accountEpoch, let response { contents(withLiveTracks(response)) }
            else if refreshing { EmptyView() }
            else if let failure { BellLoadError(detail: failure, retry: refresh) }
            else { ContentUnavailableView(label:{ Label {Text("No music",tableName:"BellCatalog")} icon:{Image(systemName:"music.note")} },description:{EmptyView()},actions:{EmptyView()}) }
        }
        .environment(\.bellOpenCatalogArtist,{ selectedArtist=$0 })
        .environment(\.bellOpenCatalogCredits,{ selectedCredits=$0 })
        .navigationDestination(item:$selectedCredits) { key in BellCatalogCreditRoute(model:model,key:key).bellShellRoute() }
        .navigationDestination(item:$selectedArtist) { artist in
            BellDetailView(model:model,detail:artist).bellShellRoute(title:artist.title)
        }
        .navigationTitle(response?.item.title ?? detail.title)
        .navigationBarTitleDisplayMode(.inline)
        .task(id:"\(model.accountEpoch)/\(detail.id)") {
            pageTint = nil
            response = nil
            responseEpoch = nil
            deleteTarget = nil
            addMusicTarget = nil
            await refresh()
        }
        .bellSheet(isPresented:$rename) {
            VStack(alignment:.leading,spacing:0) {
                Text("Edit playlist",tableName:"BellCatalog").font(.system(size:22,weight:.bold)).accessibilityAddTraits(.isHeader)
                TextField(String(localized:"Name",table:"BellCatalog"),text:$proposedName)
                    .textFieldStyle(.roundedBorder).padding(.top,20)
                Button {
                    guard responseEpoch==model.accountEpoch,let current=response,current.canEditPlaylist else{return}
                    let epoch=model.accountEpoch
                    let name=proposedName.trimmingCharacters(in:.whitespacesAndNewlines)
                    Task {
                        do {
                            try await model.renamePlaylist(current.item,to:name)
                            guard epoch==model.accountEpoch else{return}
                            rename=false;await refresh()
                        } catch is CancellationError {} catch {if epoch==model.accountEpoch {model.show(error)}}
                    }
                } label:{Text("Save",tableName:"BellCatalog").frame(maxWidth:.infinity,minHeight:44)}
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).padding(.top,20)
                    .disabled(proposedName.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
            }.padding(.horizontal,20).padding(.bottom,24).bellModal(.fitted)
        }
        .photosPicker(isPresented:$choosingCover,selection:$thumbnail,matching:.images,photoLibrary:.shared())
        .onChange(of: thumbnail) { _, value in
            guard let value, responseEpoch == model.accountEpoch, let guide = response else { return }
            let epoch = model.accountEpoch
            Task {
                defer { thumbnail = nil }
                do {
                    guard let data = try await value.loadTransferable(type: Data.self),
                          let jpeg = await BellPickedCover.encode(data) else { throw BellScreenError.badResponse }
                    guard epoch == model.accountEpoch else { return }
                    try await model.setPlaylistCover(guide.item, jpeg: jpeg)
                    await refresh()
                } catch is CancellationError {} catch { model.show(error) }
            }
        }
    }

    private func withLiveTracks(_ value:CatalogDetail) -> CatalogDetail {
        let tracks=value.tracks.filter { $0.offlineCatalog || !model.deletedCatalogTrackIDs.contains($0.id) }
        guard tracks.count != value.tracks.count else { return value }
        return CatalogDetail(item:value.item,overview:value.overview,overviewRuns:value.overviewRuns,
            year:value.year,genres:value.genres,tracks:tracks,albums:value.albums,credits:value.credits,
            canEditPlaylist:value.canEditPlaylist,playlistPublic:value.playlistPublic,
            canDeleteCollection:value.canDeleteCollection,artistTracksCapped:value.artistTracksCapped,
            artistTracksCached:value.artistTracksCached,artistPagingAvailable:value.artistPagingAvailable)
    }

    private func contents(_ value: CatalogDetail) -> some View {
        GeometryReader { rect in
            if value.item.kind == .artist {
                ScrollView {
                    LazyVStack(alignment:.leading,spacing:0) {
                        BellCatalogHero(model:model,value:value,width:rect.size.width,onTint:{ pageTint=$0 })
                        if let failure {
                            BellLoadError(detail:failure,retry:refresh).padding(.horizontal,20)
                        }
                        artistSections(value,wide:rect.size.width >= 600)
                    }
                }
                .ignoresSafeArea(.container,edges:.top)
                .background((pageTint ?? CatalogRGB(hex:0x303035)).color.ignoresSafeArea())
                .scrollEdgeEffectStyle(.soft,for:.top)
                .modifier(BellDetailPageScheme(dark:true)).refreshable { await refresh() }
            } else {
            List {
                Group {
                    BellCatalogHero(model:model,value:value,width:rect.size.width,onTint:{ tone in pageTint=tone })
                    if let failure {
                        VStack(alignment:.leading) {
                            Text(failure).font(.footnote).foregroundStyle(.secondary)
                            Button(String(localized:"Try Again",table:"BellCatalog")) { Task { await refresh() } }
                        }.padding(.horizontal,20)
                    }
                    switch value.item.kind {
                    case .album: albumSections(value)
                    case .playlist: playlistSections(value)
                    case .genre: genreSections(value)
                    case .track: songSections(value)
                    default: genericSections(value)
                    }
                    if value.item.kind == .track { creditLink(value).padding(.horizontal,20) }
                }.listRowInsets(EdgeInsets()).listRowSeparator(.hidden).listRowBackground(Color.clear)
            }.listStyle(.plain)
                .scrollContentBackground([.album,.playlist].contains(value.item.kind) ? .hidden : .automatic)
                .background {
                    if [.album,.playlist].contains(value.item.kind) {
                        let tone=pageTint ?? .neutral
                        LinearGradient(colors:[tone.color,tone.dark],startPoint:.top,endPoint:.bottom).ignoresSafeArea()
                    }
                }
                .modifier(BellDetailPageScheme(dark:[.album,.playlist].contains(value.item.kind)))
                .environment(\.defaultMinListRowHeight,0).refreshable { await refresh() }
            }
        }
        .bellSheet(isPresented:$addAlbumToPlaylist) {
            if responseEpoch == model.accountEpoch, let first=value.tracks.first {
                BellPlaylistChoicePage(model:model,item:first,ownerEpoch:model.accountEpoch,additional:Array(value.tracks.dropFirst()))
            }
        }
        .bellSheet(isPresented:$addMusicTarget.bellPresents(.init(epoch:model.accountEpoch,id:value.item.id))) {
            if let target=addMusicTarget, target.epoch == model.accountEpoch,
               responseEpoch == target.epoch,value.item.id == target.id,value.canEditPlaylist {
                BellPlaylistAddMusicPage(model:model,playlist:value.item,ownerEpoch:target.epoch) {
                    addMusicTarget=nil
                    await refresh()
                }
            }
        }
        .toolbar {
            if [.album,.artist,.playlist].contains(value.item.kind) {
                ToolbarItem(id: "bell.bar.share", placement: .topBarTrailing, showsByDefault: true) {
                    if let url=model.catalogShareURL(value.item) {
                        ShareLink(item:url) { Label(String(localized:"Share",table:"BellCatalog"),systemImage:"square.and.arrow.up") }.tint(.primary)
                    } else {
                        Button(String(localized:"Share",table:"BellCatalog"),systemImage:"square.and.arrow.up") {}.tint(.primary).disabled(true)
                    }
                }
            }
            ToolbarItem(id: "bell.bar.more", placement: .topBarTrailing, showsByDefault: true) {
                let source = BellConfirmationTarget(epoch: model.accountEpoch, id: value.item.id)
                Group {
                    if [.album,.playlist].contains(value.item.kind) {
                        BellNativeCatalogMenuButton { anchor in nativeCollectionMenu(value,source:source,anchor:anchor) }
                            .frame(width:44,height:44)
                    } else {
                        Menu {
                            if value.item.kind == .artist {
                                Button { model.createStation(value.item) } label: { Label { Text("Create station",tableName:"BellCatalog") } icon:{ Image(systemName:"dot.radiowaves.left.and.right") } }
                                    .disabled(!value.item.allowsServerActions)
                                Button { model.hideRecommendation(value.item) } label: { Label { Text("Show fewer recommendations",tableName:"BellCatalog") } icon:{Image(systemName:"hand.thumbsdown")} }
                                    .disabled(!value.item.allowsServerActions)
                            } else if value.item.kind == .track && value.item.allowsServerActions {
                                Button(model.isPinned(value.item) ? String(localized:"Unpin",table:"BellCatalog") : String(localized:"Pin song",table:"BellCatalog"),systemImage:"pin") {
                                    model.togglePin(value.item)
                                }
                                if value.item.bellCanDeleteTrack && !model.deletedCatalogTrackIDs.contains(value.item.id) {
                                    Divider()
                                    Button(String(localized:"Delete from library",table:"BellCatalog"),systemImage:"trash",role:.destructive) { deleteTarget=source }.disabled(deleting)
                                }
                            }
                        } label: { Label(String(localized:"More",table:"BellCatalog"),systemImage:"ellipsis").foregroundStyle(.primary) }
                    }
                }
                .alert(Text("Delete “\(value.item.title)”?",tableName:"BellCatalog"), isPresented:$deleteTarget.bellPresents(source),presenting:deleteTarget) { selected in
                    Button(String(localized:"Delete from library",table:"BellCatalog"),role:.destructive) {
                        guard selected == source else { return }
                        Task {
                            guard !deleting, selected.epoch == model.accountEpoch, responseEpoch == selected.epoch,
                                  let current = response, current.item.id == selected.id, current.item.kind == value.item.kind, !current.item.offlineCatalog,
                                  (current.item.kind == .track ? current.item.bellCanDeleteTrack && !model.deletedCatalogTrackIDs.contains(current.item.id) : current.canDeleteCollection) else { return }
                            deleting = true
                            defer { deleting = false }
                            do {
                                if current.item.kind == .track { try await model.deleteTrack(current.item) }
                                else { try await model.deleteCollection(current.item) }
                                if selected.epoch == model.accountEpoch, detail.id == selected.id { dismiss() }
                            } catch is CancellationError {} catch { if selected.epoch == model.accountEpoch { model.show(error) } }
                        }
                    }
                    Button(String(localized:"Cancel",table:"BellCatalog"),role:.cancel) {}
                } message: { _ in
                    Text(value.item.kind != .playlist
                        ? "The server will delete this item and may also delete its media file. This action can’t be undone."
                        : "This playlist will be deleted from the server. The song files will remain.",tableName:"BellCatalog")
                }
            }
        }
    }

    @ViewBuilder private func genericSections(_ value: CatalogDetail) -> some View {
        if !value.tracks.isEmpty { detailHeading(Text("Songs",tableName:"BellCatalog")); songRows(full:value.tracks,numbered:false) }
        if !value.albums.isEmpty { BellBrowseRail(model:model,title:Text("Albums",tableName:"BellCatalog"),items:value.albums) }
        overview(value)
    }
    @ViewBuilder private func overview(_ value: CatalogDetail) -> some View {
        if let about = value.overview, !about.isEmpty {
            DisclosureGroup(String(localized:"About",table:"BellCatalog")) { Text(verbatim:about).frame(maxWidth:.infinity,alignment:.leading).padding(.top,8) }
                .padding(.horizontal,20)
        }
    }
    private func nativeCollectionMenu(_ value:CatalogDetail,source:BellConfirmationTarget,anchor:UIButton) -> UIMenu {
        let item=value.item, tracks=value.tracks
        func current() -> Bool {
            source.epoch == model.accountEpoch && responseEpoch == source.epoch && response?.item.id == source.id
        }
        func title(_ key:String.LocalizationValue) -> String { String(localized:key,table:"BellCatalog") }
        let busy=model.downloadProgress[item.id] != nil
        let saved=model.downloadedCollectionIDs.contains(item.id)
        let favorite=model.favorite(item)
        let server=item.allowsServerActions && !item.offlineCatalog
        var children:[UIMenuElement]=[
            bellNativeMenuAction(title(saved ? "Downloaded":busy ? "Downloading":"Download"),saved ? "checkmark":"arrow.down.circle.fill",
                enabled:server && model.canDownload && !tracks.isEmpty && !busy && !saved) {
                    if current() { model.downloadWholeCollection(item) }
                },
            bellNativeMenuAction(title(favorite ? "Remove from favorites":"Favorites"),favorite ? "star.fill":"star",enabled:server) {
                if current() { Task { await model.toggleFavorite(item) } }
            },
            bellNativeShareAction(title("Share"),url:model.catalogShareURL(item),anchor:anchor)
        ]
        children.append(bellNativeMenuAction(title(model.isPinned(item) ? "Unpin":item.kind == .playlist ? "Pin playlist":"Pin album"),"pin",enabled:server) {
            if current() { model.togglePin(item) }
        })
        if value.canEditPlaylist {
            children += [
                bellNativeMenuAction(title("Edit playlist"),"pencil",enabled:server) {
                    if current() { proposedName=item.title;rename=true }
                },
                bellNativeMenuAction(title("Choose playlist cover"),"photo",enabled:server) {
                    if current() { choosingCover=true }
                },
                bellNativeMenuAction(title("Add music"),"plus",enabled:server) {
                    if current() { addMusicTarget=source }
                }
            ]
        }
        children.append(bellNativeMenuAction(title("Add to Playlist"),"music.note.list",enabled:server && !tracks.isEmpty && tracks.allSatisfy(\.allowsServerActions)) {
            if current() { addAlbumToPlaylist=true }
        })
        children.append(UIMenu(title:"",options:.displayInline,children:[
            bellNativeMenuAction(title("Show fewer recommendations"),"hand.thumbsdown",enabled:server) {
                if current() { model.hideRecommendation(item) }
            }
        ]))
        var tail:[UIMenuElement]=[]
        if saved {
            tail.append(bellNativeMenuAction(title("Remove download"),"xmark.circle",enabled:!busy && !tracks.contains(where:{model.downloadProgress[$0.id] != nil})) {
                guard current() else { return }
                Task { @MainActor in
                    guard current() else { return }
                    do { try await model.removeCollectionDownload(item) }
                    catch is CancellationError {} catch { if current() { model.show(error) } }
                }
            })
        }
        if item.kind == .album || value.canDeleteCollection {
            tail.append(bellNativeMenuAction(title("Delete from library"),"trash",enabled:value.canDeleteCollection && !deleting && server,destructive:true) {
                if current() { deleteTarget=source }
            })
        }
        if !tail.isEmpty { children.append(UIMenu(title:"",options:.displayInline,children:tail)) }
        return bellNativeQuickMenu(children)
    }

    func unavailable(_ title: LocalizedStringKey) -> some View {
        ContentUnavailableView(label:{ Label {Text(title,tableName:"BellCatalog")} icon:{Image(systemName:"music.note")} },description:{EmptyView()},actions:{EmptyView()})
    }
    func detailHeading(_ title: Text) -> some View {
        title.font(.title2.bold()).accessibilityAddTraits(.isHeader).padding(.horizontal,20)
    }
    func summary(_ songs: [Item]) -> some View {
        let seconds = songs.compactMap(\.duration).filter { $0.isFinite && $0 > 0 }
        let tracks=String(localized:"\(Int64(songs.count)) tracks",table:"BellCatalog")
        let totalMinutes=(seconds.reduce(0,+)/60).rounded(.towardZero)
        let summary:String
        if seconds.count == songs.count, totalMinutes.isFinite, let count=Int64(exactly:totalMinutes) {
            let minutes=String(localized:"\(count) minutes",table:"BellCatalog")
            summary=String(localized:"\(tracks) · \(minutes)",table:"BellCatalog")
        } else {
            summary=tracks
        }
        return Text(verbatim:summary).font(.footnote).foregroundStyle(.secondary).padding(.horizontal,20)
    }
    func songRows(full: [Item], numbered: Bool, indices: [Int]? = nil, albumArtists:[String]? = nil) -> some View {
        let positions = indices ?? Array(full.indices)
        return ForEach(Array(positions.enumerated()),id:\.offset) { row, index in
                let song = full[index]
                // The touch target spans the row; the divider keeps its own original inset.
                BellItemRow(model:model,item:song,items:full,number:numbered ? (song.trackNumber ?? row+1) : nil,
                            rowSubtitle:albumArtists.map { album in bellTrackArtist(song,album:album) },rowInsets:20,rowMinHeight:numbered ? 52 : 56,selectedIndex:index,showsLyricShare:detail.kind == .album || detail.kind == .playlist,albumInk:detail.kind == .album || detail.kind == .playlist,albumSwipeActions:detail.kind == .album || detail.kind == .playlist,onDeleted:{ await refresh() })
                    .overlay(alignment:.bottom) {
                        let darkInk = detail.kind == .album || detail.kind == .playlist
                        Rectangle().fill(darkInk ? Color.white.opacity(0.13) : Color.primary.opacity(0.12))
                            .frame(height:0.5).padding(.leading,row == positions.count-1 ? 20 : numbered ? 51 : 80)
                            .padding(.trailing,20).accessibilityHidden(true).allowsHitTesting(false)
                    }
        }
    }
    private func creditLink(_ value: CatalogDetail) -> some View {
        NavigationLink(value: BellCatalogLeaf.credits(value)) { Label(String(localized:"View credits",table:"BellCatalog"),systemImage:"person.2") }
    }

    func refresh() async {
        let generation = UUID(), epoch = model.accountEpoch; request = generation
        refreshing = true; failure = nil
        defer { if request == generation { refreshing = false } }
        do {
            let detail = try await model.catalogDetail(self.detail.id,offline:self.detail.offline)
            if !Task.isCancelled && request == generation && epoch == model.accountEpoch {
                response = detail; responseEpoch = epoch
            }
        } catch is CancellationError {} catch {
            if !Task.isCancelled && request == generation { failure = model.message(error) }
        }
    }
}

@MainActor
enum BellPickedCover {
    static func encode(_ source: Data) async -> Data? {
        // ImageIO decodes a bounded thumbnail away from the Swift UI thread.
        let texture = await Task.detached(priority: .utility) { makeThumbnail(source) }.value
        guard let texture else { return nil }
        let image = UIImage(cgImage: texture.image)
        let config = UIGraphicsImageRendererFormat()
        config.scale = 1
        config.opaque = true
        return UIGraphicsImageRenderer(size: image.size, format: config).jpegData(withCompressionQuality: 0.88) { context in
            UIColor.white.setFill()
            context.cgContext.fill(CGRect(origin: .zero, size: image.size))
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
    }
    private struct Thumbnail: @unchecked Sendable { let image: CGImage }
    nonisolated private static func makeThumbnail(_ source: Data) -> Thumbnail? {
        guard let reference = CGImageSourceCreateWithData(source as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let image = CGImageSourceCreateThumbnailAtIndex(reference, 0,
                [kCGImageSourceCreateThumbnailFromImageAlways: true,
                 kCGImageSourceCreateThumbnailWithTransform: true,
                 kCGImageSourceThumbnailMaxPixelSize: 600,
                 kCGImageSourceShouldCacheImmediately: true] as CFDictionary) else { return nil }
        return Thumbnail(image: image)
    }
}

private struct BellDetailPageScheme: ViewModifier {
    let dark: Bool
    @ViewBuilder func body(content:Content) -> some View {
        if dark { content.environment(\.colorScheme,.dark).toolbarColorScheme(.dark,for:.navigationBar) }
        else { content }
    }
}

func bellReleaseText(_ date:String?,year:Int?) -> String? {
    if let date {
        let parts=date.prefix(10).split(separator:"-").compactMap { Int($0) }
        var cal=Calendar(identifier:.gregorian);cal.timeZone=TimeZone(secondsFromGMT:0)!
        if parts.count == 3,let d=cal.date(from:DateComponents(year:parts[0],month:parts[1],day:parts[2])) {
            let fmt=DateFormatter();fmt.locale = .autoupdatingCurrent;fmt.timeZone=cal.timeZone;fmt.dateStyle = .long;fmt.timeStyle = .none;return fmt.string(from:d)
        }
    }
    return year.map(String.init)
}

private func bellTrackArtist(_ item:Item,album:[String])->String {
    let track=item.artistLinks.map(\.title)
    let names=track.isEmpty ? item.subtitle.components(separatedBy:" / ").filter { !$0.isEmpty } : track
    func normalize(_ list:[String])->Set<String> { Set(list.map { $0.split(whereSeparator:{$0.isWhitespace}).joined(separator:" ").lowercased() }) }
    guard !names.isEmpty,normalize(names) != normalize(album) else { return "" }
    return names.count > 1 ? names.dropLast().joined(separator:", ") + " & " + names.last! : names[0]
}

private enum BellOpenCatalogArtistKey:EnvironmentKey { static let defaultValue:(@MainActor (DetailKey)->Void)?=nil }
extension EnvironmentValues {
    var bellOpenCatalogArtist:(@MainActor (DetailKey)->Void)? {
        get { self[BellOpenCatalogArtistKey.self] } set { self[BellOpenCatalogArtistKey.self]=newValue }
    }
}

extension BellModel {
    func catalogShareURL(_ item:Item)->URL? {
        guard item.allowsServerActions,case .signedIn(let a)=phase,["jellyfin","emby"].contains(a.service.lowercased()),
              var c=URLComponents(string:a.address),["http","https"].contains(c.scheme?.lowercased() ?? ""),
              c.host != nil,c.user == nil,c.password == nil else { return nil }
        c.query=nil;c.fragment=nil
        let base=c.path.trimmingCharacters(in:CharacterSet(charactersIn:"/"))
        c.path=base.isEmpty ? "/web/" : "/"+base+"/web/"
        let safe=CharacterSet.alphanumerics.union(CharacterSet(charactersIn:"-._~"))
        guard let id=item.id.addingPercentEncoding(withAllowedCharacters:safe) else {return nil}
        c.percentEncodedFragment="/details?id="+id
        return c.url
    }
}

private struct BellCatalogCreditsNavigationKey: EnvironmentKey {
    static let defaultValue: (@MainActor (DetailKey) -> Void)? = nil
}
extension EnvironmentValues {
    var bellOpenCatalogCredits: (@MainActor (DetailKey) -> Void)? {
        get { self[BellCatalogCreditsNavigationKey.self] }
        set { self[BellCatalogCreditsNavigationKey.self]=newValue }
    }
}
