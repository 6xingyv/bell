// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

@MainActor
struct BellCatalogCredits: View {
    let model: BellModel
    let value: CatalogDetail
    var loading = false
    @Environment(\.bellOpenLyrics) private var openLyrics
    @Environment(\.locale) private var locale
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss
    @State private var destination: DetailKey?
    private var current: Bool { model.displayItem?.id == value.item.id }
    private var playing: Bool { current && model.displayPlayback.status == .playing }
    private var busy: Bool { current && [.loading,.pausing].contains(model.displayPlayback.status) }
    private var secondary:Color {.primary.opacity(0.45)}
    private var separator:Color {scheme == .dark ? .white.opacity(43.0/255.0):Color(red:230.0/255.0,green:230.0/255.0,blue:230.0/255.0)}
    private var groups:[CatalogDetail.Credits] {value.credits.filter {!$0.people.isEmpty}}

    private var metadata: String {
        let names = [value.item.subtitle,value.item.album ?? ""].filter { !$0.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty }.joined(separator:" · ")
        var release=value.year.map(String.init) ?? ""
        if let raw=value.item.releaseDate {
            let parts=raw.prefix(10).split(separator:"-").compactMap { Int($0) }
            var cal=Calendar(identifier:.gregorian); cal.timeZone=TimeZone(secondsFromGMT:0)!
            if parts.count == 3, let day=cal.date(from:DateComponents(year:parts[0],month:parts[1],day:parts[2])) {
                let formatter=DateFormatter();formatter.locale=locale;formatter.timeZone=cal.timeZone
                formatter.dateStyle = .long;formatter.timeStyle = .none;release=formatter.string(from:day)
            }
        }
        return names + (release.isEmpty ? "" : (names.isEmpty ? "" : " ·\n") + release)
    }
    private func heading(_ group: CatalogDetail.Credits) -> String {
        let text:String
        if !group.title.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty {text=group.title}
        else {
            text = switch group.kind {
            case "performer": String(localized:"Performers",table:"BellCatalog",locale:locale)
            case "composer-and-lyrics": String(localized:"Writers & composers",table:"BellCatalog",locale:locale)
            case "production-and-engineering": String(localized:"Production & engineering",table:"BellCatalog",locale:locale)
            default: String(localized:"Contributor",table:"BellCatalog",locale:locale)
            }
        }
        return text.uppercased(with:locale)
    }
    var body: some View {
        // The shared CreditsScreen uses a grouped form page, not a plain
        // song list. One lazy item per group; only rows inside that group's
        // continuous 26pt surface have separators.
        ScrollView {
            LazyVStack(alignment:.leading,spacing:0) {
                header
                if value.item.kind == .track && model.supportsLyrics {lyricsEntrance}
                if groups.isEmpty {
                    Group {
                        if loading {Text("Loading credits…",tableName:"BellCatalog")}
                        else {Text("The server didn’t provide additional credits.",tableName:"BellCatalog")}
                    }.font(.system(size:14)).foregroundStyle(secondary).lineLimit(3)
                        .padding(.horizontal,14).padding(.vertical,28)
                }
                ForEach(groups) { group in
                    VStack(alignment:.leading,spacing:0) {
                        Text(verbatim:heading(group)).font(.system(size:13,weight:.semibold))
                            .foregroundStyle(secondary).padding(.leading,14).padding(.top,28).padding(.bottom,12)
                            .accessibilityAddTraits(.isHeader)
                        grouped {
                            ForEach(Array(group.people.enumerated()),id:\.element.id) { index,person in
                                personRow(person,separator:index > 0)
                            }
                        }
                    }
                }
            }.padding(.horizontal,16)
        }
        .background(Color(uiColor:.systemGroupedBackground).ignoresSafeArea())
        .navigationTitle(value.item.title).navigationBarTitleDisplayMode(.inline)
        .bellShellRoute(title:value.item.title)
        .toolbar {
            if value.item.kind == .track {
                ToolbarItem(id:"bell.bar.more",placement:.topBarTrailing,showsByDefault:true) {
                    // Same native catalog song menu/quick actions, minus the
                    // recursive Credits action. Shared CreditsScreen also
                    // supplies no Share Lyrics callback here.
                    BellItemRow(model:model,item:value.item,items:[value.item],onDeleted:{dismiss()},creditsToolbar:true)
                        .environment(\.bellOpenCatalogArtist,{destination=$0})
                        .foregroundStyle(.primary).tint(.primary)
                }
            }
        }
        .navigationDestination(item:$destination) { key in
            BellDetailView(model:model,detail:key).bellShellRoute(title:key.title)
        }
        .onChange(of:model.accountEpoch) { _,_ in destination=nil }
    }

