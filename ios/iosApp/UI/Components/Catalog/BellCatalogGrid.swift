// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage
import CryptoKit

// Music 24B156 0x100d334c8 and MusicApplication 0x782910:
// measured effective viewport width selects the native grid gutter.
struct BellCatalogPageMetrics {
    let width:CGFloat
    let containerHeight:CGFloat
    var inset:CGFloat { width<=374 ? 16:width<=726 ? 20:34 }
    var shelfSpacing:CGFloat { width<=374 ? 10:width<=726 ? 12:width<=981 ? 16:20 }
    init(_ proxy:GeometryProxy) {
        width=max(0,proxy.size.width)
        // Compose the unobscured SwiftUI viewport with its native insets,
        // the equivalent input for UIKit's container.contentSize.height.
        containerHeight=max(0,proxy.size.height+proxy.safeAreaInsets.top+proxy.safeAreaInsets.bottom)
    }
    private var available:CGFloat {max(0,width-2*inset)}
    func pinCapacity(accessible:Bool)->Int {
        if accessible {return 1}
        let maximum=(containerHeight/3).rounded(.toNearestOrAwayFromZero)
        // Native LibraryMainViewController pins helper 0x10087211c:
        // choose highest valid count from {1,2,3,6}; native fallback is six.
        return [6,3,2,1].first { count in
            let side=pinWidth(capacity:count)
            return side>=80 && side<=maximum
        } ?? 6
    }
    func pinWidth(capacity:Int)->CGFloat {
        max(1,(available-12*CGFloat(capacity-1))/CGFloat(capacity))
    }
}

/// A native-style pin section's geometry is identical in normal/edit state.
/// If the entire section has fewer than its nominal capacity, center the
/// group except for the six-column mode; incomplete later rows stay leading.
struct BellPinGrid<Content:View>:View {
    let items:[Item]
    let metrics:BellCatalogPageMetrics
    @Environment(\.dynamicTypeSize) private var typeSize
    @ViewBuilder let content:(Int,Item)->Content
    var body:some View {
        let capacity=metrics.pinCapacity(accessible:typeSize.isAccessibilitySize)
        let count=min(capacity,max(1,items.count))
        let width=metrics.pinWidth(capacity:capacity)
        let align:HorizontalAlignment=capacity==6 ? .leading:.center
        LazyVGrid(columns:Array(repeating:GridItem(.fixed(width),spacing:12,alignment:.top),count:count),
                  alignment:align,spacing:metrics.inset) {
            ForEach(Array(items.enumerated()),id:\.element.id) { i,item in content(i,item) }
        }.frame(maxWidth:.infinity,alignment:capacity==6 ? .leading:.center)
            .padding(.horizontal,metrics.inset)
            .padding(.top,10).padding(.bottom,24)
    }
}

struct BellCatalogCaption: View {
    let title: String; let subtitle: String
    var compact = false
    @ScaledMetric(relativeTo: .footnote) private var labelSize: CGFloat = 14
    @ScaledMetric(relativeTo: .caption) private var bylineSize: CGFloat = 13
    var body: some View {
        VStack(alignment: compact ? .center : .leading, spacing: 0) {
            Text(verbatim: title).font(.system(size: compact ? bylineSize : labelSize, weight: .medium)).foregroundStyle(.primary).lineLimit(1)
            if !compact && !subtitle.isEmpty { Text(verbatim: subtitle).font(.system(size: bylineSize)).foregroundStyle(Color(red: 138/255, green: 138/255, blue: 142/255)).lineLimit(1) }
        }.frame(maxWidth: .infinity, alignment: compact ? .center : .leading)
    }
}

