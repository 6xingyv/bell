// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

@MainActor struct BellHome: View {
    let model: BellModel
    @State private var discovery = BrowseDiscovery()
    @State private var mixes: [BrowseMix] = []
    @State private var discoveryError: String?
    @State private var mixError: String?
    private enum FeatureEntry:Identifiable {
        case recommendation(Item),station(BrowseDiscovery.Station)
        var id:String {
            switch self {
            case .recommendation(let item): "item:"+item.kind.rawValue+":"+item.id
            case .station(let station): "station:"+station.seed.id
            }
        }
    }
    private func transitionScope(_ rail:String)->String {"home/\(model.accountEpoch)/"+rail}
    private var sections: [CollectionKind] { [.recommendations,.recentlyPlayed,.recentlyAdded,.albums].filter { model.collections.contains($0) } }

    var body: some View {
        GeometryReader { rect in
            let metrics=BellCatalogPageMetrics(rect)
            let width=max(1,min(240,metrics.width-2*metrics.inset))
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    featureShelf(width,metrics:metrics)
                    ordinaryShelf(.recentlyPlayed,metrics:metrics)
                    ForEach(discovery.related) { row in
                        BellBrowseRail(model: model, title: Text("More like this",tableName:"BellCatalog"), items: row.albums, seed: row.seed,pageMetrics:metrics,transitionScope:transitionScope("related/"+row.id))
                    }
                    if !mixes.isEmpty { mixShelf(width,metrics:metrics) }
                    if let mixError { BrowseInlineFailure(detail: mixError) { await loadMixes(true) }.padding(.horizontal,metrics.inset) }
                    ordinaryShelf(.recentlyAdded,metrics:metrics)
                    ForEach(discovery.genres) { row in BellBrowseRail(model: model, title: Text(verbatim: row.title), items: row.albums,pageMetrics:metrics,transitionScope:transitionScope("genre/"+row.id)) }
                    if let discoveryError { BrowseInlineFailure(detail: discoveryError) { await loadDiscovery(true) }.padding(.horizontal,metrics.inset) }
                    if let albums = values(.albums), !albums.isEmpty, values(.recentlyAdded)?.isEmpty != false,
                       discovery.related.isEmpty && discovery.genres.isEmpty {
                        BellBrowseRail(model: model, title: Text("Albums",tableName:"BellCatalog"), items: albums, destination: .albums,pageMetrics:metrics,transitionScope:transitionScope("album-fallback"))
                    }
                    if sections.allSatisfy({ values($0)?.isEmpty == true }), discovery.station == nil,
                       discovery.related.isEmpty && discovery.genres.isEmpty && mixes.isEmpty {
                        BellCatalogEmpty(title:"No music",description:"Add music to start listening here.")
                    }
                }.padding(.top,24).padding(.bottom,12)
            }.scrollClipDisabled().refreshable { await load(true) }
        }.navigationTitle(String(localized:"Home",table:"BellCatalog"))
            .task(id:model.accountEpoch) { await load(false) }
            .task(id:"\(model.accountEpoch)/\(model.catalogVersion)") { await loadDiscovery(false) }
    }

    private func values(_ key: CollectionKind) -> [Item]? {
        if case .loaded(let entries) = model.shelf[key] { return entries }
        return nil
    }
    @ViewBuilder private func ordinaryShelf(_ kind: CollectionKind,metrics:BellCatalogPageMetrics) -> some View {
        if sections.contains(kind) {
            switch model.shelf[kind] ?? .idle {
            case .loaded(let items) where !items.isEmpty:
                BellBrowseRail(model: model, title: Text(kind.title,tableName:"BellCatalog"), items: items,pageMetrics:metrics,transitionScope:transitionScope(kind.rawValue))
            case .failed(let error): BrowseInlineFailure(detail: error) { await model.load(kind, refresh: true) }.padding(.horizontal,metrics.inset)
            case .loading,.idle:
                EmptyView()
            default: EmptyView()
            }
        }
    }
    @ViewBuilder private func featureShelf(_ side: CGFloat,metrics:BellCatalogPageMetrics) -> some View {
        let all = values(.recommendations) ?? []
        let albums = all.filter { $0.kind != .artist }
        let station = discovery.station
        let visible = albums
        if !visible.isEmpty || station != nil {
            VStack(alignment: .leading,spacing: 4) {
                Text("Music recommendations",tableName:"BellCatalog").font(.system(size:24,weight:.bold)).accessibilityAddTraits(.isHeader).padding(.horizontal,metrics.inset)
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top,spacing:metrics.shelfSpacing) {
                        // One station, fixed amid this catalog snapshot; no playback clock/queue dependency.
                        ForEach(featureItems(visible,station:station)) { row in
                            switch row {
                            case .recommendation(let item): recommendation(item,group:visible,side:side)
                            case .station(let station):
                                Button {model.createStation(station.seed)} label:{
                                    CatalogEditorialCard(model:model,item:station.seed,neighbors:station.companions,isStation:true,side:side)
                                }.buttonStyle(.plain).accessibilityLabel(Text("Create station",tableName:"BellCatalog"))
                            }
                        }
                    }.scrollTargetLayout().padding(.top,10).padding(.bottom,12)
                }.scrollClipDisabled().scrollTargetBehavior(.viewAligned).contentMargins(.horizontal,metrics.inset,for:.scrollContent).scrollIndicators(.hidden)
            }
        } else if sections.contains(.recommendations) {
            if case .failed(let error) = model.shelf[.recommendations] {
                BrowseInlineFailure(detail: error) { await model.load(.recommendations, refresh: true) }.padding(.horizontal,metrics.inset)
            }
        }
    }
    private func featureItems(_ items:[Item],station:BrowseDiscovery.Station?)->[FeatureEntry] {
        var result=items.map(FeatureEntry.recommendation)
        if let station {result.insert(.station(station),at:items.count>=2 ? items.count/2:items.count)}
        return result
    }
    private func recommendation(_ item: Item, group: [Item], side: CGFloat) -> some View {
        Group {
            if item.kind == .track { Button { model.play(group, starting: item) } label: { card(item,side) } }
            else { BellCoverLink(item:item,sharedOrigin:bellCatalogOrigin(scope:transitionScope("recommendations"),item:item)) { card(item,side) } }
        }.buttonStyle(.plain).accessibilityLabel(Text(verbatim: [item.title,item.subtitle].filter { !$0.isEmpty }.joined(separator: ", ")))
            .contextMenu {
                Button { model.hideRecommendation(item) } label:{Label { Text("Show fewer recommendations",tableName:"BellCatalog") } icon:{Image(systemName:"hand.thumbsdown")}}
                Button(String(localized:"Create Station",table:"BellCatalog"), systemImage: "dot.radiowaves.left.and.right") { model.createStation(item) }
            }
    }
    private func card(_ item: Item,_ side: CGFloat) -> some View {
        CatalogEditorialCard(model: model,item: item,neighbors: [],isStation: false,side: side)
    }
    private func mixShelf(_ side: CGFloat,metrics:BellCatalogPageMetrics) -> some View {
        VStack(alignment: .leading,spacing: 4) {
            Text("Made for you",tableName:"BellCatalog").font(.system(size:24,weight:.bold)).accessibilityAddTraits(.isHeader).padding(.horizontal,metrics.inset)
            ScrollView(.horizontal) {
                LazyHStack(spacing:metrics.shelfSpacing) {
                    ForEach(mixes) { mix in
                        BellMixCoverLink(mix:mix,sharedOrigin:bellCatalogOrigin(scope:transitionScope("mixes"),item:mix.seed)) {
                            VStack(alignment: .leading, spacing: 6) {
                                BellArtwork(model: model,item: mix.seed,size: side, radius: 12)
                                    .overlay(LinearGradient(colors:[.clear,.black.opacity(0.70)],startPoint:.top,endPoint:.bottom))
                                    .overlay(alignment: .bottomLeading) {
                                        Text("Made for you",tableName:"BellCatalog").font(.system(size:32,weight:.bold)).foregroundStyle(.white)
                                            .lineLimit(2).padding(16)
                                    }.clipShape(RoundedRectangle(cornerRadius: 12,style:.continuous)).bellCardContainer(radius:12)
                                    .accessibilityHidden(true)
                                Text("\(mix.seed.title) Mix",tableName:"BellCatalog").font(.system(size:16,weight:.semibold)).lineLimit(2)
                                Text("Based on what you’ve listened to",tableName:"BellCatalog").font(.system(size:13)).foregroundStyle(.secondary).lineLimit(2)
                            }.frame(width:side,alignment:.leading)
                        }.buttonStyle(.plain).accessibilityElement(children:.combine)
                    }
                }.scrollTargetLayout()
            }.scrollClipDisabled().contentMargins(.horizontal,metrics.inset,for:.scrollContent).scrollIndicators(.hidden).scrollTargetBehavior(.viewAligned)
        }
    }
    private func load(_ refresh: Bool) async {
        for (i, section) in sections.enumerated() {
            guard !Task.isCancelled else { return }
            await model.load(section, refresh: refresh, forceCatalog: i == 0)
        }
        guard !Task.isCancelled else { return }
        await loadMixes(refresh)
        if refresh { await loadDiscovery(true) }
    }
    private func loadDiscovery(_ refresh: Bool) async {
        do { let result = try await model.browseDiscovery(refresh: refresh)
            guard !Task.isCancelled else { return }; discovery = result; discoveryError = nil
        } catch is CancellationError {} catch { if !Task.isCancelled { discoveryError = model.message(error) } }
    }
    private func loadMixes(_ refresh: Bool) async {
        do { let result = try await model.browseMixes(refresh: refresh)
            guard !Task.isCancelled else { return }; mixes = result; mixError = nil
        } catch is CancellationError {} catch { if !Task.isCancelled { mixError = model.message(error) } }
    }
}

