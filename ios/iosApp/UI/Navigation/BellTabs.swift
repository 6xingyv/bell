// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO
import ObjectiveC
import Darwin

enum BellArea: Hashable {
    case home, library, search, shelf(CollectionKind), pin(String)
    var pinID: String? { if case .pin(let id) = self { return id }; return nil }
    var isSidebarBranch: Bool { shelf != nil || pinID != nil }
    var shelf: CollectionKind? { if case .shelf(let kind) = self { return kind }; return nil }
}

private enum BellShellRoute: Hashable { case settings }

/// The namespace belongs to the SwiftUI graph that owns the NavigationStack.
/// BellNativeTabHost creates separate UIHostingControllers for each live tab.
private struct BellHostedCatalogScope<Content:View>:View {
    @Namespace private var namespace
    let content:Content
    var body:some View {content.environment(\.bellCatalogCoverNamespace,namespace)}
}

private struct BellPlayerPresentation: Identifiable {
    let panel: BellPlayerPanel
    var id: BellPlayerPanel { panel }
}

// One system tab hierarchy, not a hidden tab host with another UI painted over it.
// Each root owns an independent NavigationStack; BellRootView resets all paths on account change.
struct BellTabs: View {
    let model: BellModel
    let account: Account
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var systemColorScheme
    @State private var area: BellArea
    @State private var paths: [BellArea: NavigationPath] = [:]
    @State private var branchPlaces: [BellArea: [Int: BellCatalogPlace]] = [.library: [0: .root]]
    @State private var settingsDepth: [BellArea:Int] = [:]
    @State private var pendingPlayerDetail: DetailKey?
    @State private var showingPlayer: BellPlayerPresentation?
    @State private var query = ""
    @State private var searchPresented = false
    @FocusState private var searchFocused: Bool
    @AccessibilityFocusState private var emptyPlayerFocused: Bool
    @State private var miniReturnFocus = 0
    @State private var accountPhoto: UIImage?
    @Namespace private var catalogCoverSource
    @State private var playerFraction: CGFloat = 0
    @State private var miniPanelFrame: CGRect = .zero
    @State private var miniArtFrame: CGRect = .zero
    @State private var playerArtFrame: CGRect = .zero
    @State private var flightHeight: CGFloat = 1
    @State private var flightLocked = false
    @State private var closingDrag = false
    @State private var settlingPlayer = false
    @State private var playerBottomInset: CGFloat = 0
    @State private var transitionTicket = 0
    @State private var settleTarget: Bool?
    @State private var nativeInline=false
    @State private var glassDonation=BellMiniGlassDonation()
    @Environment(\.self) private var hostEnvironment

    init(model: BellModel, account: Account) {
        self.model = model; self.account = account
        _area = State(initialValue: model.appliedSettings["general.firstScreen"] == "home" ? .home : .library)
    }

    private var catalogShown: Bool { !settingsOnTop && showingPlayer == nil }
    private var settingsOnTop: Bool { settingsDepth[area].map { (paths[area]?.count ?? 0) >= $0 } ?? false }
    private var shelves: [CollectionKind] {
        model.shownLibraryShelves.filter { $0 == .downloaded || model.collections.contains($0) }
    }

    var body: some View {
        let appearance=BellAppearanceMode(model.appearance)
        let scheme=appearance.colorScheme ?? systemColorScheme
        BellNativeTabHost(
            selection: area, appearance:appearance, shelves:shelves,pins:model.pins,
            minimize:!voiceOver && !typeSize.isAccessibilitySize,
            playerPresented:showingPlayer != nil,
            playerProgress:playerFraction, playerTarget:settleTarget,
            reducedPlayerMotion:reduceMotion || voiceOver,glassDonation:glassDonation,
            onSelect:{ select($0,adapting:false) },
            page:{ tab, sidebar in AnyView(nativePage(tab,sidebar:sidebar,scheme:scheme)) },
            mini:{ inline in AnyView(playerContact(inline:inline)
                .environment(\.locale,hostEnvironment.locale)
                .environment(\.dynamicTypeSize,hostEnvironment.dynamicTypeSize)
                .environment(\.layoutDirection,hostEnvironment.layoutDirection)
                .environment(\.scenePhase,hostEnvironment.scenePhase)
                .environment(\.colorScheme,scheme)
                .environment(\.bellOpenPlayerCatalogDetail,openPlayerDetail)
                .environment(\.bellMiniPlayerReturnFocus,miniReturnFocus)) },
            sidebarAccount:{ AnyView(Button { openSettings() } label: {
                HStack(spacing:10) {
                    BellShellAvatar(photo:accountPhoto,name:account.name,side:28)
                    Text(verbatim:account.name).lineLimit(1)
                    Spacer()
                }.padding(12)
            }.buttonStyle(.plain).accessibilityLabel(shellText("Account and settings")).environment(\.colorScheme,scheme)) },
            frame:{ box,inline in if miniPanelFrame != box { miniPanelFrame=box };if nativeInline != inline { nativeInline=inline } },
            bottomInset:{ playerBottomInset=$0 },
            pull:pullMini,finish:finishMini
        )
        .ignoresSafeArea(.container)
        .environment(\.bellCatalogCoverNamespace, catalogCoverSource)
        .environment(\.bellOpenLyrics, { openPlayer(.lyrics) })
        .environment(\.bellMiniPlayerReturnFocus, miniReturnFocus)
        .task(id: model.accountEpoch) { await loadAccountThumbnail() }
        .onChange(of: horizontalSizeClass) { _, current in
            if current == .compact, area.isSidebarBranch { restoreBranchInLibrary() }
        }
        .onChange(of: model.pins.map(\.id)) { _, ids in
            let live = Set(ids)
            if let id = area.pinID, !live.contains(id) {
                settingsDepth[.library] = nil; paths[.library] = NavigationPath(); branchPlaces[.library] = [0: .root]; area = .library
            }
            paths = paths.filter { $0.key.pinID.map(live.contains) ?? true }
            branchPlaces = branchPlaces.filter { $0.key.pinID.map(live.contains) ?? true }
        }
        .onChange(of: shelves) { _, now in
            if let shelf = area.shelf, !now.contains(shelf) {
                // Hidden or unavailable shelves aren't persistent selections and can't strand a tab.
                settingsDepth[.library] = nil; paths[.library] = NavigationPath(); branchPlaces[.library] = [0: .root]; area = .library
            }
            paths = paths.filter { $0.key.shelf.map(now.contains) ?? true }
            branchPlaces = branchPlaces.filter { $0.key.shelf.map(now.contains) ?? true }
        }
        .onChange(of: catalogShown, initial: true) { _, visible in model.setCatalogVisible(visible) }
        .onDisappear { model.setCatalogVisible(false) }
        .focusedSceneValue(\.bellSceneShortcuts, BellSceneShortcuts(
            enabled: catalogShown, home: { selectShortcut(.home) }, library: { selectShortcut(.library) },
            find: { openSearch() }))
        .environment(\.bellOpenPlayerCatalogDetail, openPlayerDetail)
        .allowsHitTesting(!flightLocked && !settlingPlayer)
        .accessibilityHidden(flightLocked || settlingPlayer)
        .overlay { playerOverlay }
        .onChange(of: model.displayItem?.id) { _, _ in
            if showingPlayer != nil && !flightLocked { settlePlayer(false) }
        }
    }