    private var header:some View {
        VStack(spacing:0) {
            BellArtwork(model:model,item:value.item,size:184,radius:7).padding(.bottom,18)
            Text(verbatim:value.item.title).font(.system(size:20,weight:.bold)).multilineTextAlignment(.center).lineLimit(3)
            Text(verbatim:metadata).font(.system(size:13,weight:.medium)).foregroundStyle(secondary)
                .multilineTextAlignment(.center).lineLimit(4).frame(maxWidth:.infinity).padding(.top,3)
            if value.item.kind == .track {
                Button {
                    if current {model.toggle()}
                    else {model.play([value.item],starting:value.item)}
                } label: {
                    HStack(spacing:8) {
                        Image(systemName:playing ? "pause.fill":"play.fill").font(.system(size:22)).frame(width:22,height:22)
                        Group {
                            if playing {Text("Pause",tableName:"BellCatalog")}
                            else {Text("Play",tableName:"BellCatalog")}
                        }.font(.system(size:20,weight:.semibold))
                    }.frame(width:184,height:48).foregroundStyle(.tint)
                        .background(.primary.opacity(0.055),in:Capsule()).contentShape(Capsule())
                }.buttonStyle(.plain).padding(.top,16).disabled(busy || !model.canQueue(value.item))
            }
        }.frame(maxWidth:.infinity).padding(.top,18).padding(.bottom,32)
    }
    private func grouped<Content:View>(@ViewBuilder content:()->Content)->some View {
        VStack(alignment:.leading,spacing:0,content:content)
            .frame(maxWidth:.infinity,alignment:.leading)
            .background(Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:26,style:.continuous))
            .clipShape(RoundedRectangle(cornerRadius:26,style:.continuous))
    }
    private var lyricsEntrance:some View {
        grouped {
            Button {
                guard let openLyrics,model.canQueue(value.item) else{return}
                if !current {model.play([value.item],starting:value.item,selectedIndex:0)}
                openLyrics()
            } label: {
                HStack(spacing:8) {
                    Image(systemName:"quote.bubble").font(.system(size:20)).foregroundStyle(.tint)
                        .frame(width:30,height:30)
                        .overlay {RoundedRectangle(cornerRadius:7,style:.continuous).strokeBorder(.primary.opacity(0.16),lineWidth:0.5)}
                    Text("View lyrics",tableName:"BellCatalog").font(.body).foregroundStyle(.primary).lineLimit(1)
                    Spacer(minLength:0)
                    BellSettingsDisclosure()
                }.frame(maxWidth:.infinity,minHeight:52,alignment:.leading)
                    .padding(.horizontal,20).contentShape(Rectangle())
            }.buttonStyle(.plain).disabled(openLyrics == nil || !model.canQueue(value.item))
        }
    }
    private func personRow(_ person:CatalogDetail.Person,separator showSeparator:Bool)->some View {
        let roles=person.roles.filter {!$0.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty}.joined(separator:", ")
        return HStack(alignment:.center,spacing:8) {
            BellCreditAvatar(model:model,person:person,offline:value.item.offlineCatalog)
            VStack(alignment:.leading,spacing:0) {
                Text(verbatim:person.name).font(.body).foregroundStyle(.primary).lineLimit(1)
                if !roles.isEmpty {Text(verbatim:roles).font(.subheadline).foregroundStyle(.secondary)}
            }.padding(.vertical,roles.isEmpty ? 0:12).frame(maxWidth:.infinity,alignment:.leading)
        }.frame(maxWidth:.infinity,minHeight:roles.isEmpty ? 52:68,alignment:.leading)
            .padding(.horizontal,20)
            .overlay(alignment:.top) {
                if showSeparator {
                    Rectangle().fill(separator).frame(height:1).padding(.leading,56).padding(.trailing,20)
                        .allowsHitTesting(false).accessibilityHidden(true)
                }
            }.accessibilityElement(children:.combine)
    }
}