struct BellCatalogTile: View {
    let model: BellModel; let item: Item; let playlist: [Item]
    var compact = false
    var sharedOrigin:UUID? = nil
    @ViewBuilder private var face: some View {
        VStack(alignment: .leading, spacing: 5) {
            Color.clear.aspectRatio(1, contentMode: .fit)
                .overlay { GeometryReader { g in
                    BellArtwork(model: model, item: item, size: g.size.width, round: item.kind == .artist)
                        .bellCoverArtwork(radius:item.kind == .artist ? g.size.width/2:9)
                        .shadow(color: .black.opacity(0.15), radius: compact ? 5 : 2, y: 1)
                } }
            BellCatalogCaption(title: item.title, subtitle: item.subtitle, compact: compact)
        }.contentShape(Rectangle())
    }
    var body: some View {
        Group {
            if item.kind == .track {
                Button { model.play(playlist, starting: item) } label: { face }.disabled(!model.canQueue(item))
            } else {
                BellCoverLink(item:item,sharedOrigin:sharedOrigin) { face }
            }
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
        .contextMenu {
            if item.allowsServerActions {
                if [.track,.album,.playlist].contains(item.kind) {
                    let pinTitle: String = switch item.kind {
                    case .track: String(localized:"Pin song",table:"BellCatalog")
                    case .playlist: String(localized:"Pin playlist",table:"BellCatalog")
                    default: String(localized:"Pin album",table:"BellCatalog")
                    }
                    Button(model.isPinned(item) ? String(localized:"Unpin",table:"BellCatalog") : pinTitle,
                           systemImage:model.isPinned(item) ? "pin.slash" : "pin") { model.togglePin(item) }
                }
                if item.kind != .genre { Button(String(localized:"Create Station",table:"BellCatalog"), systemImage: "dot.radiowaves.left.and.right") { model.createStation(item) } }
            }
            if [.album,.playlist].contains(item.kind), model.downloadedCollectionIDs.contains(item.id) {
                BellRemoveCollectionDownloadAction(model:model,item:item)
            }
            if item.kind == .track {
                if model.canQueue(item) {
                    if model.canInsertNext {
                        Button(String(localized:"Play Next",table:"BellCatalog"), systemImage: "text.line.first.and.arrowtriangle.forward") { Task { await model.enqueue(item, next: true) } }
                    }
                    Button(String(localized:"Add to Queue",table:"BellCatalog"), systemImage: "text.append") { Task { await model.enqueue(item, next: false) } }
                }
                NavigationLink(value: item.detailKey) { Label(String(localized:"Track Details and Credits",table:"BellCatalog"), systemImage: "text.document") }
            }
        }
    }
}

struct BellCatalogGrid: View {
    let model: BellModel; let items: [Item]
    var showsFavoriteSongs = false
    var offlineFavorites = false
    var compact = false
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var available: CGFloat = 0
    private var columns: [GridItem] {
        let count = typeSize.isAccessibilitySize ? 1 : max(compact ? 3 : 2, Int((available+12)/176))
        return Array(repeating: GridItem(.flexible(minimum: 0), spacing: 12, alignment: .top), count: count)
    }
    var body: some View {
        LazyVGrid(columns: columns, alignment: .leading, spacing: compact ? 20 : 22) {
            if showsFavoriteSongs { BellFavoritesEntry(grid:true,offlineModel:offlineFavorites ? model : nil) }
            let visible = items.filter { $0.kind != .track || $0.offlineCatalog || !model.deletedCatalogTrackIDs.contains($0.id) }
            ForEach(visible) { item in BellCatalogTile(model: model, item: item, playlist: visible, compact: compact) }
        }.onGeometryChange(for: CGFloat.self) { $0.size.width } action: { available = $0 }
    }
}

struct BellBrowseRail: View {
    let model: BellModel; let title: Text; let items: [Item]
    var destination: CollectionKind?
    var seed: Item? = nil
    var pageMetrics:BellCatalogPageMetrics? = nil
    var transitionScope:String? = nil
    @ScaledMetric(relativeTo: .title2) private var headingSize: CGFloat = 24
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Group {
                if let seed {
                    // Preserve Bell R19's seed-heading artwork zoom. Its distinct
                    // role prevents collision if the same item also occurs as a tile.
                    BellCoverLink(item:seed,sharedOrigin:transitionScope.map {
                        bellCatalogOrigin(scope:$0+"/seed",item:seed)
                    }) {seedFace(seed)}.buttonStyle(.plain)
                } else if let destination { NavigationLink(value: destination) { HStack(spacing: 7) { title; Image(systemName: "chevron.forward").font(.subheadline.bold()).foregroundStyle(.secondary) } }.buttonStyle(.plain) }
                else { title }
            }.font(.system(size: headingSize, weight: .bold)).accessibilityAddTraits(.isHeader).padding(.horizontal, pageMetrics?.inset ?? 20)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: pageMetrics?.shelfSpacing ?? 12) {
                    ForEach(items) { item in
                        BellCatalogTile(model:model,item:item,playlist:items,
                            sharedOrigin:transitionScope.map { bellCatalogOrigin(scope:$0,item:item) }).frame(width:156)
                    }
                }.padding(.top, 4).padding(.bottom, 12).scrollTargetLayout()
            }.scrollClipDisabled().contentMargins(.horizontal, pageMetrics?.inset ?? 20, for: .scrollContent).scrollTargetBehavior(.viewAligned).scrollIndicators(.hidden)
        }
    }
    private func seedFace(_ seed:Item)->some View {
        HStack(spacing:11) {
            BellArtwork(model:model,item:seed,size:44,radius:7).bellCoverArtwork(radius:7)
            VStack(alignment:.leading,spacing:0) {
                title.font(.title2.bold())
                HStack(spacing:3) { Text(verbatim:seed.title).font(.subheadline); Image(systemName:"chevron.forward").font(.caption) }
                    .foregroundStyle(.secondary)
            }
        }.frame(maxWidth:.infinity,alignment:.leading).contentShape(Rectangle())
    }
}