    private func nativePage(_ tab:BellArea,sidebar:Bool,scheme:ColorScheme)->some View {
        // New UIHostingControllers do not share the outer SwiftUI environment.
        // The copied values must carry the explicitly observed current scheme.
        var environment=hostEnvironment
        environment.colorScheme=scheme
        return BellHostedCatalogScope(content:stack(tab,inSidebar:sidebar))
            .environment(\.self,environment)
            .environment(\.bellOpenLyrics,{ openPlayer(.lyrics) })
            .environment(\.bellOpenPlayerCatalogDetail,openPlayerDetail)
            .focusedSceneValue(\.bellSceneShortcuts,BellSceneShortcuts(enabled:catalogShown,
                home:{selectShortcut(.home)},library:{selectShortcut(.library)},find:{openSearch()}))
    }

    private func path(_ tab: BellArea) -> Binding<NavigationPath> {
        Binding(get: { paths[tab] ?? NavigationPath() }, set: { next, transaction in
            withTransaction(transaction) {
                paths[tab] = next
                if let depth = settingsDepth[tab], next.count < depth { settingsDepth[tab] = nil }
            }
        })
    }

    private func select(_ next: BellArea, adapting: Bool = true) {
        // The system may also propose a replacement when it loses the sidebar while resizing.
        if adapting, horizontalSizeClass == .compact, area.isSidebarBranch { restoreBranchInLibrary(); return }
        guard next != area else { return }
        if let id = next.pinID {
            guard let pin = model.pins.first(where: { $0.id == id }) else { return }
            if pin.kind == .track {
                if model.canQueue(pin) { model.play([pin], starting: pin) }
                return
            }
            if horizontalSizeClass == .compact { openPin(pin); return }
            if paths[next]?.isEmpty != false {
                var branch = NavigationPath(); branch.append(pin.detailKey)
                paths[next] = branch; branchPlaces[next] = [0: .root, 1: .item(id)]
            }
        }
        if let shelf = next.shelf {
            if horizontalSizeClass == .compact { openInLibrary(shelf); return }
            // A sidebar shelf is a real shortcut into the Library hierarchy; Back can reach Library.
            if paths[next]?.isEmpty != false {
                var value = NavigationPath(); value.append(shelf); paths[next] = value
                branchPlaces[next] = [0: .root, 1: .collection(shelf)]
            }
        }
        if next != .search { searchFocused = false; searchPresented = false; query = "" }
        area = next
    }

    private func restoreBranchInLibrary() {
        guard area.isSidebarBranch else { return }
        var branch = paths[area] ?? NavigationPath()
        var places = branchPlaces[area] ?? [0: .root]
        if branch.isEmpty {
            if let shelf = area.shelf { branch.append(shelf); places[1] = .collection(shelf) }
            else if let id = area.pinID, let item = model.pins.first(where: { $0.id == id }), item.kind != .track {
                branch.append(item.detailKey); places[1] = .item(id)
            }
        }
        settingsDepth[.library] = nil; paths[.library] = branch
        branchPlaces[.library] = places
        area = .library
    }

    private func selectShortcut(_ next: BellArea) {
        if area == next { settingsDepth[next] = nil; paths[next] = NavigationPath(); if next == .library { branchPlaces[.library] = [0: .root] } }
        else { select(next, adapting: false) }
    }
    private func openSearch() {
        area = .search; settingsDepth[.search] = nil; paths[.search] = NavigationPath()
        searchPresented = true; searchFocused = true
    }
    private func openInLibrary(_ shelf: CollectionKind) {
        var value = NavigationPath(); value.append(shelf)
        settingsDepth[.library] = nil; paths[.library] = value; branchPlaces[.library] = [0: .root, 1: .collection(shelf)]
        area = .library; searchPresented = false; searchFocused = false
    }
    private func openPin(_ item: Item) {
        if item.kind == .track { model.play([item], starting: item); return }
        var value = NavigationPath(); value.append(item.detailKey)
        settingsDepth[.library] = nil; paths[.library] = value; branchPlaces[.library] = [0: .root, 1: .item(item.id)]
        area = .library; searchPresented = false; searchFocused = false
    }
    private func record(_ place: BellCatalogPlace, for tab: BellArea) {
        guard area == tab, tab == .library || tab.isSidebarBranch else { return }
        let depth = paths[tab]?.count ?? 0
        guard (place == .root) == (depth == 0) else { return }
        if tab.isSidebarBranch, depth == 0 {
            // Wait for UIKit's actual completed pop; cancelled gestures don't reset the tab.
            branchPlaces[tab] = [0: .root]
            settingsDepth[.library] = nil; paths[.library] = NavigationPath(); branchPlaces[.library] = [0: .root]; area = .library
        } else {
            var branch = branchPlaces[tab] ?? [0: .root]
            if branch[depth] != place || branch.keys.contains(where: { $0 > depth }) {
                branch = branch.filter { $0.key < depth }; branch[depth] = place
                branchPlaces[tab] = branch
            }
        }
    }

    private func stack(_ tab: BellArea, inSidebar: Bool = false) -> some View {
        NavigationStack(path: path(tab)) {
            Group {
                switch tab {
                case .home:
                    BellHome(model: model)
                case .library:
                    BellLibraryView(model: model)
                case .shelf, .pin: BellLibraryView(model: model)
                case .search:
                    BellSearchView(model: model, query: $query, focused:searchFocused)
                        .searchable(text: $query, isPresented: $searchPresented,
                                    prompt: shellText("Artists, songs, albums, and more"))
                        .searchFocused($searchFocused)
                }
            }
            .bellShellRoute(root: true, includeAccount: tab == .home || tab == .search)
            .modifier(BellCatalogDestinations(model: model))
            .navigationDestination(for: BellShellRoute.self) { _ in
                BellSettingsView(model: model, account: account)
                    .modifier(BellLocationMarker(place: .leaf))
            }
            .modifier(BellLocationMarker(place: .root))
        }
        .environment(\.bellSidebarVisible, inSidebar)
        .environment(\.bellRootAccount, { AnyView(accountButton) })
        .environment(\.bellCatalogLocation, { place in record(place, for: tab) })
    }

    private var accountButton: some View {
        Button { openSettings() } label: {
            BellShellAvatar(photo: accountPhoto, name: account.name, side: 36)
                .frame(width: 36, height: 36)
                .contentShape(Circle())
        }.buttonStyle(.plain)
        .accessibilityLabel(shellText("Account and settings"))
        .accessibilityIdentifier("bell.shell.account")
    }

