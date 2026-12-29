// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio

enum BellPlayerPanel: Hashable { case cover, lyrics, queue }

/// Native queue sends its actual playing-header boundary minus content offset
/// (Music 24B156, 0x1002f023c). The parent owns the real artwork, text and actions.
/// Keep the scroll callback out of SwiftUI State; the collection drives UIKit.
struct BellQueueHeaderPlacement: Sendable {
    var height:CGFloat=0
    var historyFooterBase:CGFloat=20
    var onOffset:@MainActor @Sendable (CGFloat)->Void={_ in}
    var onSettled:@MainActor @Sendable ()->Void={}
}
private struct BellQueueHeaderPlacementKey:EnvironmentKey {
    static let defaultValue=BellQueueHeaderPlacement()
}
extension EnvironmentValues {
    var bellQueueHeaderPlacement:BellQueueHeaderPlacement {
        get {self[BellQueueHeaderPlacementKey.self]}
        set {self[BellQueueHeaderPlacementKey.self]=newValue}
    }
}

/// Transparent areas let the actual collection underneath receive gestures.
@MainActor private final class PlayerPassthroughView:UIView {
    override func hitTest(_ point:CGPoint,with event:UIEvent?)->UIView? {
        let hit=super.hitTest(point,with:event)
        return hit === self ? nil:hit
    }
}

/// The shell owns the interactive presentation. The page owns its mesh, native
/// controls, artwork and exactly one live lyrics/queue child at a time.
@MainActor
struct BellNowPlaying: View {
    let model: BellModel
    let bottomInset: CGFloat
    let onClose: () -> Void
    let pullDown: (CGFloat) -> Void
    let finishDown: (CGFloat,CGFloat) -> Void
    let onArtworkFrame: (CGRect) -> Void
    let hideArtwork: Bool
    @State private var selectionSource = BellMeshSelectionSource()
    @State private var section: BellPlayerPanel
    @State private var present = false
    @State private var sheetOpen = false
    @State private var devices = false
    @State private var listeningSheet = false
    @State private var systemRoutes = false
    @State private var routeAnchor = CGRect.zero
    @State private var routeViewport = CGRect.zero
    @State private var routeGeneration: UInt = 0
    @State private var systemRouteName = ""
    @State private var immersive = false
    @State private var lyricReady = false
    @State private var lyricBrowsing = false
    @State private var shareableTrack: String?
    @State private var touchRevision: UInt = 0
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.bellOpenPlayerCatalogDetail) private var detail
    @Environment(\.locale) private var locale
    @Environment(\.layoutDirection) private var direction
    @Environment(\.bellPlayerBackgroundTransition) private var backgroundTransition
    init(model: BellModel, initialPanel: BellPlayerPanel = .cover, bottomInset: CGFloat, onClose: @escaping () -> Void,
         pullDown: @escaping (CGFloat) -> Void, finishDown: @escaping (CGFloat,CGFloat) -> Void,
         onArtworkFrame: @escaping (CGRect) -> Void, hideArtwork: Bool) {
        self.model=model; self.bottomInset=bottomInset; self.onClose=onClose
        self.pullDown=pullDown; self.finishDown=finishDown; self.onArtworkFrame=onArtworkFrame; self.hideArtwork=hideArtwork
        _section=State(initialValue: initialPanel == .lyrics && !model.supportsLyrics ? .cover : initialPanel)
    }
    private var unobscured: Bool { present && !sheetOpen && !devices && !systemRoutes && !listeningSheet }
    private func select(_ new: BellPlayerPanel) {
        guard section != new else { return }
        section=new; lyricReady=false; lyricBrowsing=false; immersive=false; touchRevision &+= 1
    }
    private var routeAnimation: Animation? {
        reduced ? nil : .spring(response:0.3,dampingFraction:0.8)
    }
    private func openRoute(_ frame: CGRect, viewport: CGRect) {
        guard !frame.isEmpty, !viewport.isEmpty, !devices else { return }
        routeGeneration &+= 1
        routeAnchor=frame; routeViewport=viewport
        withAnimation(routeAnimation) { devices=true }
    }
    private func closeRoute(groups: Bool = false) {
        guard devices else { return }
        routeGeneration &+= 1
        let generation=routeGeneration, epoch=model.accountEpoch
        withAnimation(routeAnimation,completionCriteria:.logicallyComplete) {
            devices=false
        } completion: {
            guard routeGeneration==generation else{return}
            routeAnchor = .zero; routeViewport = .zero
            if groups && present && epoch==model.accountEpoch && BellDeviceRouteCapabilities.supportsListening(model) { listeningSheet=true }
        }
    }
    var body: some View {
        GeometryReader { proxy in
            let wide=PlayerLayoutKind(size:proxy.size).extended
            let minimal=section == .lyrics && immersive && !wide && !voiceOver && !typeSize.isAccessibilitySize
            ZStack {
                nativeSurface(wide:wide,minimal:minimal)
                    .accessibilityHidden(devices).allowsHitTesting(!devices)
                if devices {
                    // The hosting shell disables safeAreaRegions. The same UIKit
                    // viewport that supplies the trigger rect avoids the cutout.
                    BellDevicePopup(model:model,anchor:routeAnchor,viewport:routeViewport,
                        centerHorizontally:PlayerLayoutKind(size:proxy.size) != .regularExtended,
                        dismiss:{closeRoute()},onSystemPresentation:{systemRoutes=$0},
                        onOpenGroups:{closeRoute(groups:true)})
                        .zIndex(1)
                }
            }
            .onChange(of:proxy.size) { _,_ in if devices {closeRoute()} }
            .task(id:IdleKey(eligible:unobscured && model.sceneActive && model.displayPlayback.status == .playing
                && section == .lyrics && lyricReady && !lyricBrowsing && !minimal && !wide && !voiceOver && !typeSize.isAccessibilitySize,
                interaction:touchRevision)) {
                guard unobscured, model.sceneActive, model.displayPlayback.status == .playing, section == .lyrics,
                      lyricReady, !lyricBrowsing, !minimal, !wide, !voiceOver, !typeSize.isAccessibilitySize else { return }
                do { try await Task.sleep(for:.milliseconds(3500)) } catch { return }
                if !Task.isCancelled { immersive=true }
            }
        }
        .environment(\.colorScheme,.dark)
        .tint(.primary)
        .bellSheet(isPresented:$listeningSheet) { BellListeningSheet(model:model).bellModal(.expandable) }
        .task(id:BellPlaybackContactOwner(model)) {
            shareableTrack=nil
            guard model.supportsLyrics, let song=model.displayItem else {return}
            let owner=BellPlaybackContactOwner(model)
            let doc=try? await model.lyrics(for:song,translation:nil)
            if !Task.isCancelled, owner==BellPlaybackContactOwner(model),
               doc?.lines.contains(where:{ !$0.text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty }) == true { shareableTrack=song.id }
        }
        .onAppear { present=true;refreshSystemRoute() }
        .onReceive(NotificationCenter.default.publisher(for:AVAudioSession.routeChangeNotification)) { _ in refreshSystemRoute() }
        .onDisappear {
            present=false; sheetOpen=false; routeGeneration &+= 1
            routeAnchor = .zero; routeViewport = .zero; devices=false; systemRoutes=false
        }
        .onChange(of:model.accountEpoch) { _,_ in onClose() }
        .accessibilityAction(.escape) { if devices { closeRoute() } else { onClose() } }
    }
    private func refreshSystemRoute() {
        let output=AVAudioSession.sharedInstance().currentRoute.outputs.first
        switch output?.portType {
        case .builtInSpeaker,.builtInReceiver,nil:systemRouteName=UIDevice.current.name
        default:systemRouteName=output?.portName ?? ""
        }
    }
    private struct IdleKey: Equatable { let eligible:Bool; let interaction:UInt }

    private func hosted<V:View>(_ view:V) -> AnyView {
        AnyView(view.environment(\.locale,locale).environment(\.layoutDirection,direction)
            .environment(\.colorScheme,.dark).tint(.primary).environment(\.dynamicTypeSize,typeSize)
            .environment(\.bellOpenLyrics,{ select(.lyrics) }).environment(\.bellOpenPlayerCatalogDetail,detail))
    }
    private func nativeSurface(wide:Bool,minimal:Bool) -> some View {
        let song=model.displayItem
        let state=model.displayPlayback
        let owner=BellPlaybackContactOwner(model)
        let h=PlayerNativeState(item:song, artwork:model.displayArtworkResolved ? model.currentArtworkImage : nil,
            overlap:model.displayOverlapItem?.id != song?.id ? model.displayOverlapArtwork : nil,
            fraction:model.displayOverlapProgress.map { CGFloat($0) } ?? 0,
            playing:state.status == .playing, paused:state.status == .paused || state.status == .pausing,
            failed:state.status == .failed, previous:model.displayCanPrevious, next:model.displayCanNext,
            favorite:song.map {model.favorite($0)} ?? false, lyrics:model.supportsLyrics,
            volume:model.remoteTargetID == nil || model.outputDevice?.volume != nil,
            tablet:UIDevice.current.userInterfaceIdiom == .pad && model.remoteTargetID == nil,
            routeTitle:model.outputDevice?.name ?? (model.remoteTargetID == nil ? systemRouteName:""),
            showsServerDevices:model.remote.canDiscover || model.remoteTargetID != nil || BellDeviceRouteCapabilities.supportsListening(model),
            serverSelected:model.remoteTargetID != nil, serverName:model.outputDevice?.name,
            shuffle:model.queueShuffle,repeatMode:model.queueRepeat,
            wide:wide, large:typeSize.isAccessibilitySize, reduced:reduced, minimal:minimal,
            hideCover:hideArtwork, panel:section, bottomInset:bottomInset,
            dynamicBackground:model.appliedSettings["player.dynamicBackground"] != "false",
            queueOwner:owner.scope,queueCollectionAvailable:section == .queue && song != nil &&
                (model.remoteTargetID == nil || model.outputDevice != nil))
        let panel:AnyView?
        if let song, section == .lyrics {
            panel=hosted(BellLyricsView(model:model,item:song,widePanel:wide,tabletControls:wide || UIDevice.current.userInterfaceIdiom == .pad,
                hideControls:minimal,selectionSource:selectionSource,onSharePresentation:{sheetOpen=$0},onLyricsAvailable:{lyricReady=$0},
                onInteraction:{ immersive=false; touchRevision &+= 1 },
                onBrowsingChanged:{ browsing in
                    lyricBrowsing=browsing; immersive=false; touchRevision &+= 1
                },toggleChrome:{ if !wide && !voiceOver { immersive.toggle(); touchRevision &+= 1 } })
                .id(owner))
        } else if song != nil, section == .queue {
            if let device=model.outputDevice { panel=hosted(BellRemoteQueueView(model:model,device:device,tablet:wide)) }
            else if model.remoteTargetID != nil { panel=hosted(Text("Device Unavailable").foregroundStyle(.secondary)) }
            else { panel=hosted(BellQueueView(model:model,tablet:wide,onSheet:{sheetOpen=$0})) }
        } else { panel=nil }
        let backdrop=hosted(ZStack {
            Color(red:0.145,green:0.145,blue:0.153)
            if let song {background(song)}
        }.ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true))
        return PlayerNativeSurface(state:h, panel:panel,background:backdrop,backgroundTransition:backgroundTransition, systemPresentation:{systemRoutes=$0},
            menu:song.map { s in hosted(BellTrackMenu(model:model,item:s,meshSource:selectionSource,onSheet:{sheetOpen=$0},
                        hasShareableLyrics:shareableTrack == s.id).foregroundStyle(.white)) },
            timeline:song.map { hosted(BellTimeline(model:model,song:$0).id(owner)) },
            volume:song != nil && h.volume ? hosted(BellPlayerVolume(model:model,animatedBackground:h.dynamicBackground && !reduceTransparency).id(model.remoteTargetID)) : nil,
            action:{ action,frame,viewport in
                touchRevision &+= 1
                switch action {
                case .grip:onClose()
                case .cover:select(.cover)
                case .previous:if model.displayCanPrevious { model.step(-1) }
                case .play:if model.displayPlayback.status == .failed { model.resume() } else { model.toggle() }
                case .next:if model.displayCanNext { model.step(1) }
                case .favorite:if let s=model.displayItem { Task {await model.toggleFavorite(s)} }
                case .lyrics:if model.supportsLyrics { select(section == .lyrics ? .cover:.lyrics) }
                case .route:openRoute(frame,viewport:viewport)
                case .queue:select(section == .queue ? .cover:.queue)
                case .shuffle:if model.remoteTargetID == nil {model.toggleShuffle()}
                case .repeatMode:if model.remoteTargetID == nil {model.cycleRepeat()}
                }
            },drag:pullDown,finish:finishDown,artFrame:onArtworkFrame,locale:locale,direction:direction)
    }
    @ViewBuilder private func background(_ song:Item) -> some View {
        let art=model.meshItem ?? song, cover=model.meshArtwork?.cgImage
        Group {
            if model.appliedSettings["player.dynamicBackground"] != "false" {
                BellMeshMetalBackground(selectionSource:selectionSource,identity:"\(model.accountEpoch):\(art.id):\(art.artworkKey ?? "")",
                    cover:cover,coverResolved:model.meshArtworkResolved,visible:unobscured,foreground:model.sceneActive,
                    playing:model.displayPlayback.status == .playing,lyrics:section == .lyrics,
                    reactive:model.remoteTargetID == nil && model.appliedSettings["player.audioReactiveBackground"] == "true",
                    reduceMotion:reduced,mix:model.meshProgress,readSpectrum:{await model.readNowPlayingSpectrum()},
                    cancelSpectrum:{model.cancelNowPlayingSpectrum()})
            } else { BellStaticPlayerBackground(model:model,item:art,cover:cover,visible:unobscured && model.sceneActive) }
        }.ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
    }
}

