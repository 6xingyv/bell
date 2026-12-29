// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

struct BellCatalogHero: View {
    let model: BellModel; let value: CatalogDetail; let width: CGFloat
    var isMix = false
    var isFavoriteSongs = false
    var onTint: (CatalogRGB) -> Void = { _ in }
    @Environment(\.dynamicTypeSize) private var type
    @State private var logo: UIImage?
    @State private var info = false
    @State private var removingDownload = false
    @State private var chooseArtist=false
    @Environment(\.bellOpenCatalogArtist) private var openArtist
    @State private var artistRequest = 0
    @State private var preparingArtist = false
    private var wide: Bool { width >= 600 && !type.isAccessibilitySize }
    @State private var readingOverview = false
    @ScaledMetric(relativeTo: .title2) private var titleSize: CGFloat = 22
    private func controls(_ tint: Color) -> some View {
        HStack(spacing:14) {
            Button {
                let songs=value.tracks.shuffled()
                if let first=songs.first { model.play(songs,starting:first,selectedIndex:0) }
            } label: {
                Image(systemName:"shuffle").font(.system(size:25,weight:.semibold)).frame(width:48,height:48)
                    .background { Circle().fill(.white.opacity(0.12)).bellVibrantForegroundIf([.album,.playlist].contains(value.item.kind) || isMix) }
            }.accessibilityLabel(String(localized:"Shuffle",table:"BellCatalog")).disabled(value.tracks.count < 2)
            Button {
                if let first=value.tracks.first { model.play(value.tracks,starting:first,selectedIndex:0) }
            } label: {
                Label(String(localized:"Play",table:"BellCatalog"),systemImage:"play").font(.system(size:18,weight:.bold))
                    .foregroundStyle(tint).frame(width:160,height:48).background(.white,in:Capsule())
            }.disabled(value.tracks.isEmpty)
            let saved = model.downloadedCollectionIDs.contains(value.item.id)
            let active = model.downloadProgress[value.item.id] != nil
            if !isMix && !isFavoriteSongs && [.album,.playlist].contains(value.item.kind) &&
                (saved || active || (value.item.allowsServerActions && !value.item.offlineCatalog && model.canDownload)) {
                Button {
                    if active { model.cancelDownload(value.item) }
                    else if saved {
                        guard !removingDownload else { return }
                        let owner = model.accountEpoch
                        removingDownload = true
                        Task { @MainActor in
                            defer { removingDownload = false }
                            guard owner == model.accountEpoch, model.downloadedCollectionIDs.contains(value.item.id) else { return }
                            do { try await model.removeCollectionDownload(value.item) }
                            catch is CancellationError {} catch { if owner == model.accountEpoch { model.show(error) } }
                        }
                    } else if model.canDownload { model.downloadWholeCollection(value.item) }
                } label: {
                    ZStack {
                        Circle().fill(.white.opacity(0.12)).bellVibrantForegroundIf([.album,.playlist].contains(value.item.kind) || isMix)
                        if let progress=model.downloadProgress[value.item.id] {
                            BellDownloadRing(progress:progress,color:.white,side:26)
                            Image(systemName:"stop.fill").font(.system(size:10,weight:.regular))
                        } else { Image(systemName:model.downloadedCollectionIDs.contains(value.item.id) ? "checkmark" : "arrow.down").font(.system(size:22,weight:.semibold)) }
                    }.frame(width:48,height:48)
                }
                .disabled(removingDownload || (saved && value.tracks.contains { model.downloadProgress[$0.id] != nil }))
                .accessibilityLabel(active ? Text("Cancel Download",tableName:"BellCatalog") : saved ? Text("Remove download",tableName:"BellCatalog") : Text("Download Collection",tableName:"BellCatalog"))
            }
        }.buttonStyle(.plain).foregroundStyle(.white)
    }
    private var albumByline:String {
        guard !isMix, value.item.kind == .album else {return value.item.subtitle}
        let names=value.item.artistLinks.map(\.title).filter{ !$0.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty }
        guard let last=names.last else{return value.item.subtitle}
        return names.count==1 ? last : names.dropLast().joined(separator:", ")+" & "+last
    }
    private func identity(_ leading: Bool) -> some View {
        VStack(alignment:leading ? .leading : .center,spacing:0) {
            Text(verbatim:isMix ? String(localized:"\(value.item.title) Mix",table:"BellCatalog") : value.item.title).font(.system(size:leading ? titleSize * 28 / 22 : titleSize,weight:.bold)).multilineTextAlignment(leading ? .leading : .center)
                .accessibilityAddTraits(.isHeader)
            if !albumByline.isEmpty {
                let links = value.item.artistLinks
                let byline = Text(verbatim:albumByline)
                    .font(.system(size:20))
                    .multilineTextAlignment(leading ? .leading : .center)
                    .lineLimit(2)
                    .fixedSize(horizontal:false,vertical:true)
                Group {
                    if links.count == 1, let artist=links.first, !artist.id.isEmpty {
                        Button { openArtist?(artist) } label: { byline }
                    } else if links.count > 1 {
                        Button { chooseArtist=true } label: { byline }
                            .popover(isPresented:$chooseArtist) {
                                VStack(alignment:.leading,spacing:0) {
                                    ForEach(links,id:\.self) { artist in
                                        Button {
                                            guard !artist.id.isEmpty else { return }
                                            chooseArtist=false
                                            openArtist?(artist)
                                        } label: {
                                            HStack(spacing:12) {
                                                if !artist.id.isEmpty {
                                                    BellArtwork(model:model,item:artistRecord(artist),size:32,round:true)
                                                } else { Image(systemName:"music.microphone").frame(width:32,height:32) }
                                                Text(verbatim:artist.title).multilineTextAlignment(.leading).lineLimit(2)
                                            }.frame(minHeight:44,alignment:.leading)
                                                .padding(.horizontal,16).contentShape(Rectangle())
                                        }.buttonStyle(.plain).disabled(artist.id.isEmpty)
                                    }
                                }.padding(.vertical,4).presentationCompactAdaptation(.popover)
                            }
                    } else { byline }
                }.buttonStyle(.plain).padding(.top,leading ? 6:5)
            }
            let classification = Array(value.genres.prefix(1)) + (value.year.map { [String($0)] } ?? [])
            if !classification.isEmpty { Text(verbatim:classification.joined(separator:" · ")).font(.system(size:leading ? 14 : 12, weight:.medium)).foregroundStyle(.white.opacity(0.65)).bellVibrantForegroundIf([.album,.playlist].contains(value.item.kind) || isMix).padding(.top,7) }
        }
    }
    @ViewBuilder private var overview: some View {
        if let text=value.overview, !text.isEmpty {
            BellCatalogOverviewPreview(text:text) { readingOverview=true }
        }
    }
    private func albumHeader(_ image: UIImage?, base: CatalogRGB, side: CGFloat, kind: Item.Kind) -> some View {
        let playlist = kind == .playlist
        return Group {
            if wide {
                HStack(alignment: playlist ? .top : .center, spacing: 28) {
                    squareCover(image, side: side)
                    VStack(alignment: .leading, spacing: 12) {
                        Spacer(minLength: 0)
                        identity(true)
                        Spacer(minLength: 0)
                        controls(base.color)
                        overview
                    }.frame(minHeight: side)
                }
            } else {
                VStack(spacing: 0) {
                    squareCover(image, side: side).padding(.bottom, 24)
                    identity(false).padding(.bottom, 16)
                    controls(base.color)
                    if playlist {
                        if value.overview?.isEmpty == false {
                            overview.padding(.top, 20).padding(.bottom, 20)
                        } else {
                            Spacer(minLength: 4).frame(height: 4)
                        }
                    } else {
                        overview.padding(.top, 20)
                    }
                }
            }
        }
        .padding(.horizontal, 20).padding(.top, 16)
        .padding(.bottom, !playlist || wide || value.overview?.isEmpty != false ? 20 : 0)
        .frame(maxWidth: .infinity)
        .foregroundStyle(.white)
        .background {
            if !isMix && ![.album, .artist, .playlist].contains(kind) {
                LinearGradient(colors: [base.color, base.dark], startPoint: .top, endPoint: .bottom)
            }
        }
        .onChange(of: base, initial: true) { _, tone in onTint(tone) }
    }