    @ViewBuilder private func playerContact(inline:Bool,measure:Bool=true) -> some View {
        let base = Group {
            if let item = model.displayItem {
                BellMiniPlayer(model: model, item: item, expand: { openPlayer(.cover) }, openPanel: { openPlayer($0) },
                               tabletMode: UIDevice.current.userInterfaceIdiom == .pad && horizontalSizeClass == .regular,
                               contentVisible: measure && showingPlayer == nil && !searchFocused,
                               // Only the resting accessory reports geometry. Keep measuring it while
                               // the expanded overlay hides it; rotation can rehost or resize it.
                               onArtworkFrame: { if measure && $0.width>0 && $0.height>0 && miniArtFrame != $0 { miniArtFrame = $0 } }, hideArtwork: liftArtwork && playerArtFrame.width > 0,
                               onPull: { _ in }, finishPull: { _,_ in }, compact:inline, nativeHeight:miniPanelFrame.height)
            } else {
                Button { openPlayer(.cover) } label: {
                    BellEmptyPlayerLabel(remote: model.remoteTargetID != nil, inline:inline)
                }.buttonStyle(.plain).accessibilityLabel(shellText("Open Now Playing"))
                    .accessibilityFocused($emptyPlayerFocused)
            }
        }
        base.frame(maxWidth:.infinity,maxHeight:.infinity)
            .coordinateSpace(name:"bell.miniplayer.anchor")
    }

    private var liftArtwork: Bool {
        !reduceMotion && !voiceOver && showingPlayer != nil && (!flightLocked || closingDrag) && miniArtFrame.width > 0
    }

    // The actual accessory is measured in window coordinates, while artwork
    // is measured locally in its own hosting plane. If UIKit moves a host
    // without relaying out its SwiftUI children, the live dock origin still
    // determines the correct artwork landing point.
    // The accessory can be rehosted by TabView;
    // no SwiftUI preference or matchedGeometryEffect needs to cross the hosting boundary.
    @Environment(\.locale) private var playerLocale
    @ViewBuilder private var playerOverlay: some View {
        GeometryReader { surface in
            let window = surface.frame(in: .global)
            if let request = showingPlayer {
                let progress = min(1, max(0, playerFraction))
                let reduced = reduceMotion || voiceOver
                let dock = miniPanelFrame.width > 0 ? miniPanelFrame : CGRect(x:window.minX,y:window.maxY-48,width:window.width,height:48)
                ZStack(alignment:.topLeading) {
                    BellPlayerViewport(full:window.size,
                        dock:dock.offsetBy(dx:-window.minX,dy:-window.minY),
                        progress:progress, reduced:reduced, settled:flightLocked && !closingDrag,
                        target:settleTarget,ticket:transitionTicket,onComplete:completePlayer,glassDonation:glassDonation,
                        mini:AnyView(playerContact(inline:nativeInline,measure:false).allowsHitTesting(false).accessibilityHidden(true))) {
                        BellNowPlaying(model:model,initialPanel:request.panel,bottomInset:playerBottomInset,onClose:{settlePlayer(false)},
                            pullDown:{dy in
                                guard flightLocked else{return}
                                closingDrag=true;playerFraction=min(1,max(0,1-dy/max(1,flightHeight)))
                            },finishDown:{dy,predicted in
                                guard closingDrag else{return}
                                settlePlayer(!(dy>flightHeight*0.30 || (dy>22 && predicted>flightHeight*0.40)))
                            },onArtworkFrame:{rect in playerArtFrame=rect},
                            hideArtwork:liftArtwork && playerArtFrame.width>0)
                            .coordinateSpace(name:"bell.nowplaying.plane")
                            .environment(\.locale,playerLocale)
                            .environment(\.bellOpenPlayerCatalogDetail,openPlayerDetail)
                    }.frame(width:window.width,height:window.height)
                     .allowsHitTesting(flightLocked)
                     .accessibilityHidden(!flightLocked)
                    if liftArtwork, let song = model.displayItem, playerArtFrame.width > 0 {
                        let side = miniArtFrame.width + (playerArtFrame.width - miniArtFrame.width)*progress
                        BellTrackArtwork(model:model,item:song,side:side,radius:5+4*progress)
                            .position(x:(dock.minX+miniArtFrame.midX-window.minX)*(1-progress)+playerArtFrame.midX*progress,
                                      y:(dock.minY+miniArtFrame.midY-window.minY)*(1-progress)+playerArtFrame.midY*progress)
                            .allowsHitTesting(false)
                    }
                }.frame(width:window.width,height:window.height,alignment:.topLeading)
                .accessibilityAddTraits(flightLocked ? [.isModal] : [])
            }
        }
        .ignoresSafeArea()
        .allowsHitTesting(flightLocked)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { flightHeight = max(1, $0) }
    }

    private func pullMini(_ distance: CGFloat) {
        guard !flightLocked, !settlingPlayer, !voiceOver, distance > 0 || showingPlayer != nil else { return }
        if showingPlayer == nil { showingPlayer = .init(panel: .cover); playerArtFrame = .zero }
        playerFraction = min(1, max(0, distance/max(1,flightHeight)))
    }
    private func finishMini(_ distance: CGFloat, _ projected: CGFloat) {
        guard showingPlayer != nil, !flightLocked else { return }
        settlePlayer(distance >= flightHeight*0.30 || (distance > 22 && projected >= flightHeight*0.40))
    }
    private func settlePlayer(_ opened:Bool) {
        transitionTicket &+= 1
        flightLocked=false;closingDrag=false;settlingPlayer=true;settleTarget=opened
        // UIKit drives the material and clipping. This parallel value is only
        // the source/target artwork's SwiftUI geometry.
        withAnimation(.easeInOut(duration:reduceMotion || voiceOver ? 0.15 : 0.42)) {
            playerFraction=opened ? 1 : 0
        }
    }

    private func completePlayer(_ opened:Bool,_ ticket:Int) {
        guard transitionTicket==ticket,settlingPlayer else{return}
        settleTarget=nil;settlingPlayer=false
        if opened { flightLocked=true;playerFraction=1 }
        else {
            showingPlayer=nil;playerFraction=0
            if let key=pendingPlayerDetail {pendingPlayerDetail=nil;pushPlayerDetail(key)}
            else if voiceOver {miniReturnFocus &+= 1;if model.displayItem==nil{emptyPlayerFocused=true}}
        }
    }
    private func openPlayer(_ panel: BellPlayerPanel) {
        guard showingPlayer == nil else { return }
        playerArtFrame = .zero
        showingPlayer = .init(panel:panel)
        Task { @MainActor in
            await Task.yield()
            if showingPlayer?.panel == panel { settlePlayer(true) }
        }
    }

    private func openSettings() {
        guard !settingsOnTop else { return }
        var next = paths[area] ?? NavigationPath()
        next.append(BellShellRoute.settings)
        withAnimation(reduceMotion ? nil : .default) {
            settingsDepth[area] = next.count
            paths[area] = next
        }
    }