private struct CatalogRecoCaption: View {
    let label: Text; let title: String; var byline: String = ""
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            label.font(.system(size:13)).foregroundStyle(.white.opacity(0.4)).lineLimit(1)
            Text(title).font(.system(size:18,weight:.semibold)).foregroundStyle(.white).lineLimit(2)
            if !byline.isEmpty { Text(byline).font(.system(size:14)).foregroundStyle(.white.opacity(0.5)).lineLimit(1) }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(16)
    }
}

private struct CatalogEditorialCard: View {
    let model: BellModel; let item: Item; let neighbors: [Item]; let isStation: Bool; let side: CGFloat
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.displayScale) private var scale
    private var height: CGFloat { side*4/3 + (typeSize.isAccessibilitySize ? 60 : 0) }
    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 9, style: .continuous)
        CatalogImageSurface(model: model, item: item, points: side, mode: isStation ? .portrait : .reflection(side)) { image, paint in
            ZStack(alignment: .topLeading) {
                LinearGradient(colors: [paint.base.dark, paint.base.color], startPoint: .top, endPoint: .bottom)
                if isStation {
                    if let image {
                        Image(uiImage: image).resizable().scaledToFill()
                            .frame(width: side*230/386, height: side*230/386).clipShape(Circle())
                            .position(x: side*142/386, y: side*132/386)
                    } else {
                        Image(systemName: "music.mic").font(.largeTitle)
                            .frame(width: side*230/386, height: side*230/386).background(.ultraThinMaterial, in: Circle())
                            .position(x: side*142/386,y: side*132/386)
                    }
                    ForEach(Array(neighbors.prefix(2).enumerated()), id: \.element.id) { i, artist in
                        let d = side*(i == 0 ? 128 : 114)/386
                        BellArtwork(model: model, item: artist, size: d, round: true, border: false)
                            .position(x: side*(i == 0 ? 293 : 177)/386,
                                      y: side*4/3*(i == 0 ? 248 : 311)/515)
                    }
                    Text(verbatim: "Bell").font(.system(size:13,weight:.semibold)).foregroundStyle(.white)
                        .frame(maxWidth: .infinity, alignment: .trailing).padding(.trailing,11).padding(.top,8)
                } else if let image {
                    Image(uiImage: image).resizable().scaledToFill().frame(width: side, height: side).clipped()
                    if let reflected = paint.extra {
                        let reflectionShade: Color = Color.black.opacity(0.3)
                        Color.clear.frame(width:side,height:side*200/240)
                            .overlay(alignment:.top) {
                                Image(decorative:reflected,scale:1).resizable().scaledToFill()
                                    .scaleEffect(x:1,y:-1).frame(width:side,height:side).clipped()
                                    .offset(y:side/6)
                            }.clipped()
                            .overlay { Rectangle().fill(reflectionShade).blendMode(.overlay) }.overlay { Rectangle().fill(reflectionShade) }
                            .mask(LinearGradient(stops:[
                                .init(color:.clear,location:0.2),.init(color:.black.opacity(0.3),location:1/3),
                                .init(color:.black.opacity(0.8),location:7/15),.init(color:.black,location:0.6)
                            ],startPoint:.top,endPoint:.bottom))
                            .frame(maxHeight:.infinity,alignment:.bottom)
                    }
                } else {
                    Image(systemName: "music.note").font(.largeTitle).foregroundStyle(.white.opacity(0.65)).frame(width: side,height: side)
                }
                if isStation {
                    let shade = Color.black.opacity(paint.base.captionShade)
                    LinearGradient(stops:[.init(color:.clear,location:0),.init(color:shade,location:0.5),.init(color:shade,location:1)],startPoint:.top,endPoint:.bottom)
                        .frame(height:83).frame(maxHeight:.infinity,alignment:.bottom)
                }
                VStack { Spacer()
                    if isStation {
                        CatalogRecoCaption(label: Text("Works featuring \(item.title)",tableName:"BellCatalog"), title: String(localized:"\(item.title) and similar artists",table:"BellCatalog"))
                    } else { CatalogRecoCaption(label: Text("Recommended for you",tableName:"BellCatalog"), title: item.title, byline: item.subtitle) }
                }
            }.frame(width: side, height: height).clipShape(shape)
                .overlay {
                    if !isStation {
                        shape.stroke(Color(white:0.25).opacity(0.6),lineWidth:5/scale).blendMode(.overlay)
                        shape.stroke(Color(white:0.25).opacity(0.08),lineWidth:5/scale)
                    }
                }.clipShape(shape).bellCardContainer(radius:9)
                 .shadow(color:.black.opacity(isStation ? 0 : 0.125),radius:22)
        }.accessibilityHidden(true)
    }
}