    var body: some View {
        let kind:Item.Kind = isMix ? .album : value.item.kind
        if kind == .album || kind == .playlist || kind == .genre || kind == .track {
            let side = max(1,min(258,wide ? (width-68)*0.46 : width-40))
            Group {
                if isFavoriteSongs {
                    // Synthetic local page: no HTTP request for a pseudo-ID.
                    albumHeader(nil, base: .neutral, side: side, kind: kind)
                } else {
                    CatalogImageSurface(model:model,item:value.item,points:side,mode:.portrait) { image,paint in
                        albumHeader(image, base: paint.base, side: side, kind: kind)
                    }
                }
            }.bellSheet(isPresented:$readingOverview) {
                let background = Color(uiColor:.secondarySystemGroupedBackground)
                BellCatalogSheetPage(title:value.item.title,background:background,dismiss:{readingOverview=false}) {
                    Text(renderedOverview).font(.system(size:17)).tracking(-0.25).lineSpacing(4)
                        .frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,20)
                        .padding(.top,20).padding(.bottom,24)
                }.bellModal(.large,background:background,underlapsHandle:true)
            }
        } else if kind == .artist {
            let height: CGFloat = wide ? width * 9 / 16 : width * 4 / 3
            CatalogImageSurface(model:model,item:value.item,points:width,mode:.artistHero) { image,paint in
                    VStack(spacing:12) {
                        Group {
                            if let logo { Image(uiImage:logo).resizable().scaledToFit().frame(height:76).accessibilityLabel(value.item.title) }
                            else { Text(verbatim:value.item.title).font(.system(size:34,weight:.bold)).multilineTextAlignment(.center).lineLimit(2) }
                        }.frame(maxWidth:min(360,width*0.9)).accessibilityAddTraits(.isHeader)
                        HStack(spacing:24) {
                            Group {
                                Button { info = true } label:{ artistAction("info",size:21) }.accessibilityLabel(String(localized:"Artist Information",table:"BellCatalog"))
                            }
                            Button {
                                if value.artistPagingAvailable && (value.artistTracksCapped || value.artistTracksCached) {
                                    preparingArtist = true; artistRequest &+= 1
                                } else if let first = value.tracks.first {
                                    model.play(value.tracks,starting:first,selectedIndex:0)
                                }
                            } label: {
                                ZStack {
                                    Circle().fill(.white)
                                    Image(systemName:"play.fill").font(.system(size:34)).offset(x:2).blendMode(.destinationOut)
                                }.compositingGroup().frame(width:72,height:72)
                            }.buttonStyle(.plain)
                                .accessibilityLabel(Text("Play",tableName:"BellCatalog"))
                                .disabled(preparingArtist || (value.tracks.isEmpty && !value.artistPagingAvailable))
                            Button { Task { await model.toggleFavorite(value.item) } } label: {
                                artistAction(model.favorite(value.item) ? "star.fill" : "star",size:24)
                            }.accessibilityLabel(model.favorite(value.item) ? Text("Remove from Favorites",tableName:"BellCatalog") : Text("Favorite",tableName:"BellCatalog"))
                        }.font(.title2).buttonStyle(.plain)
                    }.padding(.horizontal,24).padding(.bottom,wide ? 24 : 48).foregroundStyle(.white)
                    .frame(width:width,height:height,alignment:.bottom)
                    .background {
                        // Extend the artwork only. Duplicating the foreground also mirrors the controls.
                        artistArt(image,base:image == nil ? .init(hex:0x303035) : paint.base.artistBackground,
                                  width:width,height:height,info:false)
                            .backgroundExtensionEffect().allowsHitTesting(false)
                    }
                .onChange(of:image == nil ? CatalogRGB(hex:0x303035) : paint.base.artistBackground,initial:true) { _,tone in onTint(tone) }
                .bellSheet(isPresented:$info) {
                    artistInformation(image:image,base:image == nil ? .init(hex:0x303035) : paint.base.artistBackground)
                }
            }
            .task(id:"\(model.accountEpoch)/\(value.item.id)/\(value.item.logoTag ?? "")") {
                logo=nil
                if value.item.logoTag != nil {
                    let result=await model.image(for:value.item,pixels:720,artistLogo:true)
                    if !Task.isCancelled { logo=result }
                }
            }
            .task(id:artistRequest) {
                guard artistRequest != 0 && preparingArtist else { return }
                let epoch = model.accountEpoch
                defer { preparingArtist = false }
                do { try await model.playArtistQueue(value.item) }
                catch is CancellationError {} catch { if epoch == model.accountEpoch { model.show(error) } }
            }

        } else {
            VStack(alignment:.leading,spacing:14) {
                Text(verbatim:value.item.title).font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
                if !value.tracks.isEmpty { controls(BellChrome.accent) }
            }.frame(maxWidth:.infinity,alignment:.leading).padding(20)
        }
    }
    private var renderedOverview:AttributedString {
        var out=AttributedString()
        for run in value.overviewRuns {
            var part=AttributedString(run.text)
            var f=Font.body
            if run.style & 1 != 0 { f=f.bold() }
            if run.style & 2 != 0 { f=f.italic() }
            part.font=f
            if run.style & 4 != 0 { part.underlineStyle = .single }
            out.append(part)
        }
        return out.characters.isEmpty ? AttributedString(value.overview ?? "") : out
    }
    private func artistRecord(_ key:DetailKey)->Item {
        Item(id:key.id,kind:.artist,title:key.title,subtitle:"",album:nil,duration:nil,
             artworkKey:nil,favorite:false).forCatalog(offline:key.offline)
    }
    private func artistAction(_ symbol:String,size:CGFloat) -> some View {
        Image(systemName:symbol).font(.system(size:size)).frame(width:48,height:48)
            .background(.white.opacity(0.08),in:Circle())
            .overlay { Circle().strokeBorder(.white.opacity(0.05),lineWidth:1) }
    }
    private func artistArt(_ image:UIImage?,base:CatalogRGB,width:CGFloat,height:CGFloat,info:Bool) -> some View {
        ZStack {
            base.color
            if let image {
                Image(uiImage:image).resizable().scaledToFill()
                    .frame(width:width,height:height,alignment:info ? .top : .center).clipped()
            } else if !info { Image(systemName:"music.microphone").font(.system(size:116)).foregroundStyle(.white.opacity(0.28)) }
            LinearGradient(stops:[.init(color:.black.opacity(0.42),location:0),
                .init(color:.clear,location:0.24),.init(color:.clear,location:0.48),
                .init(color:base.color.opacity(0.64),location:0.76),.init(color:base.color,location:1)],
                startPoint:.top,endPoint:.bottom)
        }.frame(width:width,height:height).clipped().accessibilityHidden(true)
    }
    private func artistInformation(image:UIImage?,base:CatalogRGB) -> some View {
        BellCatalogSheetPage(title:nil,background:base.color,dismiss:{info=false}) {
            VStack(alignment:.leading,spacing:0) {
                Color.clear.aspectRatio(wide ? 16 / 9 : 0.96,contentMode:.fit)
                    .overlay {
                        GeometryReader { rect in
                            artistArt(image,base:base,width:rect.size.width,height:rect.size.height,info:true)
                        }
                    }
                    .overlay(alignment:.bottomLeading) {
                        Text(verbatim:value.item.title).font(.system(size:34,weight:.bold)).lineLimit(2)
                            .padding(.horizontal,20).padding(.vertical,16).accessibilityAddTraits(.isHeader)
                    }
                let origin=bellReleaseText(value.item.releaseDate,year:value.year)
                if origin != nil || !value.genres.isEmpty {
                    VStack(alignment:.leading,spacing:14) {
                        if let origin {artistField("Born / Formed",origin)}
                        if !value.genres.isEmpty {artistField("Genre",value.genres.joined(separator:" · "))}
                    }.padding(.horizontal,20)
                }
                if let bio=value.overview,!bio.isEmpty {
                    VStack(alignment:.leading,spacing:12) {
                        Text("About",tableName:"BellCatalog").font(.system(size:21,weight:.semibold))
                        Text(verbatim:bio).font(.system(size:17)).foregroundStyle(.white.opacity(0.45)).bellVibrantForeground()
                    }.padding(.top,36).padding(.horizontal,20)
                }
            }.frame(maxWidth:.infinity,alignment:.leading).padding(.bottom,28)
        }.foregroundStyle(.white)
         .bellModal(.large,background:base.color,underlapsHandle:true)
         .environment(\.colorScheme,.dark)
    }
    private func artistField(_ label:LocalizedStringKey,_ value:String) -> some View {
        VStack(alignment:.leading,spacing:4) {
            Text(label,tableName:"BellCatalog").font(.system(size:15,weight:.medium)).foregroundStyle(.white.opacity(0.35)).bellVibrantForeground()
            Text(verbatim:value).font(.system(size:16))
        }
    }
    @ViewBuilder private func squareCover(_ image: UIImage?, side: CGFloat) -> some View {
        if isFavoriteSongs {
            BellFavoriteSongsCover(radius: 9, shadow: 12)
                .frame(width: side, height: side)
        } else {
            let width = side * min(1, max(0.01, image.map { $0.size.width / max(1, $0.size.height) } ?? 1))
            let height = side * min(1, max(0.01, image.map { $0.size.height / max(1, $0.size.width) } ?? 1))
            ZStack {
                // MusicArtwork, which is also Android's ordinary playlist cover:
                // actual server image when available; otherwise its standard
                // dark placeholder (not an invented local artwork collage).
                value.item.kind == .playlist ? Color.white.opacity(0.12) : Color.clear
                if let image { Image(uiImage: image).resizable().scaledToFit() }
                else if value.item.kind == .playlist {
                    Image(systemName: "music.note").font(.system(size: min(width, height) * 0.38))
                        .foregroundStyle(.white.opacity(0.55))
                } else {
                    Image(systemName: "music.note").font(.largeTitle)
                }
            }
            .frame(width: width, height: height)
            .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
            .overlay {
                if value.item.kind == .playlist {
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .strokeBorder(.white.opacity(0.12), lineWidth: 0.5)
                }
            }
            .shadow(color: .black.opacity(0.22), radius: 12, y: 6)
            .accessibilityHidden(true)
        }
    }
}