// 24B156 Music layout discriminators and constants, 0x1006bc89c and 0x1005eb9c8.
private enum PlayerLayoutKind:Int {
    case compact,compactExtended,regular,regularExtended
    init(size:CGSize) {
        let w=size.width,h=size.height,ratio=w/max(1,h)
        if w>=852 && h<=600 && ratio>=2 { self = .compactExtended }
        else if ratio>=1.25 { self = h>=669 ? .regularExtended:.compactExtended }
        else { self = h>=w && w>600 && h>=1000 ? .regular:.compact }
    }
    var extended:Bool { self == .compactExtended || self == .regularExtended }
    var lateral:CGFloat { [32,38,78,52][rawValue] }
    var transportMin:CGFloat { [110,95,130,110][rawValue] }
    var transportMax:CGFloat { [200,140,200,140][rawValue] }
    var footMargin:CGFloat { [13,12,14,14][rawValue] }
    var volumeMargin:CGFloat { [36,86,50,32][rawValue] }
    var artSpacing:CGFloat { [22,23,36,16][rawValue] }
    var metadataSpacing:CGFloat { [32,32,32,25][rawValue] }
    func grabberSpacing(safeTop:CGFloat)->CGFloat {
        self == .compact ? (safeTop>20 ? 7:12) : (self == .compactExtended ? 7:12)
    }
    func transportSide(height:CGFloat,large:Bool)->CGFloat {
        large ? 50 : (self == .compact && height<=754 ? 32:40)
    }
}
// Content presentation and window geometry change independently.
private enum PlayerMode {
    case regular,collapsed,collapsedExtended,compactSplitView,splitView
    init(kind:PlayerLayoutKind, panel:Bool, immersive:Bool, wide:Bool) {
        if !panel { self = .regular }
        else if wide {self = kind == .compactExtended ? .compactSplitView:.splitView}
        else {self = immersive ? .collapsedExtended:.collapsed}
    }
    var collapsed:Bool { self == .collapsed || self == .collapsedExtended }
}
private enum PlayerAction:Hashable { case grip,cover,previous,play,next,favorite,lyrics,route,queue,shuffle,repeatMode }
private struct PlayerNativeState {
    let item:Item?, artwork:UIImage?, overlap:UIImage?, fraction:CGFloat
    let playing:Bool, paused:Bool, failed:Bool, previous:Bool, next:Bool, favorite:Bool, lyrics:Bool, volume:Bool
    let tablet:Bool, routeTitle:String, showsServerDevices:Bool, serverSelected:Bool, serverName:String?
    let shuffle:Bool, repeatMode:Queue.Repeat
    let wide:Bool, large:Bool, reduced:Bool, minimal:Bool, hideCover:Bool, panel:BellPlayerPanel, bottomInset:CGFloat
    let dynamicBackground:Bool
    let queueOwner:BellPlaybackContactOwner.Scope, queueCollectionAvailable:Bool
}
@MainActor private struct PlayerNativeSurface:UIViewControllerRepresentable {
    let state:PlayerNativeState
    let panel:AnyView?
    let background:AnyView
    let backgroundTransition:BellPlayerBackgroundTransition?
    let systemPresentation:(Bool)->Void
    let menu:AnyView?, timeline:AnyView?, volume:AnyView?
    let action:(PlayerAction,CGRect,CGRect)->Void, drag:(CGFloat)->Void, finish:(CGFloat,CGFloat)->Void, artFrame:(CGRect)->Void
    let locale:Locale
    let direction:LayoutDirection
    func makeUIViewController(context:Context) -> PlayerSceneController { PlayerSceneController() }
    func updateUIViewController(_ vc:PlayerSceneController,context:Context) { vc.update(self) }
    static func dismantleUIViewController(_ vc:PlayerSceneController,coordinator:()) { vc.detach() }
}