    private func openPlayerDetail(_ key: DetailKey) {
        if showingPlayer != nil {
            pendingPlayerDetail = key
            settlePlayer(false)
        } else { pushPlayerDetail(key) }
    }
    private func pushPlayerDetail(_ key: DetailKey) {
        var next = paths[area] ?? NavigationPath()
        if key.kind == .track { next.append(BellCatalogLeaf.creditsItem(key)) }
        else { next.append(key) }
        withAnimation(reduceMotion ? nil : .default) { paths[area] = next }
    }

    private func loadAccountThumbnail() async {
        let epoch = model.accountEpoch
        guard let data = try? await model.accountAvatar(), !Task.isCancelled, data.count <= 12 * 1024 * 1024 else { return }
        let thumbnail = await Task.detached(priority: .utility) { () -> CGImage? in
            guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 128,
                kCGImageSourceShouldCacheImmediately: true
            ]
            return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
        }.value
        guard !Task.isCancelled, epoch == model.accountEpoch, let thumbnail else { return }
        accountPhoto = UIImage(cgImage: thumbnail)
    }


}

private struct BellEmptyPlayerLabel: View {
    let remote: Bool
    let inline:Bool
    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: remote ? "speaker.wave.2" : "music.note").foregroundStyle(.secondary)
            shellText("Not Playing").font(.subheadline.weight(.semibold)).lineLimit(1)
            if !inline { Spacer(minLength: 0) }
        }
        .padding(.horizontal, inline ? 6 : 12)
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(Rectangle())
    }
}

private struct BellShellAvatar: View {
    let photo: UIImage?
    let name: String
    let side: CGFloat
    var body: some View {
        ZStack {
            Circle().fill(LinearGradient(colors:[Color(red:170/255,green:200/255,blue:228/255),Color(red:120/255,green:132/255,blue:190/255)],startPoint:.topLeading,endPoint:.bottomTrailing))
            if let photo { Image(uiImage: photo).resizable().scaledToFill() }
            else if let first = name.trimmingCharacters(in: .whitespacesAndNewlines).first {
                Text(verbatim: String(first).uppercased()).font(.system(size: side * 19 / 36, weight: .semibold))
                    .foregroundStyle(.white)
            } else { Image(systemName: "person.fill").foregroundStyle(.secondary) }
        }.frame(width: side, height: side).clipShape(Circle()).accessibilityHidden(true)
    }
}

// A native tab controller owns real tab bar/sidebar and accessory. The
// child controllers preserve identity across selection/model refreshes.
@MainActor private struct BellNativeTabHost:UIViewControllerRepresentable {
    let selection:BellArea
    let appearance:BellAppearanceMode
    let shelves:[CollectionKind]
    let pins:[Item]
    let minimize:Bool
    let playerPresented:Bool
    let playerProgress:CGFloat, playerTarget:Bool?, reducedPlayerMotion:Bool
    let glassDonation:BellMiniGlassDonation
    let onSelect:(BellArea)->Void
    let page:(BellArea,Bool)->AnyView
    let mini:(Bool)->AnyView
    let sidebarAccount:()->AnyView
    let frame:(CGRect,Bool)->Void
    let bottomInset:(CGFloat)->Void
    let pull:(CGFloat)->Void
    let finish:(CGFloat,CGFloat)->Void

    func makeUIViewController(context:Context)->Controller {Controller(self)}
    func updateUIViewController(_ c:Controller,context:Context) {c.refresh(self)}
    static func dismantleUIViewController(_ c:Controller,coordinator:()) {
        c.accessoryView.changed=nil
        c.configuration.glassDonation.clearSource(c.accessoryView)
    }