// Android AlbumMetadata measures two lines at 17/21 and appends “More” only on overflow.
private struct BellCatalogOverviewPreview:View {
    let text:String
    let open:()->Void
    @Environment(\.locale) private var locale
    @ScaledMetric(relativeTo:.body) private var size:CGFloat=17
    @State private var measuredWidth:CGFloat=0
    private func summary(width:CGFloat)->(AttributedString,Bool) {
        let more=String(localized:"More",table:"BellCatalog",locale:locale)
        let baseFont=UIFont.systemFont(ofSize:size)
        let p=NSMutableParagraphStyle();p.minimumLineHeight=size*21/17;p.maximumLineHeight=size*21/17;p.lineBreakMode = .byWordWrapping
        let base:[NSAttributedString.Key:Any]=[.font:baseFont,.paragraphStyle:p,.kern:-size*0.25/17,.foregroundColor:UIColor.white.withAlphaComponent(0.75)]
        func candidate(_ prefix:Substring,_ truncated:Bool)->NSAttributedString {
            let n=NSMutableAttributedString(string:String(prefix),attributes:base)
            if truncated {
                n.append(NSAttributedString(string:"… ",attributes:base))
                var accented=base;accented[.font]=UIFont.systemFont(ofSize:size,weight:.semibold);accented[.foregroundColor]=UIColor.white
                n.append(NSAttributedString(string:more,attributes:accented))
            }
            return n
        }
        func fits(_ n:NSAttributedString)->Bool {
            let box=NSTextContainer(size:.init(width:max(width,1),height:.greatestFiniteMagnitude))
            box.lineFragmentPadding=0;box.lineBreakMode = .byWordWrapping
            let layout=NSLayoutManager();let store=NSTextStorage(attributedString:n);store.addLayoutManager(layout);layout.addTextContainer(box)
            var lines=0
            layout.enumerateLineFragments(forGlyphRange:layout.glyphRange(for:box)) { _,_,_,_,stop in lines+=1;if lines>2 {stop.pointee=true} }
            return lines<=2
        }
        let original=candidate(text[...],false)
        if width<=0 || fits(original) {return ((try? AttributedString(original,including:\.uiKit)) ?? AttributedString(text),false)}
        let boundaries=Array(text.indices)+[text.endIndex]
        var l=0,r=boundaries.count-1
        while l<r {
            let m=(l+r+1)/2
            if fits(candidate(text[..<boundaries[m]],true)){l=m}else{r=m-1}
        }
        let result=candidate(text[..<boundaries[l]],true)
        return ((try? AttributedString(result,including:\.uiKit)) ?? AttributedString(result.string),true)
    }
    var body:some View {
        let (value,overflow)=summary(width:measuredWidth)
        Group {
            if overflow {
                Button(action:open){ Text(value).lineLimit(2).bellVibrantForeground().frame(maxWidth:.infinity,alignment:.leading) }.buttonStyle(.plain)
            } else { Text(value).lineLimit(2).bellVibrantForeground().frame(maxWidth:.infinity,alignment:.leading) }
        }.onGeometryChange(for:CGFloat.self){$0.size.width} action:{measuredWidth=$0}
    }
}