/// Controls sit in front of the moving mesh. Importantly the artwork, queue
/// and lyrics are not inside a masked or opacity-replaced effects view.
@MainActor private final class PlayerSceneController:UIViewController,UIGestureRecognizerDelegate,UIScrollViewDelegate {
    private let scroll=UIScrollView(), plane=UIView()
    private let backgroundHost=UIHostingController(rootView:AnyView(EmptyView()))
    private let chrome=PlayerControlsController()
    private let artwork=PlayerArtworkController()
    private enum Slot:Hashable {case timeline,volume,menu,panel}
    private var hosts:[Slot:UIHostingController<AnyView>]=[:]
    private var lyricMargins = EdgeInsets()
    private let queueHeaderClip=PlayerPassthroughView(),queueHeaderPlane=PlayerPassthroughView()
    private var queueHeaderHeight:CGFloat=0,queueHistoryFooterBase:CGFloat=20,queueHeaderOffset:CGFloat=0
    private var queueHeaderGeneration:UInt=0
    private var queueHeaderActive=false,queueHeaderMovesArtwork=false
    private var artworkCollapsed=false
    private var source:PlayerNativeSurface?
    private var lastArt:CGRect = .null
    private var reportGeneration=0
    private var animator:UIViewPropertyAnimator?
    private var pan:UIPanGestureRecognizer!
    override func loadView() {
        view=UIView(); view.backgroundColor = .clear; view.isOpaque=false; overrideUserInterfaceStyle = .dark
        scroll.contentInsetAdjustmentBehavior = .never; scroll.showsVerticalScrollIndicator=false
        // The accessibility scroll plane has no toolbar at its top edge.
        // Its full-screen Mesh must remain visible behind the status bar.
        scroll.topEdgeEffect.isHidden=true
        scroll.delaysContentTouches=false; scroll.backgroundColor = .clear; scroll.isOpaque=false
        scroll.delegate=self
        plane.backgroundColor = .clear; plane.isOpaque=false
        view.addSubview(scroll); scroll.addSubview(plane)
        // Same native composition plane as the transparent chrome: PlusL
        // can see the actual moving mesh rather than an isolated sibling host.
        backgroundHost.safeAreaRegions=[]
        backgroundHost.view.backgroundColor = .clear; backgroundHost.view.isOpaque=false
        backgroundHost.view.isUserInteractionEnabled=false
        backgroundHost.view.accessibilityElementsHidden=true
        mount(backgroundHost)
        mount(chrome); mount(artwork)
        queueHeaderClip.backgroundColor = .clear;queueHeaderClip.clipsToBounds=true;queueHeaderClip.isHidden=true
        queueHeaderPlane.backgroundColor = .clear;queueHeaderClip.addSubview(queueHeaderPlane);plane.addSubview(queueHeaderClip)
        chrome.send={ [weak self] action, button in
            guard let self,let source=self.source else{return}
            let local = self.view.safeAreaLayoutGuide.layoutFrame.intersection(self.view.bounds)
            let windowSafe = self.view.window.map {
                self.view.convert($0.safeAreaLayoutGuide.layoutFrame,from:$0).intersection(self.view.bounds)
            }
            let visible = windowSafe.flatMap { $0.isEmpty ? nil : $0 } ?? (local.isEmpty ? self.view.bounds : local)
            if action == .grip {self.reportArtworkFrame(immediate:true)}
            source.action(action,button.convert(button.bounds,to:self.view),visible)
        }
        artwork.tap={ [weak self] in self?.source?.action(.cover,.zero,.zero) }
        pan=UIPanGestureRecognizer(target:self,action:#selector(dragGrip(_:)))
        pan.delegate=self; chrome.grip.addGestureRecognizer(pan)
        let artPan=UIPanGestureRecognizer(target:self,action:#selector(dragGrip(_:)))
        artPan.delegate=self;artwork.view.addGestureRecognizer(artPan)
    }
    private func mount(_ child:UIViewController) {
        addChild(child); plane.addSubview(child.view); child.didMove(toParent:self)
    }
    private func set(_ slot:Slot,_ content:AnyView?) {
        guard let content else {
            if let h=hosts.removeValue(forKey:slot) {
                h.willMove(toParent:nil); h.view.removeFromSuperview(); h.removeFromParent()
            }; return
        }
        let payload:AnyView
        if slot == .panel {
            let generation=queueHeaderGeneration
            let placement=BellQueueHeaderPlacement(height:queueHeaderHeight,historyFooterBase:queueHistoryFooterBase,
                onOffset:{ [weak self] offset in self?.applyQueueOffset(offset,generation:generation) },
                onSettled:{ [weak self] in
                    guard let self,self.queueHeaderGeneration==generation,self.queueHeaderActive else{return}
                    self.reportArtworkFrame(immediate:false)
                })
            payload=AnyView(content.environment(\.bellLyricMargins,lyricMargins).environment(\.bellQueueHeaderPlacement,placement))
        } else {payload=content}
        if let host=hosts[slot] { host.rootView=payload }
        else {
            let host=UIHostingController(rootView:payload)
            host.safeAreaRegions=[]; host.view.isOpaque=false; host.view.backgroundColor = .clear
            hosts[slot]=host; mount(host)
        }
    }
    func update(_ fresh:PlayerNativeSurface) {
        loadViewIfNeeded()
        let old=source?.state
        let directionChanged=source?.direction != fresh.direction
        if old?.panel != fresh.state.panel || old?.queueOwner != fresh.state.queueOwner ||
            old?.queueCollectionAvailable != fresh.state.queueCollectionAvailable || old?.wide != fresh.state.wide {
            queueHeaderGeneration &+= 1;queueHeaderOffset=0
            queueHeaderHeight=0
        }
        source=fresh
        backgroundHost.rootView=fresh.background
        if let transition=fresh.backgroundTransition {transition.attach(backgroundHost.view)}
        else {backgroundHost.view.alpha=1}
        view.semanticContentAttribute=fresh.direction == .rightToLeft ? .forceRightToLeft:.forceLeftToRight
        chrome.update(fresh.state,locale:fresh.locale,direction:fresh.direction,systemPresentation:fresh.systemPresentation); artwork.update(fresh.state,locale:fresh.locale)
        set(.menu,fresh.menu); set(.timeline,fresh.timeline); set(.volume,fresh.volume); set(.panel,fresh.panel)
        let filter:String?=fresh.state.dynamicBackground && !UIAccessibility.isReduceTransparencyEnabled ? "plusL":nil
        for slot in [Slot.timeline,.volume] {
            if let layer=hosts[slot]?.view.layer,(layer.compositingFilter as? String) != filter {
                layer.compositingFilter=filter
            }
        }
        let changes=old.map { $0.panel != fresh.state.panel || $0.minimal != fresh.state.minimal || $0.wide != fresh.state.wide } ?? false
        view.setNeedsLayout()
        if (changes || directionChanged) && !fresh.state.reduced && view.window != nil {
            if let a=animator, a.state == .active { a.stopAnimation(false); a.finishAnimation(at:.current) }
            let a=UIViewPropertyAnimator(duration:0.3,controlPoint1:CGPoint(x:0.42,y:0),controlPoint2:CGPoint(x:0.58,y:1),animations:{[weak self] in self?.view.layoutIfNeeded()})
            animator=a; a.startAnimation()
        }
    }
    func detach() {
        reportGeneration &+= 1;queueHeaderGeneration &+= 1;queueHeaderActive=false
        animator?.stopAnimation(true); animator=nil
        for slot in Array(hosts.keys) {set(slot,nil)}
        backgroundHost.rootView=AnyView(EmptyView())
        scroll.delegate=nil
        source=nil; chrome.send=nil; artwork.tap=nil
    }
    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        guard scrollView === scroll else{return}
        backgroundHost.view.frame.origin=scroll.contentOffset
    }
    func gestureRecognizerShouldBegin(_ gestureRecognizer:UIGestureRecognizer)->Bool {
        guard let g=gestureRecognizer as? UIPanGestureRecognizer,!UIAccessibility.isVoiceOverRunning else {return false}
        let v=g.velocity(in:view); return v.y>abs(v.x)
    }
    @objc private func dragGrip(_ g:UIPanGestureRecognizer) {
        guard let source else{return}
        let d=max(0,g.translation(in:view.window).y)
        switch g.state {
        case .began:reportArtworkFrame(immediate:true);source.drag(d)
        case .changed:source.drag(d)
        case .ended:source.finish(d,max(0,d+g.velocity(in:view.window).y*0.18))
        case .cancelled,.failed:source.finish(0,0)
        default:break
        }
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        guard let input=source else{return}
        let s=input.state, w=view.bounds.width, height=view.bounds.height
        guard w>0,height>0 else{return}
        let kind=PlayerLayoutKind(size:view.bounds.size)
        // 24B156 uses actual bar-region geometry. The SDK26.4 public
        // fallback must combine the hosting view AND window safe areas:
        // the player host disables safeAreaRegions, especially in landscape.
        let local=view.safeAreaInsets
        let localGuide=view.safeAreaLayoutGuide.layoutFrame
        let windowGuide=view.window.map {
            view.convert($0.safeAreaLayoutGuide.layoutFrame,from:$0).intersection(view.bounds)
        }
        let safeFrame=kind == .compact ? localGuide:(windowGuide.flatMap {$0.isEmpty ? nil:$0} ?? localGuide)
        let safe=kind == .compact ? local:UIEdgeInsets(top:max(local.top,safeFrame.isEmpty ? 0:safeFrame.minY),
            left:max(local.left,safeFrame.isEmpty ? 0:safeFrame.minX),
            bottom:max(local.bottom,safeFrame.isEmpty ? 0:height-safeFrame.maxY),
            right:max(local.right,safeFrame.isEmpty ? 0:w-safeFrame.maxX))
        let top=max(8,safeFrame.minY,safe.top)
        let bottom=max(8,safeFrame.isEmpty ? safe.bottom:height-safeFrame.maxY,safe.bottom,s.bottomInset)
        let left=kind == .compactExtended ? (safe.left>0 ? safe.left+14:38):max(kind.lateral,safe.left)
        let right=kind == .compactExtended ? (safe.right>0 ? safe.right+14:38):max(kind.lateral,safe.right)
        // Layout type comes from actual dimensions, not iPad idiom or
        // Dynamic Type. Accessibility increases the recovered 50pt transport
        // size independently of the compact/extended classification.
        let wide=kind.extended
        let has=s.item != nil
        let hasPanel=has && s.panel != .cover
        let rtl=input.direction == .rightToLeft
        let mode=PlayerMode(kind:kind,panel:hasPanel,immersive:s.minimal,wide:wide)
        let narrowLandscape=kind == .compactExtended
        let scale=max(1,view.traitCollection.displayScale)
        func pixel(_ x:CGFloat)->CGFloat { (x*scale).rounded()/scale }
        let gripY=top+kind.grabberSpacing(safeTop:safe.top)
        let artTop=gripY+4+kind.artSpacing
        let available=max(1,w-left-right)
        let availableColumns=max(1,available-48)
        let roomy=height>600 || w/height<2
        // 0x1001add60–0x1001ade00: only this compactExtended subset
        // collapses its artwork/title in the compact split mode.
        let collapsedCompactSplit=mode == .compactSplitView && roomy && w<=800
        let usesCompactHeader=mode.collapsed || collapsedCompactSplit
        let gripLeft=pixel((w-60)/2)
        let footerH:CGFloat=38
        let footY=height-bottom-kind.footMargin-footerH
        let provisional=height-artTop-(roomy ? height-footY+kind.artSpacing:artTop)
        let landscapeControl=min(availableColumns,max(min(230,availableColumns),
            max(availableColumns*0.5,availableColumns-provisional)))
        let landscapeArt=max(1,availableColumns-landscapeControl)
        let colWidth:CGFloat = {
            if narrowLandscape {return landscapeControl}
            if kind == .regularExtended {return max(1,available-(w-gripLeft))}
            return available
        }()
        func mirror(_ x:CGFloat,_ width:CGFloat)->CGFloat {rtl ? w-x-width:x}
        let colLeft:CGFloat = {
            // 0x1001ac968–0x1001acab8: compactExtended always has
            // the same trailing controls column, even in mode 3. Its
            // transport controls fade out when opening lyrics/queue below.
            if narrowLandscape {return mirror(left+landscapeArt+48,colWidth)}
            if mode == .splitView {return mirror(left,colWidth)}
            return pixel((w-colWidth)/2)
        }()
        func measured(_ slot:Slot)->CGFloat {
            guard let host=hosts[slot] else{return 0}
            let value=host.sizeThatFits(in:CGSize(width:colWidth,height:.greatestFiniteMagnitude)).height
            return value.isFinite && value>0 ? pixel(value):0
        }
        let timeHeight=measured(.timeline),volumeHeight=measured(.volume)
        // Solve the shared playback controls with the regular metadata metrics.
        // Music 24B156 applies the collapsed artwork/title frames afterwards
        // (0x1001ae9ac–0x1001aebe4); the lyric/queue pane takes the freed space.
        let regularMetadataHeight=chrome.measureRegularMetadata(width:colWidth)
        let metadataWidth:CGFloat=collapsedCompactSplit ? available:colWidth
        let metadataHeight=chrome.measureMetadata(width:metadataWidth,collapsed:usesCompactHeader)
        let transportSide=kind.transportSide(height:height,large:s.large)
        let routeTopMargin:CGFloat=(kind == .compact || kind == .compactExtended) && safe.bottom == 0 ? 2:6
        // Bell's accessibility layout preserves scroll reachability for the controls.
        let minHeight=artTop+72+35+regularMetadataHeight+timeHeight+kind.transportMin+kind.volumeMargin+footerH+kind.footMargin+bottom
        let h=s.large && has && !narrowLandscape ? max(height,minHeight+(mode.collapsed ? 160:0)):height
        scroll.frame=view.bounds;scroll.contentSize=CGSize(width:w,height:h)
        scroll.isScrollEnabled=h>height+1
        if !scroll.isScrollEnabled && scroll.contentOffset != .zero {scroll.contentOffset = .zero}
        plane.frame=CGRect(x:0,y:0,width:w,height:h)
        backgroundHost.view.frame=CGRect(origin:scroll.contentOffset,size:view.bounds.size)
        chrome.view.frame=plane.bounds
        var foot=CGRect(x:colLeft,y:h-bottom-kind.footMargin-footerH,width:colWidth,height:footerH)
        let region=CGRect(x:left,y:artTop,width:available,height:max(0,h-bottom-artTop))
        let localTrackY:CGFloat=10,trackH:CGFloat=7
        var bottomY=s.volume ? foot.minY-kind.volumeMargin:foot.minY
        var artSide=colWidth+(kind == .compact ? 16:0), artY=artTop
        var timeY=artTop+artSide+44+regularMetadataHeight+kind.metadataSpacing-localTrackY
        var titleY=artTop+artSide+44
        var artX=colLeft+(colWidth-artSide)/2
        if narrowLandscape {
            artSide=landscapeArt
            let centerY=roomy ? (gripY+4+foot.minY)/2:height/2
            artY=pixel(centerY-artSide/2);artX=mirror(left+48-kind.lateral,artSide)
            let side=colWidth<3*transportSide+132 ? min(34,colWidth/3):transportSide
            let spacing:CGFloat
            if roomy {
                spacing=40
                let used=regularMetadataHeight+30+2*trackH+2*spacing+side
                // UIKit exposes ascender/leading publicly, not the private _bodyLeading.
                let font=chrome.regularMetadataFont
                titleY=artY+(artSide-used)/2-abs(font.leading-font.ascender)/2
            } else {
                let used=regularMetadataHeight+2*trackH+footerH+side+66
                spacing=max(0,(artSide-used)/4.75)
                titleY=artY+spacing
            }
            timeY=titleY+regularMetadataHeight+0.75*spacing-localTrackY
            bottomY=timeY+localTrackY+trackH+2*spacing+side
        } else {
            // Left column in split view uses the same minimum/maximum transport solver.
            if bottomY-(timeY+timeHeight)<kind.transportMin {
                timeY=bottomY-kind.transportMin-timeHeight
                let deficit=artY+artSide+regularMetadataHeight+35-timeY
                if deficit>0 {artSide=max(1,artSide-deficit)}
                let base=artY+artSide
                titleY=pixel((base+timeY+timeHeight-regularMetadataHeight)/2)
            }
            if bottomY-(timeY+localTrackY+trackH)>kind.transportMax {
                timeY=bottomY-kind.transportMax-localTrackY-trackH
                titleY=timeY+localTrackY-kind.metadataSpacing-regularMetadataHeight
                artY=pixel((artTop+titleY-artSide)/2)
            }
            artX=pixel(colLeft+(colWidth-artSide)/2)
        }
        // Store the full artwork before the final collapsed metadata stage.
        // 0x1001ae9ac–0x1001aebe4 uses the original rectangle again for
        // compact split content and its bottom button group.
        let originalArt=CGRect(x:artX,y:artY,width:artSide,height:artSide)
        if narrowLandscape {
            // 0x1001add10–0x1001adee0: tall/narrow uses the union of the
            // artwork and time control spans; flat/wide uses the time column
            // and aligns the button group to the original artwork's bottom.
            if roomy {
                let x=min(originalArt.minX,colLeft)
                foot=CGRect(x:x,y:h-bottom-kind.footMargin-footerH,
                    width:max(originalArt.maxX,colLeft+colWidth)-x,height:footerH)
            } else {
                foot=CGRect(x:colLeft,y:originalArt.maxY-footerH,width:colWidth,height:footerH)
            }
        }
        // When compact split does not collapse, the native mode moves only
        // metadata (not artwork) to its content container (0x1001be1cc).
        let metadataInQueuePane=usesCompactHeader || mode == .compactSplitView
        let movingQueueHeader=s.queueCollectionAvailable && metadataInQueuePane
        let movingQueueArtwork=movingQueueHeader && usesCompactHeader
        let actualHeaderHeight:CGFloat=usesCompactHeader ? max(72,metadataHeight):max(44,metadataHeight)
        let headerHeight:CGFloat=movingQueueHeader ? actualHeaderHeight:0
        if usesCompactHeader {
            artSide=72
            artX=mirror(left,artSide)
            artY=artTop+(movingQueueHeader ? (headerHeight-artSide)/2:0)
            titleY=pixel(artY+(artSide-metadataHeight)/2)
        } else if mode == .compactSplitView {
            titleY=pixel(originalArt.minY+10+(actualHeaderHeight-metadataHeight)/2)
        }
        let art=CGRect(x:artX,y:artY,width:artSide,height:artSide)
        let vol=CGRect(x:colLeft,y:bottomY-(volumeHeight-trackH)/2,width:colWidth,height:volumeHeight)
        let time=CGRect(x:colLeft,y:timeY,width:colWidth,height:timeHeight)
        var transport=CGRect(x:colLeft,y:time.maxY,width:colWidth,height:max(0,bottomY-time.maxY))
        if narrowLandscape {
            transport.origin.y=timeY+localTrackY+trackH
            transport.size.height=max(0,bottomY-transport.minY)
        }
        var metadata=CGRect(x:colLeft,y:titleY,width:colWidth,height:metadataHeight)
        if usesCompactHeader {
            let edge=rtl ? (collapsedCompactSplit ? left:colLeft):art.maxX
            metadata=CGRect(x:edge,y:titleY,width:max(1,metadataWidth-artSide),height:metadataHeight)
        }
        let pane:CGRect
        if mode == .splitView {
            // 0x1001aecf4–0x1001aedd8: grabber-defined right pane; the
            // controls and artwork occupy the independently measured left column.
            let x=gripLeft;let width=max(1,w-x-52),y=region.minY+17
            pane=CGRect(x:mirror(x,width),y:y,width:width,height:max(1,foot.maxY-y))
        } else if mode == .compactSplitView {
            // 0x1001aee1c–0x1001aef18. Native metadata belongs to the
            // placeholder's beginning. Bell's lyric host is separate, so
            // reserve that exact header height; the queue reserves a real
            // spacer and drives the external header's scroll offset instead.
            let x=collapsedCompactSplit || rtl ? 0:originalArt.maxX
            let width=collapsedCompactSplit || !rtl ? max(1,w-x):max(1,originalArt.minX)
            let start=collapsedCompactSplit ? artTop:originalArt.minY+10
            let y=start+(movingQueueHeader ? 0:actualHeaderHeight)
            pane=CGRect(x:x,y:y,width:width,height:max(1,foot.minY-y))
        } else {
            // Keep the collapsed metadata header present when the lower controls hide.
            let y=artTop+(movingQueueHeader ? 0:72)
            pane=CGRect(x:0,y:y,width:w,height:max(1,(s.minimal ? h:time.minY)-y))
        }
        // Mode/viewport changes may reset the native collection marker. The
        // header is a real moving parent view, never a second song row.
        configureQueueHeader(active:movingQueueHeader,movesArtwork:movingQueueArtwork,viewport:pane)
        // 24B156 0x1001bec20–0x1001bf108: entering compact split (mode 3)
        // fades the time/volume/transport group to zero; leaving restores
        // it. Footer route/lyrics/queue aren't in that group. Preserve the
        // same transport geometry and the existing 0.3s layout animator.
        let hideTransport=mode == .compactSplitView
        chrome.layout(grip:CGRect(x:(w-100)/2,y:gripY-18,width:100,height:40),
                      metadata:metadata,transport:transport,footer:foot,has:has,minimal:s.minimal,hideTransport:hideTransport,
                      tablet:s.tablet && colWidth>=3*transportSide+132+2*73,
                      transportSide:transportSide,kind:kind,mode:mode,region:region,
                      routeTopMargin:routeTopMargin,empty:plane.bounds)
        artworkCollapsed=usesCompactHeader
        artwork.setCollapsedArtwork(usesCompactHeader)
        artwork.view.frame=art; artwork.view.isHidden = !has || s.hideCover
        hosts[.menu]?.view.frame=chrome.menuRect; hosts[.menu]?.view.isHidden = !has
        hosts[.timeline]?.view.frame=time
        hosts[.volume]?.view.frame=vol
        for slot in [Slot.timeline,.volume] {
            if let control=hosts[slot]?.view {
                control.isHidden=s.minimal
                control.alpha=hideTransport ? 0:1
                control.isUserInteractionEnabled = !hideTransport && !s.minimal
                control.accessibilityElementsHidden=hideTransport || s.minimal
            }
        }
        hosts[.panel]?.view.frame=pane
        if movingQueueHeader {plane.bringSubviewToFront(queueHeaderClip)}
        let footerBase:CGFloat=kind == .regularExtended ? 10:20
        let queuePlacementChanged=queueHeaderHeight != headerHeight || queueHistoryFooterBase != footerBase
        if queuePlacementChanged {queueHeaderHeight=headerHeight;queueHistoryFooterBase=footerBase}
        // Both native child controllers inherit the player's layout margins
        // (LyricsX 0x100f018ec–0x100f0194c; queue 0x1006c9a8c/0x1006c9b58,
        // 0x100301a90–0x100301abc). Only the remaining local inset belongs to
        // a split pane; compact/regular retain the actual adjusted bounds.
        let localLeft=max(0,left-pane.minX), localRight=max(0,pane.maxX-(w-right))
        let margins=EdgeInsets(top:0,leading:rtl ? localRight:localLeft,
                               bottom:0,trailing:rtl ? localLeft:localRight)
        let marginsChanged=lyricMargins != margins
        if marginsChanged {lyricMargins=margins}
        // Update the existing host once with both placement and margins. The
        // locale/direction are already supplied by update(_:) to this host.
        if let panel=input.panel,
           (s.panel == .lyrics && marginsChanged) || (s.panel == .queue && (marginsChanged || queuePlacementChanged)) {
            set(.panel,panel)
        }
        reportArtworkFrame(immediate:false)
    }
    private func reparent(_ child:UIView,to host:UIView) {
        guard child.superview !== host else{return}
        let frame=child.superview.map { $0.convert(child.frame,to:host) }
        host.addSubview(child)
        if let frame {child.frame=frame}
    }
    private func configureQueueHeader(active:Bool,movesArtwork:Bool,viewport:CGRect) {
        queueHeaderActive=active;queueHeaderMovesArtwork=movesArtwork
        if active {
            queueHeaderClip.frame=viewport
            queueHeaderClip.isHidden=false
            queueHeaderPlane.frame=CGRect(x:-viewport.minX,y:-viewport.minY+queueHeaderOffset,
                                          width:plane.bounds.width,height:plane.bounds.height)
            chrome.placeMetadata(in:queueHeaderPlane)
            reparent(artwork.view,to:movesArtwork ? queueHeaderPlane:plane)
            if let menu=hosts[.menu]?.view {reparent(menu,to:queueHeaderPlane)}
        } else {
            queueHeaderOffset=0;chrome.placeMetadata(in:nil)
            reparent(artwork.view,to:plane)
            if let menu=hosts[.menu]?.view {reparent(menu,to:plane)}
            queueHeaderClip.isHidden=true
        }
    }
    private func applyQueueOffset(_ offset:CGFloat,generation:UInt) {
        guard queueHeaderActive,queueHeaderGeneration==generation,offset.isFinite,
              queueHeaderOffset != offset else{return}
        queueHeaderOffset=offset
        // This is a native scroll displacement, not a new transition or a
        // SwiftUI update. Retain overscroll exactly; viewport clipping hides
        // the header above/below the visible queue.
        UIView.performWithoutAnimation {
            queueHeaderPlane.frame.origin.y = -queueHeaderClip.frame.minY+offset
        }
    }
    private func reportArtworkFrame(immediate:Bool) {
        guard let current=source?.state,current.item != nil else{return}
        let art=artwork.view.convert(artwork.view.bounds,to:plane)
        let shrink:CGFloat=current.paused && !artworkCollapsed ? art.width*0.075:0
        // A partially/fully clipped cover is not a valid full shared-element
        // origin. The MiniPlayer shell can close without a flying hidden cover.
        let displayedArt=queueHeaderMovesArtwork && !queueHeaderClip.frame.contains(art) ? CGRect.zero:art.insetBy(dx:shrink,dy:shrink)
        guard immediate || displayedArt != lastArt else{return}
        lastArt=displayedArt;reportGeneration &+= 1
        let generation=reportGeneration
        if immediate {source?.artFrame(displayedArt)}
        else {
            DispatchQueue.main.async { [weak self] in
                guard let self,self.reportGeneration==generation else{return}
                self.source?.artFrame(displayedArt)
            }
        }
    }
}

@MainActor private final class PlayerArtworkController:UIViewController {
    var tap:(()->Void)?
    private let shadow=UIView()
    private let face=UIControl(),placeholder=UIImageView(), art=UIImageView(), incoming=UIImageView()
    private var state:PlayerNativeState?
    private var collapsedArtwork=false
    override func loadView() {
        view=UIView(); view.backgroundColor = .clear; view.addSubview(shadow);shadow.backgroundColor = .clear; shadow.addSubview(face)
        face.backgroundColor=UIColor.white.withAlphaComponent(0.12)
        face.layer.cornerCurve = .continuous; face.layer.cornerRadius=10; face.clipsToBounds=true
        face.addTarget(self,action:#selector(openCover),for:.touchUpInside)
        placeholder.image=UIImage(systemName:"music.note"); placeholder.contentMode = .scaleAspectFit
        placeholder.tintColor=UIColor.white.withAlphaComponent(0.65); face.addSubview(placeholder)
        for image in [art,incoming] {image.contentMode = .scaleAspectFill; face.addSubview(image)}
        shadow.layer.shadowColor=UIColor.black.cgColor;shadow.layer.shadowOffset=CGSize(width:0,height:4)
        shadow.layer.shadowOpacity=0.24;shadow.layer.shadowRadius=10
    }
    @objc private func openCover() {tap?()}
    func update(_ s:PlayerNativeState,locale:Locale) {
        loadViewIfNeeded()
        let old=state; state=s
        face.accessibilityLabel=s.item?.title; face.isAccessibilityElement=s.panel != .cover
        face.accessibilityHint=String(localized:"Return to artwork",locale:locale)
        face.accessibilityTraits = .button; face.isUserInteractionEnabled=s.panel != .cover
        if art.image !== s.artwork {
            if old != nil, !s.reduced, art.window != nil, art.image != nil, s.artwork != nil,
               old?.item?.id != s.item?.id, incoming.alpha == 0, s.fraction == 0 {
                let fade=CATransition();fade.type = .fade
                art.layer.add(fade,forKey:"artworkChange")
            }
            art.image=s.artwork
        }
        if incoming.image !== s.overlap {incoming.image=s.overlap}
        incoming.alpha=s.fraction.isFinite ? min(1,max(0,s.fraction)):0
        if old?.paused != s.paused || old?.panel != s.panel || old?.wide != s.wide {
            updatePausedScale(animated:old != nil && !s.reduced)
        }
    }
    func setCollapsedArtwork(_ value:Bool) {
        guard collapsedArtwork != value else{return}
        collapsedArtwork=value
        // The 72pt collapsed thumbnail is held at its actual layout size.
        // Only full-size cover/split artwork uses the existing paused scale.
        updatePausedScale(animated:false)
    }
    private func updatePausedScale(animated:Bool) {
        let paused=state?.paused == true && !collapsedArtwork
        let t=CGAffineTransform(scaleX:paused ? 0.85:1,y:paused ? 0.85:1)
        guard shadow.transform != t else{return}
        if animated {UIView.animate(withDuration:0.36,delay:0,options:[.beginFromCurrentState,.allowUserInteraction]){self.shadow.transform=t}}
        else {shadow.transform=t}
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews(); shadow.bounds=CGRect(origin:.zero,size:view.bounds.size);shadow.center=CGPoint(x:view.bounds.midX,y:view.bounds.midY);face.frame=shadow.bounds
        let r=face.bounds
        art.frame=r;incoming.frame=r;placeholder.frame=r.insetBy(dx:r.width*0.33,dy:r.height*0.33)
        shadow.layer.shadowPath=UIBezierPath(roundedRect:r,cornerRadius:10).cgPath
    }
}

// Apple Music transport press animation (24B156 0x100444844).
// Public UIButton image path; no native CAPackage asset is bundled.
@MainActor private final class PlayerTransportButton:UIButton {
    private let highlightDisc=UIView()
    private var installed=false
    var visualSide:CGFloat=40 {didSet {if visualSide != oldValue {setNeedsLayout()}}}
    override func layoutSubviews() {
        super.layoutSubviews()
        if !installed {
            installed=true
            highlightDisc.isUserInteractionEnabled=false
            highlightDisc.backgroundColor = .white
            highlightDisc.alpha=0
            insertSubview(highlightDisc,at:0)
        }
        highlightDisc.bounds=CGRect(x:0,y:0,width:visualSide,height:visualSide)
        highlightDisc.center=CGPoint(x:bounds.midX,y:bounds.midY)
        highlightDisc.layer.cornerRadius=visualSide/2
    }
    override var isHighlighted:Bool {
        didSet {
            guard oldValue != isHighlighted else{return}
            let reduced=UIAccessibility.isReduceMotionEnabled
            if isHighlighted {
                UIView.animate(withDuration:reduced ? 0:0.2,delay:0,options:.allowUserInteraction) {
                    self.imageView?.transform=CGAffineTransform(scaleX:0.8,y:0.8)
                    self.highlightDisc.alpha=0.1
                    self.highlightDisc.transform=CGAffineTransform(scaleX:1.2,y:1.2)
                }
            } else {
                UIView.animate(withDuration:reduced ? 0:0.47,delay:0,options:.allowUserInteraction) {
                    self.imageView?.transform = .identity;self.highlightDisc.alpha=0
                }
                UIView.animate(withDuration:reduced ? 0:0.2,delay:0,options:.allowUserInteraction) {
                    self.highlightDisc.transform=CGAffineTransform(scaleX:1.4,y:1.4)
                }
            }
        }
    }
}
// Fullscreen and MiniPlayer use different fonts and fade insets. Cache one
// text layout per line; Core Animation repeats the layer without drawing text twice.
@MainActor private final class PlayerMetadataLine:UIView {
    private final class Strip:UIView {
        override class var layerClass:AnyClass {CAReplicatorLayer.self}
    }
    private let strip=Strip(),label=UILabel(),fade=CAGradientLayer()
    private var scrollKey:Key?,foreground=true
    private var startTime:CFTimeInterval=0, cohortDuration:Double=0
    private struct Key:Equatable {
        let text:String,width:CGFloat,height:CGFloat,font:UIFont,rtl:Bool,paused:Bool,inset:CGFloat,leadingInset:CGFloat,multiline:Bool
    }
    var font:UIFont {get {label.font} set {if label.font != newValue {label.font=newValue;setNeedsLayout()}}}
    var lineColor:UIColor {get {label.textColor} set {label.textColor=newValue}}
    var inkLayer:CALayer {layer}
    var string:String {label.text ?? ""}
    var multiline=false {didSet {if oldValue != multiline {setNeedsLayout()}}}
    var fadeInset:CGFloat=24 {didSet {if oldValue != fadeInset {setNeedsLayout()}}}
    var contentLeadingInset:CGFloat=0 {didSet {if oldValue != contentLeadingInset {setNeedsLayout()}}}
    var reduced=false {didSet {if oldValue != reduced {setNeedsLayout()}}}
    override init(frame:CGRect) {
        super.init(frame:frame);clipsToBounds=true;isAccessibilityElement=true;isUserInteractionEnabled=false
        addSubview(strip);strip.addSubview(label);label.textColor = .white
        fade.startPoint=CGPoint(x:0,y:0.5);fade.endPoint=CGPoint(x:1,y:0.5)
        fade.colors=[UIColor.clear.cgColor,UIColor.white.cgColor,UIColor.white.cgColor,UIColor.clear.cgColor]
        accessibilityTraits = .staticText
    }
    required init?(coder:NSCoder) {return nil}
    private func visibility() {
        foreground=window?.windowScene?.activationState == .foregroundActive
        if !foreground {strip.layer.removeAnimation(forKey:"scroll")}
        scrollKey=nil;setNeedsLayout()
    }
    override func didMoveToWindow() {
        super.didMoveToWindow()
        let nc=NotificationCenter.default;nc.removeObserver(self)
        if let scene=window?.windowScene {
            nc.addObserver(self,selector:#selector(phase(_:)),name:UIScene.didActivateNotification,object:scene)
            nc.addObserver(self,selector:#selector(phase(_:)),name:UIScene.willDeactivateNotification,object:scene)
        }
        visibility()
    }
    @objc private func phase(_ note:Notification) {
        foreground=note.name == UIScene.didActivateNotification
        scrollKey=nil
        if !foreground {strip.layer.removeAnimation(forKey:"scroll")}
        setNeedsLayout()
    }
    func setText(_ text:String) {
        guard string != text else {return}
        if window != nil && foreground && !reduced && !string.isEmpty {
            let transition=CATransition();transition.type = .fade
            layer.add(transition,forKey:"metadataChange")
        }
        label.text=text;accessibilityLabel=text;setNeedsLayout()
    }
    func height(_ width:CGFloat)->CGFloat {
        height(width,using:font,multiline:multiline,leadingInset:contentLeadingInset)
    }
    func height(_ width:CGFloat,using measuredFont:UIFont,multiline:Bool,leadingInset:CGFloat)->CGFloat {
        guard !string.isEmpty else {return 0}
        if !multiline {return ceil(measuredFont.lineHeight)}
        let h=(string as NSString).boundingRect(with:CGSize(width:max(1,width-leadingInset),height:.greatestFiniteMagnitude),
             options:[.usesLineFragmentOrigin,.usesFontLeading],attributes:[.font:measuredFont],context:nil).height
        return ceil(min(2*measuredFont.lineHeight,max(measuredFont.lineHeight,h)))
    }
    private var naturalWidth:CGFloat {
        ceil(label.sizeThatFits(CGSize(width:CGFloat.greatestFiniteMagnitude,height:max(bounds.height,font.lineHeight))).width)
    }
    private var ownDuration:Double {
        guard !multiline,!reduced,bounds.width>contentLeadingInset,naturalWidth>max(0,bounds.width-contentLeadingInset) else{return 0}
        return 3+Double(naturalWidth+32)/30
    }
    func coordinate(with other:PlayerMetadataLine) {
        let total=max(ownDuration,other.ownDuration)
        guard total != cohortDuration || total != other.cohortDuration else {return}
        // Reuse the active phase when just one string changes. Unchanged
        // artist text is never cleared, snapshot or cross-faded.
        let start=startTime>0 ? startTime:(other.startTime>0 ? other.startTime:CACurrentMediaTime())
        for line in [self,other] {
            line.cohortDuration=total;line.startTime=total>0 ? start:0
            line.scrollKey=nil;line.setNeedsLayout()
        }
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        let rtl=effectiveUserInterfaceLayoutDirection == .rightToLeft
        let key=Key(text:string,width:bounds.width,height:bounds.height,font:font,rtl:rtl,
                    paused:!foreground || reduced,inset:fadeInset,leadingInset:contentLeadingInset,multiline:multiline)
        guard scrollKey != key else{return};scrollKey=key
        let width=bounds.width
        let rep=strip.layer as! CAReplicatorLayer
        CATransaction.begin();CATransaction.setDisableActions(true)
        defer {CATransaction.commit()}
        rep.removeAnimation(forKey:"scroll");rep.instanceCount=1
        layer.mask=nil;label.numberOfLines=multiline ? 2:1; label.lineBreakMode = .byTruncatingTail
        label.textAlignment=rtl ? .right:.left
        let usableWidth=max(0,width-contentLeadingInset)
        strip.frame=CGRect(x:rtl ? 0:contentLeadingInset,y:0,width:usableWidth,height:bounds.height)
        label.frame=strip.bounds
        guard width>0,bounds.height>0,!key.paused,!multiline else{return}
        let natural=naturalWidth
        guard usableWidth>0,natural>usableWidth else{return}
        let gap:CGFloat=32,stride=natural+gap
        let sign:CGFloat=rtl ? -1:1
        strip.frame=CGRect(x:rtl ? width-contentLeadingInset-natural:contentLeadingInset,y:0,width:natural,height:bounds.height)
        label.frame=strip.bounds;rep.instanceCount=2
        rep.instanceTransform=CATransform3DMakeTranslation(stride*sign,0,0)
        fade.frame=bounds;let edge=Double(min(0.5,fadeInset/width))
        fade.locations=[0,NSNumber(value:edge),NSNumber(value:1-edge),1]; layer.mask=fade
        let own=3+Double(stride)/30,duration=max(own,cohortDuration)
        let animation=CAKeyframeAnimation(keyPath:"transform.translation.x")
        animation.values=[0,0,-stride*sign,-stride*sign];animation.keyTimes=[0,NSNumber(value:3/duration),NSNumber(value:own/duration),1]
        animation.timingFunction=CAMediaTimingFunction(name:.easeInEaseOut)
        animation.beginTime=rep.convertTime(startTime>0 ? startTime:CACurrentMediaTime(),from:nil)
        animation.preferredFrameRateRange=CAFrameRateRange(minimum:60,maximum:120,preferred:60)
        animation.duration=duration;animation.repeatCount = .infinity
        rep.add(animation,forKey:"scroll")
    }
}

/// PlusL treats transparent and opaque black as neutral RGB over an opaque
/// backdrop. The selected glyph is an alpha hole in the native-SF mask, so a
/// failed system compositor cannot expose an actual black symbol or capsule.
@MainActor private final class PlayerFooterButton:UIButton {
    private let fill=CALayer(),cutout=CALayer()
    private var installed=false
    private var sourceImage:UIImage?,symbolName:String?
    private struct MaskKey:Equatable {
        let symbol:String,viewSize:CGSize,pill:CGRect,glyph:CGRect,glyphClip:CGRect,scale:CGFloat,flip:Bool,clips:Bool
        let imageSize:CGSize,imageScale:CGFloat
    }
    private var lastMaskKey:MaskKey?
    func setNeutralKnockout(_ image:UIImage?,name:String?) {
        if name != symbolName || (image != nil && sourceImage?.isEqual(image) != true) {lastMaskKey=nil}
        sourceImage=image;symbolName=name
        if image==nil {fill.isHidden=true;imageView?.alpha=1}
        setNeedsLayout()
    }
    private func naturalRect(_ image:UIImage,in rect:CGRect,mode:UIView.ContentMode)->CGRect {
        let size=image.size
        guard size.width>0,size.height>0 else{return .zero}
        let centered:(CGSize)->CGRect={s in CGRect(x:rect.midX-s.width/2,y:rect.midY-s.height/2,width:s.width,height:s.height)}
        switch mode {
        case .scaleToFill,.redraw:return rect
        case .scaleAspectFit,.scaleAspectFill:
            let x=rect.width/size.width,y=rect.height/size.height
            let factor=mode == .scaleAspectFit ? min(x,y):max(x,y)
            return centered(CGSize(width:size.width*factor,height:size.height*factor))
        default:
            var fitted=centered(size)
            switch mode {case .left,.topLeft,.bottomLeft:fitted.origin.x=rect.minX;case .right,.topRight,.bottomRight:fitted.origin.x=rect.maxX-size.width;default:break}
            switch mode {case .top,.topLeft,.topRight:fitted.origin.y=rect.minY;case .bottom,.bottomLeft,.bottomRight:fitted.origin.y=rect.maxY-size.height;default:break}
            return fitted
        }
    }
    private func valid(_ rect:CGRect)->Bool {
        rect.origin.x.isFinite && rect.origin.y.isFinite && rect.width.isFinite && rect.height.isFinite && rect.width>0 && rect.height>0
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        if !installed {
            installed=true;fill.isOpaque=false;cutout.isOpaque=false
            fill.backgroundColor=UIColor.white.withAlphaComponent(0.45).cgColor
            fill.mask=cutout;layer.insertSublayer(fill,at:0)
        }
        guard let image=sourceImage,let symbol=symbolName,let iv=imageView,let config=configuration,
              valid(bounds) else {fill.isHidden=true;imageView?.alpha=1;return}
        let rtl=effectiveUserInterfaceLayoutDirection == .rightToLeft
        let inset=config.background.backgroundInsets
        let pill=bounds.inset(by:UIEdgeInsets(top:inset.top,left:rtl ? inset.trailing:inset.leading,bottom:inset.bottom,right:rtl ? inset.leading:inset.trailing))
        let glyph=iv.convert(naturalRect(image,in:iv.bounds,mode:iv.contentMode),to:self)
        let clip=iv.convert(iv.bounds,to:self)
        guard valid(pill),valid(glyph),valid(clip) else {fill.isHidden=true;iv.alpha=1;return}
        let scale=max(1,traitCollection.displayScale)
        let flip=iv.effectiveUserInterfaceLayoutDirection == .rightToLeft && image.flipsForRightToLeftLayoutDirection
        let key=MaskKey(symbol:symbol,viewSize:bounds.size,pill:pill.offsetBy(dx:-bounds.minX,dy:-bounds.minY),glyph:glyph.offsetBy(dx:-bounds.minX,dy:-bounds.minY),glyphClip:clip.offsetBy(dx:-bounds.minX,dy:-bounds.minY),scale:scale,flip:flip,clips:iv.clipsToBounds,imageSize:image.size,imageScale:image.scale)
        CATransaction.begin();CATransaction.setDisableActions(true)
        fill.frame=bounds;cutout.frame=fill.bounds
        if lastMaskKey != key {
            let format=UIGraphicsImageRendererFormat();format.opaque=false;format.scale=scale
            let renderer=UIGraphicsImageRenderer(size:bounds.size,format:format)
            let ink=(flip ? image.withHorizontallyFlippedOrientation():image).withTintColor(.black,renderingMode:.alwaysOriginal)
            let mask=renderer.image {r in
                UIColor.white.setFill();UIBezierPath(roundedRect:key.pill,cornerRadius:min(key.pill.width,key.pill.height)/2).fill()
                r.cgContext.saveGState()
                if key.clips {r.cgContext.clip(to:key.glyphClip)}
                ink.draw(in:key.glyph,blendMode:.destinationOut,alpha:1)
                r.cgContext.restoreGState()
            }
            cutout.contents=mask.cgImage;cutout.contentsScale=scale;lastMaskKey=key
        }
        let valid=cutout.contents != nil
        fill.isHidden = !valid;iv.alpha=valid ? 0:1
        CATransaction.commit()
    }
}

@MainActor private final class PlayerControlsController:UIViewController {
    var send:((PlayerAction,UIView)->Void)?
    private let titleLabel=PlayerMetadataLine(),subtitle=PlayerMetadataLine()
    var regularMetadataFont:UIFont {.systemFont(ofSize:large ? 33:20,weight:.semibold)}
    private let nothing=UILabel(),routeLabel=UILabel(),line=UIView(),ink=UIView()
    private let metadataInk=PlayerPassthroughView()
    let grip=UIButton(type:.custom)
    private let previous=PlayerTransportButton(type:.custom),play=PlayerTransportButton(type:.custom),nextButton=PlayerTransportButton(type:.custom)
    private let star=UIButton(type:.system),lyrics=PlayerFooterButton(type:.system),queue=PlayerFooterButton(type:.system)
    private let route=BellPlayerRouteAccessory()
    private let shuffle=UIButton(type:.system),repeatMode=UIButton(type:.system)
    private var solid=false
    private var animatedFooter=false
    private(set) var menuRect=CGRect.zero
    private var large=false
    private var styleKey:StyleKey?
    private var lastTransportSide:CGFloat=0
    private var sourcePlaying=false,sourceFailed=false
    private struct StyleKey: Equatable {
        let playing:Bool,failed:Bool,favorite:Bool,lyrics:Bool,prev:Bool,next:Bool,reduce:Bool,large:Bool
        let tablet:Bool,shuffle:Bool,repeatMode:Queue.Repeat,dynamicBackground:Bool
        let panel:BellPlayerPanel, locale:String, direction:LayoutDirection, category:UIContentSizeCategory
    }
    override func loadView() {
        view=UIView();view.backgroundColor = .clear
        BellNativeLayerComposition.makePassThrough(view)
        ink.backgroundColor = .clear
        BellNativeLayerComposition.makePassThrough(ink)
        view.addSubview(ink)
        for v in [nothing,routeLabel] {
            v.textColor = .white; v.lineBreakMode = .byTruncatingTail;v.adjustsFontForContentSizeCategory=true; (v === nothing ? view:ink).addSubview(v)
        }
        metadataInk.backgroundColor = .clear
        BellNativeLayerComposition.makePassThrough(metadataInk)
        ink.addSubview(metadataInk)
        metadataInk.addSubview(titleLabel);metadataInk.addSubview(subtitle);ink.addSubview(route)
        subtitle.lineColor=UIColor.white.withAlphaComponent(0.75)
        nothing.textAlignment = .center
        routeLabel.textAlignment = .center;routeLabel.font = .preferredFont(forTextStyle:.caption2)
        routeLabel.textColor=UIColor.white.withAlphaComponent(0.65);routeLabel.isAccessibilityElement=false
        let controls:[(UIButton,PlayerAction)]=[(grip,.grip),(previous,.previous),(play,.play),(nextButton,.next),(star,.favorite),(lyrics,.lyrics),(queue,.queue),(shuffle,.shuffle),(repeatMode,.repeatMode)]
        for (b,a) in controls {
            (a == .grip ? view:a == .favorite ? metadataInk:ink).addSubview(b); b.tintColor = .white
            b.addAction(UIAction { [weak self,weak b] _ in if let b { self?.send?(a,b) } },for:.touchUpInside)
        }
        line.isUserInteractionEnabled=false;line.backgroundColor=UIColor.white.withAlphaComponent(0.65)
        line.layer.cornerRadius=2; grip.addSubview(line)
    }
    func update(_ s:PlayerNativeState,locale:Locale,direction:LayoutDirection,systemPresentation:@escaping (Bool)->Void) {
        loadViewIfNeeded()
        view.semanticContentAttribute=direction == .rightToLeft ? .forceRightToLeft:.forceLeftToRight
        titleLabel.reduced=s.reduced;subtitle.reduced=s.reduced
        titleLabel.setText(s.item?.title ?? "");subtitle.setText(s.item?.subtitle ?? "")
        route.configure(showsServerDevices:s.showsServerDevices,serverSelected:s.serverSelected,
                        serverName:s.serverName,locale:locale,onServerDevices:{ [weak self] in
                            guard let self else {return};self.send?(.route,self.route)
                        },onSystemPresentation:systemPresentation)
        routeLabel.text=s.routeTitle;large=s.large;sourcePlaying=s.playing;sourceFailed=s.failed
        let key=StyleKey(playing:s.playing,failed:s.failed,favorite:s.favorite,lyrics:s.lyrics,prev:s.previous,next:s.next,
                         reduce:UIAccessibility.isReduceTransparencyEnabled,large:s.large,tablet:s.tablet,shuffle:s.shuffle,repeatMode:s.repeatMode,
                         dynamicBackground:s.dynamicBackground,panel:s.panel,locale:locale.identifier,direction:direction,
                         category:traitCollection.preferredContentSizeCategory)
        guard styleKey != key else {return};let oldPlaying=styleKey?.playing;styleKey=key;lastTransportSide=0
        solid=key.reduce
        animatedFooter=key.dynamicBackground && !solid
        func l(_ key:String.LocalizationValue)->String { String(localized:key,locale:locale) }
        grip.accessibilityLabel=l("Collapse player");nothing.text=l("Nothing playing")
        nothing.font=UIFont.preferredFont(forTextStyle:.headline)
        func symbol(_ b:UIButton,_ name:String,_ size:CGFloat,_ label:String,_ enabled:Bool=true,_ selected:Bool=false,
                    configuration:UIImage.SymbolConfiguration?=nil) {
            var config=UIButton.Configuration.plain()
            config.contentInsets = .zero
            config.image=UIImage(systemName:name,withConfiguration:configuration ?? UIImage.SymbolConfiguration(pointSize:size,weight:.semibold))?.withRenderingMode(.alwaysTemplate)
            config.cornerStyle = .capsule
            if b === lyrics || b === queue {
                // Music 24B156, 0x1001c8b4c–0x1001c8cc4 and 0x1001c8ef8–0x1001c92a0.
                // The opaque mesh makes black neutral in PlusL. Express
                // selected ink as a real alpha knockout, not actual black.
                let foreground:UIColor=animatedFooter
                    ? UIColor.white.withAlphaComponent(enabled ? 0.45:0.08)
                    : (selected && enabled ? .systemBackground:enabled ? .label:.quaternaryLabel)
                let fill:UIColor=animatedFooter ? .clear:(selected && enabled ? .label:.clear)
                config.baseForegroundColor=foreground
                config.imageColorTransformer=UIConfigurationColorTransformer { _ in foreground }
                config.background.backgroundColor=fill
                let inset:CGFloat=3
                config.background.backgroundInsets=NSDirectionalEdgeInsets(top:inset,leading:inset,bottom:inset,trailing:inset)
                b.tintColor=foreground
            } else if b === shuffle || b === repeatMode {
                let foreground:UIColor=animatedFooter
                    ? (selected ? .white:UIColor.white.withAlphaComponent(0.18))
                    : (selected ? .label:UIColor.white.withAlphaComponent(0.45))
                config.baseForegroundColor=foreground
                config.imageColorTransformer=UIConfigurationColorTransformer { _ in foreground }
                config.background.backgroundColor = .clear
                b.tintColor=foreground
            } else {
                config.baseForegroundColor = .white
                config.background.backgroundColor = .clear
            }
            let previousImage=b.imageView?.image
            b.configuration=config;b.isEnabled=enabled;b.isSelected=selected;b.accessibilityLabel=label
            if let footer=b as? PlayerFooterButton {
                let knockout=animatedFooter && selected && enabled
                footer.setNeutralKnockout(knockout ? config.image:nil,name:knockout ? name:nil)
            }
            if b === play, let oldPlaying,oldPlaying != s.playing,!s.reduced,let icon=config.image,let glyph=b.imageView {
                glyph.image=previousImage
                glyph.setSymbolImage(icon,contentTransition:.replace)
            }
            if selected {b.accessibilityTraits.insert(.selected)} else {b.accessibilityTraits.remove(.selected)}
        }
        // Public SF fallback configurations verified in Music 24B156,
        // 0x1001aa530–0x1001aa574 and 0x1006b72d8 (Body font metrics).
        // The enabled Apple transport uses a private CA package, not the
        // static symbol's nominal point size. Layout fits the available SF
        // glyph to the separate native visual frame below.
        let metrics=UIFontMetrics(forTextStyle:.body)
        let skipSize=metrics.scaledValue(for:28,compatibleWith:traitCollection)
        let playSize=metrics.scaledValue(for:44,compatibleWith:traitCollection)
        let skipSymbol=UIImage.SymbolConfiguration(pointSize:skipSize,weight:.medium,scale:.large)
        let playSymbol=UIImage.SymbolConfiguration(pointSize:playSize,weight:.bold,scale:.large)
        symbol(previous,"backward.fill",skipSize,l("Previous track"),s.previous,configuration:skipSymbol)
        symbol(play,s.playing ? "pause.fill":s.failed ? "arrow.clockwise":"play.fill",playSize,
            s.playing ? l("Pause"):s.failed ? l("Retry Playback"):l("Play"),configuration:playSymbol)
        symbol(nextButton,"forward.fill",skipSize,l("Next track"),s.next,configuration:skipSymbol)
        // 0x1001b96ac / 0x1001ba5ec: Title 3, semibold, medium symbol
        // scale and Large...ExtraLarge type-category clamp for metadata buttons.
        let metadataCategory=max(.large,min(.extraLarge,key.category))
        let metadataSize=UIFont.preferredFont(forTextStyle:.title3,
            compatibleWith:UITraitCollection(preferredContentSizeCategory:metadataCategory)).pointSize
        let metadataSymbol=UIImage.SymbolConfiguration(font:.systemFont(ofSize:metadataSize,weight:.semibold),scale:.medium)
        symbol(star,s.favorite ? "star.fill":"star",metadataSize,s.favorite ? l("Remove from favorites"):l("Favorite"),true,s.favorite,configuration:metadataSymbol)
        // 0x1001bd720–0x1001bd760: fixed 20pt semibold symbol configuration.
        symbol(lyrics,s.panel == .lyrics ? "quote.bubble.fill":"quote.bubble",20,l("Lyrics"),s.lyrics,s.panel == .lyrics)
        symbol(queue,"list.bullet",20,l("Queue"),true,s.panel == .queue)
        // 0x1007ad988–0x1007ada00 / 0x1009618a8–0x100961920:
        // Subheadline, bold, medium scale. 32pt is the control square.
        let modeSize=UIFont.preferredFont(forTextStyle:.subheadline,compatibleWith:traitCollection).pointSize
        let modeSymbol=UIImage.SymbolConfiguration(font:.systemFont(ofSize:modeSize,weight:.bold),scale:.medium)
        symbol(shuffle,"shuffle",modeSize,l("Shuffle"),true,s.shuffle,configuration:modeSymbol)
        symbol(repeatMode,s.repeatMode == .one ? "repeat.1":"repeat",modeSize,l(s.repeatMode == .one ? "Repeat one":"Repeat all"),true,s.repeatMode != .none,configuration:modeSymbol)
        // 0x1001a49b0–0x1001a49fc and 0x1001a4b20–0x1001a4b68
        // assign white selected tint and enable glow; the selected-state
        // observer has no background fill (0x100039d24 / 0x10003a0b0).
        for button in [shuffle,repeatMode] {
            button.layer.shadowColor=UIColor.white.cgColor
            button.layer.shadowOffset = .zero
            button.layer.shadowRadius=6
            button.layer.shadowOpacity=button.isSelected && animatedFooter ? 0.4:0
        }
        applyInkVibrancy()
    }
    // Use the actual QuartzCore dark foreground compositing filter (plusL).
    // Only the glyph/text layers blend against the existing Mesh. Never add a
    // second material surface behind a rectangular control group.
    private func applyInkVibrancy() {
        let filter: String? = animatedFooter ? "plusL" : nil
        func apply(_ layer: CALayer,_ value:String?) {
            guard (layer.compositingFilter as? String) != value else { return }
            layer.compositingFilter=value
        }
        for layer in [titleLabel.inkLayer,subtitle.inkLayer,routeLabel.layer] {apply(layer,filter)}
        for button in [previous,play,nextButton,star] as [UIButton] {
            if let layer=button.imageView?.layer { apply(layer,filter) }
        }
        // Blend the footer button as a unit: the selected black glyph must
        // remain a knockout inside the luminous capsule rather than separately
        // adding black on top of the already composited fill.
        for button in [lyrics,queue,shuffle,repeatMode] {
            if let layer=button.imageView?.layer {apply(layer,nil)}
            apply(button.layer,filter)
        }
        apply(route.layer,filter)
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews();ink.frame=view.bounds;metadataInk.frame=view.bounds
        applyInkVibrancy()
    }
    func placeMetadata(in externalHost:UIView?) {
        let target=externalHost ?? ink
        guard metadataInk.superview !== target else{return}
        let oldFrame=metadataInk.superview.map {$0.convert(metadataInk.frame,to:target)}
        target.addSubview(metadataInk)
        if let oldFrame {metadataInk.frame=oldFrame}
        // Both parent planes use the player's full untransformed bounds.
        metadataInk.frame=view.bounds
    }
    func measureRegularMetadata(width:CGFloat)->CGFloat {
        let textWidth=max(1,width-84)
        return titleLabel.height(textWidth,using:regularMetadataFont,multiline:large,leadingInset:0)
            + subtitle.height(textWidth,using:.systemFont(ofSize:large ? 33:20),multiline:large,leadingInset:0)
    }
    func measureMetadata(width:CGFloat,collapsed:Bool)->CGFloat {
        let cat=traitCollection.preferredContentSizeCategory
        let capped=cat > .extraExtraExtraLarge ? UIContentSizeCategory.extraExtraExtraLarge:cat
        let traits=UITraitCollection(preferredContentSizeCategory:capped)
        let size:CGFloat=large ? 33:20
        titleLabel.font=collapsed ? .preferredFont(forTextStyle:.headline,compatibleWith:traits):.systemFont(ofSize:size,weight:.semibold)
        subtitle.font=collapsed ? .preferredFont(forTextStyle:.subheadline,compatibleWith:traits):.systemFont(ofSize:size)
        titleLabel.fadeInset=collapsed ? 12:24;subtitle.fadeInset=titleLabel.fadeInset
        titleLabel.contentLeadingInset=collapsed ? 12:0;subtitle.contentLeadingInset=titleLabel.contentLeadingInset
        titleLabel.multiline=large;subtitle.multiline=large
        let textWidth=max(1,width-84-(collapsed ? 72:0))
        return titleLabel.height(textWidth)+subtitle.height(textWidth)
    }
    func layout(grip f:CGRect,metadata m:CGRect,transport t:CGRect,footer b:CGRect,has:Bool,minimal:Bool,hideTransport:Bool,tablet:Bool,transportSide:CGFloat,kind:PlayerLayoutKind,mode:PlayerMode,region:CGRect,routeTopMargin:CGFloat,empty:CGRect) {
        let compactExtended=kind == .compactExtended
        grip.frame=f;line.frame=CGRect(x:(f.width-60)/2,y:(f.height-4)/2,width:60,height:4)
        nothing.isHidden=has;nothing.frame=CGRect(x:0,y:empty.midY-32,width:empty.width,height:64)
        let rtl=view.effectiveUserInterfaceLayoutDirection == .rightToLeft
        let actionW:CGFloat=32
        let menuVisual=CGRect(x:rtl ? m.minX:m.maxX-actionW,y:m.midY-16,width:32,height:32)
        let starVisual=CGRect(x:rtl ? m.minX+actionW+16:m.maxX-2*actionW-16,y:m.midY-16,width:32,height:32)
        menuRect=menuVisual.insetBy(dx:-6,dy:-6)
        star.frame=starVisual.insetBy(dx:-6,dy:-6)
        let textW=max(0,m.width-2*actionW-20),x=rtl ? m.maxX-textW:m.minX
        let a=titleLabel.height(textW)
        let c=subtitle.height(textW)
        let y=m.midY-(a+c)/2
        titleLabel.frame=CGRect(x:x,y:y,width:textW,height:a);subtitle.frame=CGRect(x:x,y:y+a,width:textW,height:c)
        titleLabel.coordinate(with:subtitle)
        for v in [titleLabel,subtitle,star] as [UIView] {v.isHidden = !has}
        shuffle.isHidden = !tablet || !has || minimal
        repeatMode.isHidden=shuffle.isHidden
        for button in [shuffle,repeatMode] {
            button.alpha=hideTransport ? 0:1
            button.isUserInteractionEnabled = !hideTransport && !minimal
            button.accessibilityElementsHidden=hideTransport || minimal
        }
        let side=compactExtended && t.width < 3*transportSide+132 ? min(34,t.width/3):min(transportSide,t.width/3)
        let gap=min(compactExtended && t.width<3*transportSide+132 ? 40:66,max(0,(t.width-3*side)/2))
        if lastTransportSide != side {
            lastTransportSide=side
            for button in [previous,play,nextButton] {
                if var config=button.configuration {
                    // 24B156 0x100d1c750–0x100d1c85c: the private CA package
                    // is aspect-fitted to its button's visual bounds. Use the
                    // public fallback glyph's native proportions and the same
                    // visual limit, not 44pt touch bounds or the nominal font.
                    let isCenter=button === play
                    let nominal=UIFontMetrics(forTextStyle:.body).scaledValue(for:isCenter ? 44:28,compatibleWith:traitCollection)
                    let weight:UIImage.SymbolWeight=isCenter ? .bold:.medium
                    let symbolName=isCenter ? (sourcePlaying ? "pause.fill":sourceFailed ? "arrow.clockwise":"play.fill") : (button === previous ? "backward.fill":"forward.fill")
                    if let original=UIImage(systemName:symbolName,withConfiguration:UIImage.SymbolConfiguration(pointSize:nominal,weight:weight,scale:.large)) {
                        let fit=min(1,side/max(1,original.size.width),side/max(1,original.size.height))
                        config.image=UIImage(systemName:symbolName,withConfiguration:UIImage.SymbolConfiguration(
                            pointSize:nominal*fit,weight:weight,scale:.large))?.withRenderingMode(.alwaysTemplate)
                    }
                    button.configuration=config
                }
            }
        }
        let center=CGRect(x:t.midX-side/2,y:t.midY-side/2,width:side,height:side)
        // Keep the 32/40/50pt visual squares and spacing. Expand the
        // actual touch frames to 44pt without moving symbol centers.
        let hitExtra=max(0,44-side)/2
        play.frame=center.insetBy(dx:-hitExtra,dy:-hitExtra)
        previous.frame=CGRect(x:rtl ? center.maxX+gap:center.minX-gap-side,y:center.minY,width:side,height:side).insetBy(dx:-hitExtra,dy:-hitExtra)
        nextButton.frame=CGRect(x:rtl ? center.minX-gap-side:center.maxX+gap,y:center.minY,width:side,height:side).insetBy(dx:-hitExtra,dy:-hitExtra)
        for button in [previous,play,nextButton] {
            button.visualSide=side;button.isHidden = !has || minimal
            button.alpha=hideTransport ? 0:1
            button.isUserInteractionEnabled = !hideTransport && !minimal
            button.accessibilityElementsHidden=hideTransport || minimal
        }
        shuffle.frame=CGRect(x:rtl ? previous.frame.maxX+41-hitExtra:previous.frame.minX-73+hitExtra,y:t.midY-16,width:32,height:32).insetBy(dx:-6,dy:-6)
        repeatMode.frame=CGRect(x:rtl ? nextButton.frame.minX-73+hitExtra:nextButton.frame.maxX+41-hitExtra,y:t.midY-16,width:32,height:32).insetBy(dx:-6,dy:-6)
        let target=route.sizeThatFits(empty.size)
        let separate=kind == .regularExtended
        // The compactExtended group already comes from the native union /
        // time-column branch. Only compact/regular use fixed 266pt width.
        let fw=separate ? region.width:compactExtended ? b.width:min(266,b.width)
        let utility:CGFloat=min(38,max(0,(fw-min(target.width,fw))/2))
        let rect=separate ? CGRect(x:region.minX,y:b.minY,width:fw,height:b.height)
                          : CGRect(x:b.midX-fw/2,y:b.minY,width:fw,height:b.height)
        func reflect(_ x:CGFloat,_ width:CGFloat)->CGFloat {rtl ? rect.maxX-(x-rect.minX)-width:x}
        let q=rect.maxX-utility
        let l=separate ? q-16-utility:rect.minX
        for (button,pos) in [(lyrics,l),(queue,q)] {
            let padding=max(0,44-utility)/2
            let hit=CGRect(x:reflect(pos,utility),y:rect.midY-utility/2,width:utility,height:utility).insetBy(dx:-padding,dy:-padding)
            button.bounds=CGRect(origin:.zero,size:hit.size)
            button.center=CGPoint(x:hit.midX,y:hit.midY)
            // 0x1001c8f08–0x1001c8f38: selected lyrics button is translated down 1pt.
            button.transform=button === lyrics && button.isSelected ? .init(translationX:0,y:1):.identity
            if var config=button.configuration {
                let insets=NSDirectionalEdgeInsets(top:padding,leading:padding,bottom:padding,trailing:padding)
                if config.background.backgroundInsets.top != padding {
                    config.background.backgroundInsets=insets;button.configuration=config
                }
            }
            button.isHidden = !has || minimal
        }
        let routeW=min(target.width,max(0,separate ? l-rect.minX-16:fw-2*utility))
        let routeX=separate ? rect.minX:rect.midX-routeW/2
        route.frame=CGRect(x:reflect(routeX,routeW),y:rect.midY-target.height/2,width:routeW,height:target.height)
        route.isHidden = !has || minimal
        let maxLabelWidth=max(0,separate ? rect.midX-(rect.minX+routeW+16):
                              (mode == .compactSplitView ? rect.maxX-route.frame.minX:fw-2*utility))
        let labelSize=routeLabel.sizeThatFits(CGSize(width:maxLabelWidth,height:.greatestFiniteMagnitude))
        let lw=min(maxLabelWidth,labelSize.width)
        routeLabel.frame=CGRect(x:separate ? reflect(routeX+routeW+16,lw):route.frame.midX-lw/2,
                                y:separate ? rect.midY-labelSize.height/2:rect.maxY+routeTopMargin,
                                width:lw,height:labelSize.height)
        routeLabel.isHidden = !has || minimal || routeLabel.text?.isEmpty != false
        applyInkVibrancy()
    }
}

/// Dynamic background off uses the same cover-derived palette as the catalog.
@MainActor
private struct BellStaticPlayerBackground: View {
    let model: BellModel
    let item: Item
    let cover: CGImage?
    let visible: Bool

    private struct Identity: Equatable {
        let account: Int
        let item: String
        let artwork: String?
        let image: ObjectIdentifier?
    }
    private struct Request: Equatable {
        let identity: Identity
        let active: Bool
    }
    @State private var resolved: (identity: Identity, colors: [Color])?

    var body: some View {
        let key = Identity(account: model.accountEpoch, item: item.id, artwork: item.artworkKey,
                           image: cover.map { ObjectIdentifier($0 as AnyObject) })
        let fallback = [Color(.sRGB, red: 72.0/255, green: 72.0/255, blue: 74.0/255),
                        Color(.sRGB, red: 57.6/255, green: 57.6/255, blue: 59.2/255)]
        let colors = resolved.flatMap { $0.identity == key ? $0.colors : nil } ?? fallback
        LinearGradient(colors: colors, startPoint: .top, endPoint: .bottom)
            .task(id: Request(identity: key, active: visible)) {
                guard visible, let cover, resolved?.identity != key else { return }
                let gradient = await bellCatalogArtworkGradient(model: model, item: item, cover: cover)
                guard !Task.isCancelled, model.accountEpoch == key.account else { return }
                resolved = (key, gradient)
            }
    }
}