    final class Controller:UITabBarController,UITabBarControllerDelegate,UIGestureRecognizerDelegate {
        var configuration:BellNativeTabHost
        var hosts:[BellArea:UIHostingController<AnyView>]=[:]
        var destinations:[String:BellArea]=[:]
        let accessoryHost=UIHostingController(rootView:AnyView(EmptyView()))
        let accessoryView=AccessoryView()
        let sidebarAccountHost=UIHostingController(rootView:AnyView(EmptyView()))
        var lastInline:Bool?
        var accessory:UITabAccessory?
        var lastFrame:CGRect = .zero
        private var frameReportPending=false
        var lastBottom:CGFloat = -1
        private var rootHome:UITab?
        private var rootLibrary:UITab?
        private var rootSearch:UISearchTab?
        private var libraryChildren:[BellArea:UITab]=[:]
        private var updatingTabs=false
        private var needsTabRefresh=false
        var sidebarShowing=false
        var tracking=false
        private weak var insetOwner:UIViewController?
        private var insetCorrection:CGFloat=0
        private var updatingContentInset=false
        init(_ value:BellNativeTabHost) {configuration=value;super.init(nibName:nil,bundle:nil)}
        @available(*,unavailable) required init?(coder:NSCoder){fatalError()}
        override func viewDidLoad() {
            super.viewDidLoad()
            delegate=self
            overrideUserInterfaceStyle=configuration.appearance.interfaceStyle
            mode = .tabSidebar
            view.tintColor = UIColor(BellChrome.accent)
            addChild(accessoryHost)
            accessoryHost.safeAreaRegions=[]
            addChild(sidebarAccountHost)
            sidebarAccountHost.sizingOptions = .intrinsicContentSize
            sidebarAccountHost.view.backgroundColor = .clear
            sidebar.bottomBarView=sidebarAccountHost.view
            sidebarAccountHost.didMove(toParent:self)
            accessoryHost.view.backgroundColor = .clear
            accessoryView.install(accessoryHost.view)
            accessoryHost.didMove(toParent:self)
            accessoryView.changed={ [weak self] in self?.refreshAccessory(force:false) }
            accessory=UITabAccessory(contentView:accessoryView)
            let pan=UIPanGestureRecognizer(target:self,action:#selector(panned(_:)))
            pan.delegate=self;pan.cancelsTouchesInView=true
            view.addGestureRecognizer(pan)
            refresh(configuration)
        }
        // UITab owns the controller returned by its provider. UIKit caches that
        // controller on the tab; it must not be carried into a different UITab
        // when the library gains or loses children.
        private func makeHost(_ area:BellArea)->UIViewController {
            let host=UIHostingController(rootView:configuration.page(area,sidebarShowing))
            hosts[area]=host
            return host
        }
        private func makeTab(_ area:BellArea,title:String,image:UIImage?,id:String)->UITab {
            let initial=configuration.page(area,sidebarShowing)
            return UITab(title:title,image:image,identifier:id){ [weak self] _ in
                self?.makeHost(area) ?? UIHostingController(rootView:initial)
            }
        }
        private func synchronizeTabs() {
            let home:UITab
            if let existing=rootHome { home=existing }
            else {
                home=makeTab(.home,title:String(localized:"Home",table:"BellShell"),
                    image:BellShellGlyph.homeTabImage(displayScale:traitCollection.displayScale),id:"home")
                rootHome=home
            }
            let search:UISearchTab
            if let existing=rootSearch { search=existing }
            else {
                let initial=configuration.page(.search,sidebarShowing)
                search=UISearchTab { [weak self] _ in
                    self?.makeHost(.search) ?? UIHostingController(rootView:initial)
                }
                // Native Search tab morphs its trailing button into a field.
                // Selecting the browse tab must not claim keyboard focus.
                search.automaticallyActivatesSearch=false;rootSearch=search
            }

            // One stable UITab for each live sidebar destination. Duplicate
            // IDs from a refresh must never make duplicate UIKit nodes.
            var order:[BellArea]=[]
            var children:[BellArea:UITab]=[:]
            var mapping:[String:BellArea]=[home.identifier:.home,search.identifier:.search,"library":.library]
            func include(_ area:BellArea,title:String,image:UIImage?,id:String) {
                guard children[area]==nil,mapping[id]==nil else{return}
                let node=libraryChildren[area] ?? makeTab(area,title:title,image:image,id:id)
                if node.title != title { node.title=title }
                order.append(area);children[area]=node;mapping[id]=area
            }
            for pin in configuration.pins {
                include(.pin(pin.id),title:pin.title,image:UIImage(systemName:pin.kind == .track ? "music.note":"pin"),id:"pin-"+pin.id)
            }
            for shelf in configuration.shelves {
                include(.shelf(shelf),title:localizedShelf(shelf),image:UIImage(systemName:shelf.symbol),id:"shelf-"+shelf.rawValue)
            }
            let ordered=order.compactMap{children[$0]}
            let removed=Set(libraryChildren.keys).subtracting(children.keys)
            destinations=mapping

            let library:UITab
            let previous=rootLibrary
            if ordered.isEmpty {
                // A root-level group is not needed until there is an actual
                // selectable child. Start with a real Library tab while data loads.
                if let previous,!(previous is UITabGroup) { library=previous }
                else {
                    hosts.removeValue(forKey:.library)
                    library=makeTab(.library,title:String(localized:"Library",table:"BellShell"),
                                    image:UIImage(systemName:"square.stack"),id:"library")
                }
            } else if let group=previous as? UITabGroup {
                library=group
                // Clear a selected descendant before it is detached; otherwise
                // the group may ask UIKit to display the removed node.
                if let selected=group.selectedChild,!ordered.contains(where:{$0 === selected}) {
                    if selectedTab === selected { selectedTab=group }
                    group.selectedChild=nil
                }
                if group.children.count != ordered.count ||
                    !zip(group.children,ordered).allSatisfy({ $0.0 === $0.1 }) {
                    group.defaultChildIdentifier=nil
                    group.children=ordered
                }
                let defaultID=defaultLibraryChild(in:ordered)
                if group.defaultChildIdentifier != defaultID { group.defaultChildIdentifier=defaultID }
            } else {
                hosts.removeValue(forKey:.library)
                let initial=configuration.page(.library,sidebarShowing)
                let group=UITabGroup(title:String(localized:"Library",table:"BellShell"),
                    image:UIImage(systemName:"square.stack"),identifier:"library",children:ordered) { [weak self] _ in
                    self?.makeHost(.library) ?? UIHostingController(rootView:initial)
                }
                group.isSidebarDestination=true
                group.defaultChildIdentifier=defaultLibraryChild(in:ordered)
                library=group
            }

            // Only replace the root list when its topology actually changes.
            // Existing Home/Search and the same library group retain identity.
            rootLibrary=library
            libraryChildren=children
            if tabs.isEmpty || previous !== library {
                setTabs([home,library,search],animated:false)
                compactTabIdentifiers=[home.identifier,library.identifier,search.identifier]
                // iOS 27 exposes prominentTabIdentifier publicly. The
                // current SDK 26.4 predates that declaration; call only when
                // the running OS actually exposes the documented setter.
                // iOS 26 uses its native UISearchTab placement.
                if #available(iOS 27.0,*),responds(to:NSSelectorFromString("setProminentTabIdentifier:")) {
                    setValue(search.identifier,forKey:"prominentTabIdentifier")
                }
            }
            for area in removed {hosts.removeValue(forKey:area)}
        }