// With a title: AlbumOverviewSheet uses GlasmioSheetTopToolbar (54, vertically centered, offset -5).
// Without a title: ArtistInformationModal overlays only a 44-point x, left 16, bottom 8.
private struct BellCatalogSheetPage<Content:View>:View {
    let title:String?
    let background:Color
    let dismiss:()->Void
    @ViewBuilder let bodyContent:()->Content
    @State private var edge:CGFloat=0
    @Environment(\.verticalSizeClass) private var vertical
    private var handle:CGFloat {vertical == .compact ? 0:20}
    private var header:CGFloat {handle+(title==nil ? 52:54)}
    var body:some View {
        ZStack(alignment:.top) {
            background.ignoresSafeArea()
            ScrollView {
                // Underlap the custom toolbar only for the full-bleed artist hero.
                bodyContent().padding(.top,title==nil ? 0:header)
            }
            .contentMargins(.top,0,for:.scrollContent)
            .scrollEdgeEffectHidden(true,for:.top)
            .onScrollGeometryChange(for:CGFloat.self){g in
                min(1,max(0,(g.contentOffset.y+g.contentInsets.top)/56))
            } action:{_,p in edge=p}
            VStack(spacing:0) {
                Rectangle().fill(.regularMaterial)
                    .frame(height:header+34)
                    .mask(LinearGradient(stops:[.init(color:.black,location:0),.init(color:.black,location:header/(header+34)),.init(color:.clear,location:1)],startPoint:.top,endPoint:.bottom))
                    .opacity(edge)
            }.allowsHitTesting(false).accessibilityHidden(true)
            ZStack(alignment:.topLeading) {
                if let title {
                    Text(verbatim:title).font(.system(size:17,weight:.semibold)).lineLimit(1)
                        .padding(.horizontal,66).frame(maxWidth:.infinity,minHeight:44)
                        .accessibilityAddTraits(.isHeader)
                }
                Button(action:dismiss) {
                    Image(systemName:"xmark").font(.system(size:22)).foregroundStyle(.primary).frame(width:44,height:44)
                }.buttonStyle(.plain).glassEffect(.regular.interactive(),in:.circle)
                 .padding(.leading,16).accessibilityLabel(Text("Close",tableName:"BellCatalog"))
            }.frame(maxWidth:.infinity,alignment:.leading)
             .frame(height:title==nil ? 52:54,alignment:title==nil ? .topLeading:.leading)
             .offset(y:title==nil ? 0:-5)
             .padding(.top,handle)
        }
    }
}