/// Same account/rail/item occurrence keeps its transition key if LazyHStack
/// evicts a view, recommendations move around the station, or a window rotates.
/// Scope includes rail identity, so identical albums in two rails don't collide.
func bellCatalogOrigin(scope:String,item:Item)->UUID {
    let components=[scope,item.kind.rawValue,item.id,item.offlineCatalog ? "offline":"online"]
    let key=components.map { "\($0.utf8.count):\($0)" }.joined()
    let digest=Array(SHA256.hash(data:Data(key.utf8)))
    return UUID(uuid:(digest[0],digest[1],digest[2],digest[3],digest[4],digest[5],digest[6],digest[7],
                     digest[8],digest[9],digest[10],digest[11],digest[12],digest[13],digest[14],digest[15]))
}

private enum BellCoverNamespaceKey: EnvironmentKey { static let defaultValue:Namespace.ID? = nil }
private enum BellCoverOriginKey: EnvironmentKey { static let defaultValue:UUID? = nil }
extension EnvironmentValues {
    var bellCatalogCoverNamespace:Namespace.ID? {
        get { self[BellCoverNamespaceKey.self] } set { self[BellCoverNamespaceKey.self]=newValue }
    }
    fileprivate var bellCoverOrigin:UUID? {
        get { self[BellCoverOriginKey.self] } set { self[BellCoverOriginKey.self]=newValue }
    }
}
struct BellCoverLink<Face:View>:View {
    let item:Item
    @ViewBuilder let face:()->Face
    var sharedOrigin:UUID? = nil
    init(item:Item, sharedOrigin:UUID? = nil,@ViewBuilder face:@escaping ()->Face) { self.item=item;self.sharedOrigin=sharedOrigin;self.face=face }
    @State private var generated=UUID()
    private var token:UUID { sharedOrigin ?? generated }
    var body:some View {
        var key=item.detailKey
        key.coverOrigin=token
        return NavigationLink(value:key) { face().environment(\.bellCoverOrigin,token) }
    }
}
private struct BellCoverArtwork:ViewModifier {
    let radius:CGFloat?
    @Environment(\.bellCatalogCoverNamespace) var namespace
    @Environment(\.bellCoverOrigin) var origin
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @ViewBuilder func body(content: Content) -> some View {
        if let namespace,let origin,!reduceMotion {
            if let radius {
                content.matchedTransitionSource(id:origin,in:namespace) {
                    $0.clipShape(.rect(cornerRadius:max(0,radius),style:.continuous))
                }
            } else {content.matchedTransitionSource(id:origin,in:namespace)}
        } else {content}
    }
}
private struct BellCatalogCardOrigin:ViewModifier {
    let radius:CGFloat
    @Environment(\.bellCatalogCoverNamespace) var namespace
    @Environment(\.bellCoverOrigin) var origin
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @ViewBuilder func body(content:Content)->some View {
        if let namespace, let origin, !reduceMotion {
            content.compositingGroup()
                .matchedTransitionSource(id:origin,in:namespace) { source in
                    source.clipShape(.rect(cornerRadius:radius,style:.continuous))
                }
        } else { content }
    }
}
private struct BellCatalogZoomDestination:ViewModifier {
    let origin:UUID?
    @Environment(\.bellCatalogCoverNamespace) var namespace
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @ViewBuilder func body(content:Content)->some View {
        if let origin,let namespace,!reduceMotion {
            content.navigationTransition(.zoom(sourceID:origin,in:namespace))
        } else {content}
    }
}
extension View {
    func bellCatalogZoom(origin:UUID?)->some View {modifier(BellCatalogZoomDestination(origin:origin))}
    func bellCardContainer(radius:CGFloat)->some View {modifier(BellCatalogCardOrigin(radius:radius))}
    @ViewBuilder func bellVibrantForegroundIf(_ enabled:Bool)->some View {
        if enabled {self.bellVibrantForeground()} else {self}
    }
    func bellCoverArtwork(radius:CGFloat?=nil)->some View { modifier(BellCoverArtwork(radius:radius)) } }

struct BellCatalogEmpty:View {
    let title:LocalizedStringKey;let description:LocalizedStringKey
    var body:some View {
        VStack(spacing:8) {
            Text(title,tableName:"BellCatalog").font(.system(size:20,weight:.semibold))
            Text(description,tableName:"BellCatalog").font(.system(size:14)).foregroundStyle(.gray).lineLimit(3).multilineTextAlignment(.center)
        }.padding(.vertical,48).frame(maxWidth:.infinity)
    }
}

struct BellMixCoverLink<Content:View>:View {
    let mix:BrowseMix
    let sharedOrigin:UUID?
    @ViewBuilder let content:()->Content
    @State private var generated=UUID()
    init(mix:BrowseMix,sharedOrigin:UUID?=nil,@ViewBuilder content:@escaping ()->Content) {
        self.mix=mix;self.sharedOrigin=sharedOrigin;self.content=content
    }
    var body:some View {
        let token=sharedOrigin ?? generated
        var source=mix
        source.coverOrigin=token
        return NavigationLink(value:BellCatalogLeaf.mix(source)) {content().environment(\.bellCoverOrigin,token)}
    }
}