/// Keep the actual contributor thumbnail in the existing owner-scoped image
/// cache. A missing/unknown server identity shows the shared microphone glyph;
/// never load an arbitrary artwork URL or create an artist navigation target.
@MainActor private struct BellCreditAvatar:View {
    let model:BellModel
    let person:CatalogDetail.Person
    let offline:Bool
    @State private var image:UIImage?
    @State private var imageKey:Key?
    private struct Key:Equatable {
        let epoch:Int,id:String?,artwork:String?,offline:Bool,pixels:Int
    }
    var body:some View {
        let key=Key(epoch:model.accountEpoch,id:person.personID,artwork:person.artworkKey,offline:offline,pixels:96)
        return ZStack {
            Circle().fill(.primary.opacity(0.06))
            Image(systemName:"music.microphone").font(.system(size:16)).foregroundStyle(.primary.opacity(0.45))
            if imageKey == key,let image {Image(uiImage:image).resizable().scaledToFill()}
        }.frame(width:28,height:28).clipShape(Circle()).accessibilityHidden(true)
            .task(id:key) {
                guard let id=key.id,!id.isEmpty,let artwork=key.artwork else{return}
                let personItem=Item(id:id,kind:.artist,title:person.name,subtitle:"",album:nil,duration:nil,artworkKey:artwork,favorite:false).forCatalog(offline:key.offline)
                let loaded=await model.image(for:personItem,pixels:key.pixels)
                guard !Task.isCancelled,key.epoch==model.accountEpoch else{return}
                image=loaded;imageKey=key
            }
    }
}

@MainActor struct BellCatalogCreditRoute:View {
    let model:BellModel;let key:DetailKey
    @State private var value:CatalogDetail?
    @State private var error:String?
    @State private var epoch:Int?
    @State private var retry=0
    private var loadingSnapshot:CatalogDetail? {
        guard epoch==model.accountEpoch else{return nil}
        var candidates:[Item]=[model.displayItem,model.presentedItem].compactMap {$0}
        candidates.append(contentsOf:model.queue.entries.map(\.item))
        candidates.append(contentsOf:model.pins)
        candidates.append(contentsOf:model.offlineLibrary?.songs ?? [])
        guard let item=candidates.first(where:{$0.id==key.id}) else{return nil}
        return CatalogDetail(item:item.forCatalog(offline:key.offline),overview:nil,year:nil,genres:[],tracks:[],albums:[],credits:[],
                             canEditPlaylist:false,playlistPublic:false,canDeleteCollection:false,artistTracksCapped:false,artistTracksCached:false,artistPagingAvailable:false)
    }
    var body:some View {
        ZStack {
            Color(uiColor:.systemGroupedBackground).ignoresSafeArea().accessibilityHidden(true)
            if let value,epoch==model.accountEpoch {BellCatalogCredits(model:model,value:value)}
            else if let error,epoch==model.accountEpoch {
                BellLoadError(detail:error){retry &+= 1}
                    .navigationTitle(key.title).navigationBarTitleDisplayMode(.inline).bellShellRoute(title:key.title)
            } else if let snapshot=loadingSnapshot {
                BellCatalogCredits(model:model,value:snapshot,loading:true)
            } else {
                ScrollView {
                    Text("Loading credits…",tableName:"BellCatalog").font(.system(size:14)).foregroundStyle(.primary.opacity(0.45))
                        .frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,30).padding(.vertical,28)
                }.navigationTitle(key.title).navigationBarTitleDisplayMode(.inline).bellShellRoute(title:key.title)
            }
        }.task(id:"\(model.accountEpoch)/\(key.id)/\(key.offline)/\(retry)") {
            let current=model.accountEpoch;value=nil;error=nil;epoch=current
            do {let response=try await model.catalogDetail(key.id,offline:key.offline)
                if current==model.accountEpoch && !Task.isCancelled {value=response}
            } catch is CancellationError {} catch let failure {if current==model.accountEpoch && !Task.isCancelled {error=model.message(failure)}}
        }
    }
}