/// Collection removal uses the local ownership-aware operation. It never
/// invokes server deletion and remains available when the network is down.
@MainActor
struct BellRemoveCollectionDownloadAction: View {
    let model: BellModel
    let item: Item
    var tracks: [Item] = []
    @State private var removing = false

    var body: some View {
        let owner = model.accountEpoch
        Button(String(localized:"Remove download",table:"BellCatalog"),systemImage:"xmark.circle") {
            guard !removing,owner == model.accountEpoch,model.downloadedCollectionIDs.contains(item.id) else { return }
            removing = true
            Task { @MainActor in
                defer { removing = false }
                guard owner == model.accountEpoch,model.downloadedCollectionIDs.contains(item.id) else { return }
                do { try await model.removeCollectionDownload(item) }
                catch is CancellationError {} catch { if owner == model.accountEpoch { model.show(error) } }
            }
        }
        .disabled(removing || model.downloadProgress[item.id] != nil ||
            tracks.contains { model.downloadProgress[$0.id] != nil })
    }
}

/// Shared MusicDownloads.kt: a 1.5-point, round-capped progress ring, a
/// 25% track, 2.5% minimum arc and 120ms linear progress interpolation.
struct BellDownloadRing: View {
    let progress: Double
    let color: Color
    let side: CGFloat
    var body: some View {
        let fraction=progress.isFinite ? min(1,max(0,progress)) : 0
        ZStack {
            Circle().stroke(color.opacity(0.25),lineWidth:1.5)
            Circle().trim(from:0,to:CGFloat(max(0.025,fraction)))
                .stroke(color,style:StrokeStyle(lineWidth:1.5,lineCap:.round))
                .rotationEffect(.degrees(-90))
        }.padding(1.25).frame(width:side,height:side)
         .animation(.linear(duration:0.12),value:fraction)
    }
}