        private func defaultLibraryChild(in children:[UITab])->String? {
            // Track pins are actions, not navigation destinations. Prefer a
            // regular shelf or a navigable pin when choosing an initial child.
            children.first(where:{ node in
                guard let area=destinations[node.identifier] else{return false}
                guard let id=area.pinID else{return true}
                return configuration.pins.first(where:{$0.id==id})?.kind != .track
            })?.identifier ?? children.first?.identifier
        }
        private func tab(in tabs:[UITab],area:BellArea)->UITab? {
            for t in tabs {
                if destinations[t.identifier]==area { return t }
                if let g=t as? UITabGroup,let child=tab(in:g.children,area:area){return child}
            };return nil
        }
        func refresh(_ value:BellNativeTabHost) {
            configuration=value
            guard isViewLoaded else{return}
            guard !updatingTabs else { needsTabRefresh=true;return }
            updatingTabs=true
            defer {
                updatingTabs=false
                if needsTabRefresh {
                    needsTabRefresh=false
                    DispatchQueue.main.async {[weak self] in
                        guard let self else{return}
                        self.refresh(self.configuration)
                    }
                }
            }
            // Retain UIKit child controller identity/navigation paths. A style
            // update propagates through the entire existing tab/accessory tree.
            let style=value.appearance.interfaceStyle
            if overrideUserInterfaceStyle != style { overrideUserInterfaceStyle=style }
            synchronizeTabs()
            tabBarMinimizeBehavior=value.minimize ? .onScrollDown : .never
            if value.selection == .library,let group=rootLibrary as? UITabGroup,group.selectedChild != nil {
                group.selectedChild=nil
            }
            let wanted=tab(in:tabs,area:value.selection) ?? rootLibrary
            if let wanted,selectedTab !== wanted {selectedTab=wanted}
            for (area,host) in hosts {host.rootView=value.page(area,sidebarShowing)}
            // Keep the native accessory installed for the entire player
            // presentation. Removing it reflows UIKit's navigation bar even
            // when additional safe-area insets preserve the old content edge.
            // The travelling host owns the visible copy during presentation.
            if bottomAccessory == nil { setBottomAccessory(accessory,animated:false) }
            accessoryView.alpha=1
            accessoryView.accessibilityElementsHidden=value.playerPresented
            accessoryView.isUserInteractionEnabled = !value.playerPresented
            sidebarAccountHost.rootView=value.sidebarAccount()
            refreshAccessory(force:true)
        }
        private func localizedShelf(_ shelf:CollectionKind)->String {
            let key:String
            switch shelf {
            case .recentlyAdded:key="Recently Added";case .recentlyPlayed:key="Recently Played"
            default:key=shelf.rawValue.capitalized
            }
            return String(localized:String.LocalizationValue(key),table:"BellShell")
        }
        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            if let bottom=view.window?.safeAreaInsets.bottom,bottom != lastBottom {
                lastBottom=bottom;let handler=configuration.bottomInset
                DispatchQueue.main.async{handler(bottom)}
            }
            let now=sidebar.isHidden == false && traitCollection.horizontalSizeClass == .regular
            if self.sidebarShowing != now {
                self.sidebarShowing=now
                DispatchQueue.main.async {[weak self] in
                    guard let self else{return}
                    for(area,host) in self.hosts {
                        host.rootView=self.configuration.page(area,self.sidebarShowing)
                    }
                }
            }
            refreshAccessory(force:false)
            correctContentBottomInset()
        }
        private func correctContentBottomInset() {
            guard !updatingContentInset else{return}
            updatingContentInset=true
            defer {updatingContentInset=false}
            let selected=selectedViewController
            if insetOwner !== selected {
                if let old=insetOwner,insetCorrection>0 {
                    var insets=old.additionalSafeAreaInsets
                    insets.bottom=max(0,insets.bottom-insetCorrection)
                    old.additionalSafeAreaInsets=insets
                }
                insetOwner=selected;insetCorrection=0
            }
            guard let page=selected,let content=page.viewIfLoaded,content.window != nil,
                  content.bounds.height>0 else{return}

            // Apple's content guide follows the native tab/sidebar layout. An
            // accessory can float above that edge, so also measure its actual
            // frame in the selected content's coordinates, including inline
            // and iPad presentations. Extend only what UIKit has not covered.
            let nativeBottom=max(0,content.safeAreaInsets.bottom-insetCorrection)
            var occupiedBottom=max(0,content.bounds.maxY-content.convert(contentLayoutGuide.layoutFrame,from:view).maxY)
            if bottomAccessory != nil,accessoryView.window === content.window,accessoryView.bounds.height>0 {
                let rect=content.convert(accessoryView.bounds,from:accessoryView)
                if rect.minY>=content.bounds.midY,rect.minY<content.bounds.maxY,
                   rect.maxX>content.bounds.minX,rect.minX<content.bounds.maxX {
                    occupiedBottom=max(occupiedBottom,content.bounds.maxY-rect.minY)
                }
            }
            let needed=max(0,min(content.bounds.height,occupiedBottom)-nativeBottom)
            guard abs(needed-insetCorrection)>0.5 else{return}
            var insets=page.additionalSafeAreaInsets
            insets.bottom=max(0,insets.bottom-insetCorrection)+needed
            insetCorrection=needed
            page.additionalSafeAreaInsets=insets
        }
        func refreshAccessory(force:Bool) {
            configuration.glassDonation.updateSource(accessoryView,content:accessoryHost.view)
            guard accessoryView.window != nil else{return}
            let inline=accessoryView.traitCollection.tabAccessoryEnvironment == .inline
            let modeChanged=lastInline != inline
            if force || modeChanged {
                lastInline=inline;accessoryHost.rootView=configuration.mini(inline)
            }
            let box=accessoryView.convert(accessoryView.bounds,to:nil)
            if box.width>0,box.height>0,(box != lastFrame || modeChanged),!frameReportPending {
                // UIKit may reparent the accessory while changing orientation
                // or inline mode. Publish its final live rect at delivery time,
                // rather than enqueueing a stale pre-layout snapshot.
                frameReportPending=true
                DispatchQueue.main.async {[weak self] in
                    guard let self else{return}
                    self.frameReportPending=false
                    guard self.accessoryView.window != nil else{return}
                    let current=self.accessoryView.convert(self.accessoryView.bounds,to:nil)
                    guard current.width>0,current.height>0 else{return}
                    let currentInline=self.accessoryView.traitCollection.tabAccessoryEnvironment == .inline
                    self.lastFrame=current
                    self.configuration.frame(current,currentInline)
                    self.view.setNeedsLayout()
                }
            }
        }
        func tabBarController(_ tabBarController:UITabBarController,didSelectTab selectedTab:UITab,previousTab:UITab?) {
            guard !updatingTabs,let area=destinations[selectedTab.identifier] else{return}
            configuration.onSelect(area)
        }
        func tabBarController(_ tabBarController:UITabBarController,shouldSelectTab tab:UITab)->Bool {
            if updatingTabs { return true }
            if let area=destinations[tab.identifier],let id=area.pinID,
                configuration.pins.first(where:{$0.id==id})?.kind == .track {
                configuration.onSelect(area);return false
            }
            return true
        }
        func gestureRecognizerShouldBegin(_ gestureRecognizer:UIGestureRecognizer)->Bool {
            guard let pan=gestureRecognizer as? UIPanGestureRecognizer,!configuration.playerPresented,
                !UIAccessibility.isVoiceOverRunning,accessoryView.window != nil else{return false}
            let point=pan.location(in:accessoryView),velocity=pan.velocity(in:view)
            return accessoryView.bounds.contains(point) && velocity.y<0 && abs(velocity.y)>abs(velocity.x)
        }
        func gestureRecognizer(_ gestureRecognizer:UIGestureRecognizer,shouldRecognizeSimultaneouslyWith otherGestureRecognizer:UIGestureRecognizer)->Bool {
            // MiniMediaContact still owns horizontal track swipes; our vertical
            // recognizer must not wait for that SwiftUI gesture to fail.
            true
        }
        @objc private func panned(_ pan:UIPanGestureRecognizer) {
            let dy=max(0,-pan.translation(in:view).y)
            switch pan.state {
            case .began:tracking=true;configuration.pull(max(1,dy))
            case .changed:if tracking{configuration.pull(dy)}
            case .ended:if tracking{configuration.finish(dy,dy-max(-1800,min(1800,pan.velocity(in:view).y))*0.18)};tracking=false
            case .cancelled,.failed:if tracking{configuration.finish(0,0)};tracking=false
            default:break
            }
        }
    }

    final class AccessoryView:UIView {
        var changed:(()->Void)?
        func install(_ child:UIView) {
            backgroundColor = .clear;addSubview(child);child.translatesAutoresizingMaskIntoConstraints=false
            NSLayoutConstraint.activate([child.leadingAnchor.constraint(equalTo:leadingAnchor),child.trailingAnchor.constraint(equalTo:trailingAnchor),
                child.topAnchor.constraint(equalTo:topAnchor),child.bottomAnchor.constraint(equalTo:bottomAnchor)])
            registerForTraitChanges([UITraitTabAccessoryEnvironment.self]){(view:AccessoryView,_) in view.changed?()}
        }
        override func layoutSubviews(){super.layoutSubviews();changed?()}
        override func didMoveToWindow(){super.didMoveToWindow();changed?()}
    }
}


/// The UIKit accessory owns the only glass material. Move that exact object
/// when the observed runtime bridge is available; otherwise keep the native
/// accessory intact, never create a second independent material.
@MainActor private final class BellMiniGlassDonation {
    private typealias Get = @convention(c) (AnyObject,Selector)->Unmanaged<AnyObject>?
    private typealias Set = @convention(c) (AnyObject,Selector,AnyObject?)->Void
    private static let getter=NSSelectorFromString("_background")
    private static let setter=NSSelectorFromString("_setBackground:")
    private weak var source:UIView?
    private weak var sourceContent:UIView?
    private weak var destination:UIView?
    private weak var owner:UIView?
    private var cachedMaterial:AnyObject?
    private var changing=false
    private static func objectEncoding(_ encoding:String)->Bool {
        encoding == "@" || encoding.hasPrefix("@\"")
    }
    private static func bridge(_ view:UIView)->(Get,Set)? {
        guard #available(iOS 26.0,*),let cls=object_getClass(view),
              let g=class_getInstanceMethod(cls,getter),let s=class_getInstanceMethod(cls,setter),
              method_getNumberOfArguments(g)==2,method_getNumberOfArguments(s)==3 else{return nil}
        let gr=method_copyReturnType(g)
        defer{free(gr)}
        let sr=method_copyReturnType(s)
        defer{free(sr)}
        guard let sa=method_copyArgumentType(s,2) else{return nil}
        defer{free(sa)}
        guard objectEncoding(String(cString:gr)),String(cString:sr)=="v",
              objectEncoding(String(cString:sa)) else{return nil}
        return (unsafeBitCast(method_getImplementation(g),to:Get.self),unsafeBitCast(method_getImplementation(s),to:Set.self))
    }
    private static func read(_ view:UIView)->AnyObject? {
        guard let (get,_)=bridge(view) else{return nil}
        return get(view,getter)?.takeUnretainedValue()
    }
    private static func write(_ view:UIView,_ value:AnyObject?)->Bool {
        guard let (get,set)=bridge(view) else{return false}
        set(view,setter,value)
        return (get(view,getter) != nil) == (value != nil)
    }
    private func materialOwner(_ view:UIView)->UIView? {
        if owner === view || Self.read(view) != nil{return view}
        guard let window=view.window,
              let cls=NSClassFromString("UIKitCore._UITabAccessoryContainer") ?? NSClassFromString("_TtC5UIKit24_UITabAccessoryContainer") else{return nil}
        let box=view.convert(view.bounds,to:window),scale=max(1,view.traitCollection.displayScale),epsilon=1/scale
        var ancestor=view.superview
        while let candidate=ancestor,candidate !== window {
            if let actual=object_getClass(candidate),ObjectIdentifier(actual)==ObjectIdentifier(cls) {
                let rect=candidate.convert(candidate.bounds,to:window)
                guard abs(rect.minX-box.minX)<=epsilon,abs(rect.minY-box.minY)<=epsilon,
                      abs(rect.width-box.width)<=epsilon,abs(rect.height-box.height)<=epsilon else{return nil}
                return owner === candidate || Self.read(candidate) != nil ? candidate:nil
            }
            ancestor=candidate.superview
        }
        return nil
    }
    func updateSource(_ view:UIView,content:UIView) {
        if sourceContent !== content {sourceContent?.alpha=1}
        source=view;sourceContent=content
        if destination != nil {sync()} else {content.alpha=1}
    }
    func clearSource(_ view:UIView) {
        guard source===view,!changing else{return}
        changing=true;defer{changing=false}
        UIView.performWithoutAnimation {
            sourceContent?.alpha=1;source=nil;sourceContent=nil
            if let panel=destination {releaseMaterial(from:panel)}
        }
    }
    func begin(in panel:UIView) {
        if let previous=destination,previous !== panel {end(in:previous)}
        destination=panel;sync()
    }
    func refreshDestination(_ panel:UIView) {if destination===panel{sync()}}
    private func releaseMaterial(from panel:UIView) {
        if cachedMaterial != nil {_=Self.write(panel,nil)}
        if let old=owner,let saved=cachedMaterial,Self.read(old)==nil {_=Self.write(old,saved)}
        owner=nil;cachedMaterial=nil
    }
    private func sync() {
        guard !changing,let panel=destination else{return}
        changing=true;defer{changing=false}
        UIView.performWithoutAnimation {
            sourceContent?.alpha=0
            guard let source,source.window != nil,panel.window != nil,
                  let candidate=materialOwner(source) else{releaseMaterial(from:panel);return}
            if owner === candidate,let cached=cachedMaterial {
                if let replacement=Self.read(candidate) {
                    _=Self.write(panel,nil);cachedMaterial=nil;owner=nil
                    transfer(replacement,from:candidate,to:panel)
                } else if Self.read(panel)==nil {
                    if !Self.write(panel,cached){releaseMaterial(from:panel)}
                }
                return
            }
            releaseMaterial(from:panel)
            guard let original=Self.read(candidate) else{return}
            transfer(original,from:candidate,to:panel)
        }
    }
    private func transfer(_ material:AnyObject,from donor:UIView,to panel:UIView) {
        guard Self.bridge(donor) != nil,Self.bridge(panel) != nil,Self.write(donor,nil) else{return}
        guard Self.write(panel,material) else {
            _=Self.write(panel,nil);_=Self.write(donor,material);return
        }
        owner=donor;cachedMaterial=material
    }
    func end(in panel:UIView) {
        guard destination===panel,!changing else{return}
        changing=true;defer{changing=false}
        UIView.performWithoutAnimation {
            destination=nil;releaseMaterial(from:panel);sourceContent?.alpha=1
        }
    }
}

// A separate UIKit player viewport receives the native accessory material. Its frame is
// the complete travelling material (not only artwork), and the host is
// clipped until the animator reaches the expanded endpoint.
@MainActor private struct BellPlayerViewport<Content:View>:UIViewControllerRepresentable {
    let full:CGSize
    let dock:CGRect
    let progress:CGFloat
    let reduced:Bool
    let settled:Bool
    let target:Bool?
    let ticket:Int
    let onComplete:(Bool,Int)->Void
    let glassDonation:BellMiniGlassDonation
    let mini:AnyView
    @ViewBuilder let content:()->Content
    func makeUIViewController(context:Context)->Controller{Controller(content())}
    func updateUIViewController(_ c:Controller,context:Context){
        c.host.rootView=c.playerRoot(content());c.miniHost.rootView=mini
        c.update(full:full,dock:dock,progress:progress,reduced:reduced,settled:settled,target:target,ticket:ticket,donation:glassDonation,complete:onComplete)
    }
    static func dismantleUIViewController(_ controller:Controller,coordinator:()) {
        controller.detach()
    }
    final class Controller:UIViewController {
        let host:UIHostingController<AnyView>
        let backgroundTransition=BellPlayerBackgroundTransition()
        let miniHost=UIHostingController(rootView:AnyView(EmptyView()))
        let panel=UIView()
        var animator:UIViewPropertyAnimator?
        private var donation:BellMiniGlassDonation?
        var activeTicket:Int?
        var lastProgress:CGFloat=0
        private var activeFull:CGSize = .zero
        private var activeDock:CGRect = .zero
        private var activeReduced=false
        init(_ content:Content){
            host=UIHostingController(rootView:AnyView(EmptyView()))
            super.init(nibName:nil,bundle:nil)
            host.rootView=playerRoot(content)
        }
        func playerRoot(_ content:Content)->AnyView {
            AnyView(content.environment(\.bellPlayerBackgroundTransition,backgroundTransition))
        }
        @available(*,unavailable) required init?(coder:NSCoder){fatalError()}
        override func viewDidLoad(){
            super.viewDidLoad();view.backgroundColor = .clear
            panel.backgroundColor = .clear;panel.layer.cornerCurve = .continuous;view.addSubview(panel)
            addChild(host);host.safeAreaRegions=[];host.view.backgroundColor = .clear
            panel.addSubview(host.view);host.didMove(toParent:self)
            addChild(miniHost);miniHost.safeAreaRegions=[];miniHost.view.backgroundColor = .clear
            miniHost.view.isUserInteractionEnabled=false
            panel.addSubview(miniHost.view);miniHost.didMove(toParent:self)
        }
        override func viewDidAppear(_ animated:Bool){
            super.viewDidAppear(animated);donation?.refreshDestination(panel)
        }
        func detach() {
            activeTicket=nil
            if animator?.state == .active { animator?.stopAnimation(true) }
            donation?.end(in:panel);donation=nil
            animator=nil
            panel.layer.removeAllAnimations()
            if isViewLoaded {
                host.view.layer.removeAllAnimations()
                miniHost.view.layer.removeAllAnimations()
            }
        }
        func update(full:CGSize,dock:CGRect,progress:CGFloat,reduced:Bool,settled:Bool,target:Bool?,ticket:Int,donation:BellMiniGlassDonation,complete:@escaping (Bool,Int)->Void){
            guard full.width>0,full.height>0 else{return}
            loadViewIfNeeded()
            if self.donation !== donation {self.donation?.end(in:panel);self.donation=donation}
            if !reduced && !settled && (progress>0 || target != nil) { donation.begin(in:panel) } else { donation.end(in:panel) }
            view.cornerConfiguration = .uniformCorners(radius:.containerConcentric(minimum:0))
            func layout(_ t:CGFloat) {
                let f=reduced ? CGRect(origin:.zero,size:full) : CGRect(
                    x:dock.minX*(1-t),y:dock.minY*(1-t),
                    width:dock.width+(full.width-dock.width)*t,height:dock.height+(full.height-dock.height)*t)
                panel.frame=f
                // The system resolves the actual window silhouette through the
                // public concentric radius configuration, no device lookup.
                let radius=view.effectiveRadius(corner:.allCorners)
                let corner=reduced ? 0 : dock.height/2*(1-t)+radius*t
                panel.layer.cornerRadius=corner
                panel.cornerConfiguration = .uniformCorners(radius:.fixed(corner))
                host.view.transform = .identity
                host.view.bounds=CGRect(origin:.zero,size:full)
                let scale=reduced ? 1 : f.width/full.width
                host.view.center=CGPoint(x:f.width/2,y:full.height*scale/2)
                host.view.transform=CGAffineTransform(scaleX:scale,y:scale)
                // The native effect-containing player must stay fully opaque.
                host.view.alpha=1
                backgroundTransition.setProgress(t)
                // Freeze the actual native accessory content proposal. Reflow
                // from the expanding glass width used to enlarge/spread its icons.
                // The departing content shrinks in the travelling surface's
                // coordinate space, with its logical position/host unchanged.
                miniHost.view.transform = .identity
                miniHost.view.bounds=CGRect(origin:.zero,size:dock.size)
                miniHost.view.center=CGPoint(x:f.width/2,y:dock.height/2)
                let departingScale=max(0,1-t)
                miniHost.view.transform=reduced ? .identity:CGAffineTransform(scaleX:departingScale,y:departingScale)
                miniHost.view.alpha=reduced ? 0 : max(0,1-2*t)

            }
            if let target {
                if activeTicket == ticket {
                    guard full != activeFull || dock != activeDock || reduced != activeReduced else{return}
                    // A layout change during settling invalidates its captured
                    // target. Read the presentation geometry against the
                    // previous layout, then settle from the same fraction
                    // toward the actual, newly measured accessory.
                    let f=panel.layer.presentation()?.frame ?? panel.frame
                    let dx=activeFull.width-activeDock.width
                    let dy=activeFull.height-activeDock.height
                    if !activeReduced && (abs(dx)>1 || abs(dy)>1) {
                        lastProgress=abs(dx)>abs(dy) ? (f.width-activeDock.width)/dx : (f.height-activeDock.height)/dy
                    } else if let animator {
                        let end:CGFloat=target ? 1 : 0
                        lastProgress += (end-lastProgress)*animator.fractionComplete
                    }
                    lastProgress=min(1,max(0,lastProgress))
                }
                animator?.stopAnimation(true);activeTicket=ticket
                activeFull=full;activeDock=dock;activeReduced=reduced
                panel.clipsToBounds=true
                miniHost.view.isHidden=reduced;host.view.isHidden=false
                layout(lastProgress)
                host.view.layoutIfNeeded()
                let next:CGFloat=target ? 1 : 0
                let animator=UIViewPropertyAnimator(duration:reduced ? 0.15 : 0.42,curve:.easeInOut){layout(next)}
                self.animator=animator
                animator.addCompletion{[weak self] status in
                    guard let self,self.activeTicket==ticket,status == .end else{return}
                    self.lastProgress=next;self.activeTicket=nil;self.animator=nil
                    self.donation?.end(in:self.panel)
                    self.miniHost.view.isHidden=true
                    if target{self.panel.clipsToBounds=false}
                    else {self.host.view.isHidden=true}
                    complete(target,ticket)
                }
                animator.startAnimation()
            } else if activeTicket==nil {
                panel.clipsToBounds = !settled
                host.view.isHidden = !reduced && progress == 0
                miniHost.view.isHidden=reduced || settled || progress == 0
                layout(progress);lastProgress=progress
            }
        }
    }
}

// The opaque native player controls and their vibrancy stay in the foreground;
// the separate background plane alone follows the viewport animator's alpha.
@MainActor final class BellPlayerBackgroundTransition {
    private weak var plane:UIView?
    private var progress:CGFloat=0
    func attach(_ view:UIView) {
        guard plane !== view else{return}
        plane=view;view.alpha=progress
    }
    func setProgress(_ value:CGFloat) {
        progress=min(1,max(0,value))
        plane?.alpha=progress
    }
}
private struct BellPlayerBackgroundTransitionKey:EnvironmentKey {
    static let defaultValue:BellPlayerBackgroundTransition?=nil
}
extension EnvironmentValues {
    var bellPlayerBackgroundTransition:BellPlayerBackgroundTransition? {
        get {self[BellPlayerBackgroundTransitionKey.self]}
        set {self[BellPlayerBackgroundTransitionKey.self]=newValue}
    }
}
