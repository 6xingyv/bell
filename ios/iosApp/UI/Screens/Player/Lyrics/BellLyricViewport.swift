// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import Observation
import QuartzCore

private struct BellLyricMarginsKey: EnvironmentKey {
    static let defaultValue = EdgeInsets()
}
extension EnvironmentValues {
    var bellLyricMargins: EdgeInsets {
        get { self[BellLyricMarginsKey.self] }
        set { self[BellLyricMarginsKey.self] = newValue }
    }
}

struct BellLyricJump { var index: Int?; var revision: Int = 0 }

// UIScrollView owns geometry and gestures. The retained rows own content,
// whereas UIUpdateLink samples discrete lyric state at 30 Hz. Accompanist's
// follow and spring-chain motion use the separate shared rendering clock.
struct BellLyricViewport: UIViewControllerRepresentable {
    let revision:Int, jump:BellLyricJump, document:Lyrics, timing:PlaybackSnapshot, wide:Bool
    let active:Bool, motion:Bool, follow:Bool, clearEdges:Bool, blur:Bool
    let typography:BellLyricTypography, reading:Bool, translation:Bool, karaoke:Bool, canSeek:Bool
    let horizontalMargins:EdgeInsets
    let interaction:()->Void, browsingChanged:(Bool)->Void, backgroundTap:()->Void
    let row:(Int,Lyrics.Focus,PlaybackSnapshot)->AnyView

    func makeUIViewController(context:Context)->Host { Host() }
    func updateUIViewController(_ host:Host, context:Context) { host.configure(self) }
    static func dismantleUIViewController(_ host:Host, coordinator:()) { host.stop() }

    @MainActor @Observable final class TimeFeed {
        var snapshot:PlaybackSnapshot = .idle
        var build:(PlaybackSnapshot)->AnyView = { _ in AnyView(EmptyView()) }
        var radius:CGFloat = 0
        var animates = false
        var manual = false
        @ObservationIgnored var reportHeight: ((CGFloat) -> Void)?
    }

    private struct BellLyricFocusBlur: AnimatableModifier {
        var distanceRadius: CGFloat
        var focusFactor: CGFloat
        let scale: CGFloat
        var animatableData: AnimatablePair<CGFloat,CGFloat> {
            get { .init(distanceRadius,focusFactor) }
            set { distanceRadius=newValue.first;focusFactor=newValue.second }
        }
        func body(content: Content) -> some View {
            let raw=min(64,max(0,(distanceRadius*focusFactor).rounded()))
            content.blur(radius:raw/max(1,scale))
        }
    }

    private struct CellBody:View {
        let feed:TimeFeed
        @Environment(\.displayScale) private var displayScale
        var body:some View {
            feed.build(feed.snapshot)
                .fixedSize(horizontal:false, vertical:true)
                .onGeometryChange(for:CGFloat.self) { $0.size.height } action: { height in
                    feed.reportHeight?(height)
                }
                .modifier(BellLyricFocusBlur(distanceRadius:feed.radius,focusFactor:feed.manual ? 0:1,scale:displayScale))
                .animation(feed.animates ? .timingCurve(0.4,0,0.2,1,duration:0.3) : nil,value:feed.radius)
                .animation(feed.animates ? .timingCurve(0.4,0,0.2,1,duration:feed.manual ? 0.1:0.3) : nil,value:feed.manual)
        }
    }

    struct RowKey:Equatable {
        let active:Bool, distance:Int, gap:Bool, browsing:Bool, enabled:Bool, motion:Bool
        let typography:BellLyricTypography, reading:Bool, translation:Bool, karaoke:Bool, canSeek:Bool
        // Backing vocals can change visibility in the middle of a line.
        let backingVisibility:[Bool]
    }

    @MainActor private final class Row {
        let feed = TimeFeed()
        let container = UIView()
        lazy var host = UIHostingController(rootView:CellBody(feed:feed))
        var key:RowKey?
        var revision = -1
        var measuredWidth:CGFloat = 0
        var index = -1
        var id = ""
        var isAttached = false
    }

    @MainActor final class Host:UIViewController, UIScrollViewDelegate,
                                UIGestureRecognizerDelegate, BellLyricFrameClient {
        private let scroll = UIScrollView()
        private let fade = CAGradientLayer()
        private var data:BellLyricViewport?
        private var focus = Lyrics.Focus(first:0,active:[],interlude:nil)
        private var configuredRevision:Int?
        private var lastSize:CGSize = .zero
        private var rowWidth:CGFloat = 0
        private var rowLeft:CGFloat = 0
        private var modelLink:UIUpdateLink?
        private var lastModelTime:CFTimeInterval = 0
        private var lastSamplePosition:TimeInterval?
        private var presented = false
        private var acceptsRows = true

        // Height estimates are used only for rows not encountered yet. Visible
        // rows are measured with the actual SwiftUI/CoreText content at width.
        // No table estimated-height correction or row reload occurs at playback rate.
        private var heights:[CGFloat] = []
        private var frames:[CGRect] = []
        private var attached:[Int:Row] = [:]
        private var retained:[Int:Row] = [:]
        private var retainedOrder:[Int] = []
        private var mountedRange:Range<Int>?
        private var mountedExtraTargets = Set<Int>()
        // One off-window hosting/shape build per stable model tick, bounded
        // to the same three-item lookahead as Accompanist's item prefetch.
        private var preparedAhead = Set<Int>()
        private var prefetchScheduled = false
        private let prefetchLimit = 3
        private var interludeTransitions = Set<Int>()
        private var pendingHeights:[Int:CGFloat] = [:]
        private var heightFlushScheduled = false
        private var geometryBusy = false
        private var pendingLayout = true
        private var pendingFollow = true
        private var rowGeneration = 0
        private let keepAlive:CGFloat = 100
        private let cacheLimit = 24

        private var manual = false
        private var resume:Task<Void,Never>?
        private var ticking = false
        private var at:CFTimeInterval = 0, scrollVelocity:CGFloat = 0
        private var origin:CGFloat = 0, destination:CGFloat = 0, initialVelocity:CGFloat = 0
        private var began:CFTimeInterval?
        private var followDuration: CFTimeInterval = 0.650
        private var clickIndex:Int?, clickExpires:CFTimeInterval = 0
        private var lastOffset:CGFloat = 0, requested:Int?, lastFocus = 0
        private struct Node { var offset:CGFloat = 0; var velocity:CGFloat = 0 }
        private var nodes:[Int:Node] = [:]
        private var ordered:[Int] = []
        private var reflows = Set<ObjectIdentifier>()

        override func loadView() {
            view = UIView()
            view.backgroundColor = .clear
            scroll.backgroundColor = .clear
            scroll.contentInsetAdjustmentBehavior = .never
            scroll.showsVerticalScrollIndicator = false
            scroll.alwaysBounceVertical = true
            scroll.delegate = self
            scroll.clipsToBounds = false
            view.clipsToBounds = true
            view.addSubview(scroll)
            let tap = UITapGestureRecognizer(target:self, action:#selector(onBlank))
            tap.delegate = self
            tap.cancelsTouchesInView = false
            scroll.addGestureRecognizer(tap)
            fade.colors = [UIColor.clear.cgColor, UIColor.white.cgColor,
                           UIColor.white.cgColor, UIColor.clear.cgColor]
            fade.startPoint = CGPoint(x:0.5,y:0)
            fade.endPoint = CGPoint(x:0.5,y:1)

            // iOS 26+ public UIUpdateLink; same view-associated, 30 Hz
            // modelTime gate as the inspected Apple lyrics controller.
            let link = UIUpdateLink(view:view)
            link.addAction { [weak self] _, info in
                guard let self, info.modelTime - self.lastModelTime >= 1.0 / 30 else { return }
                self.sampleModel()
                self.lastModelTime = info.modelTime
            }
            // UIUpdateLink requires a registered phase action first.
            link.requiresContinuousUpdates = true
            link.isEnabled = false
            modelLink = link
        }

        override func viewDidAppear(_ animated:Bool) {
            super.viewDidAppear(animated)
            presented = true
            acceptsRows = true
            updateModelLink()
            sampleModel(force:true)
            updateRows(refreshContent:true)
            retarget(immediate:true)
        }

        override func viewDidDisappear(_ animated:Bool) {
            super.viewDidDisappear(animated)
            presented = false
            stop()
        }

        private func updateModelLink() {
            let enabled = presented && data?.active == true && data?.document.isTimed == true &&
                          data?.timing.elapsedKnown == true && data?.timing.isVisualClockAdvancing == true
            if modelLink?.isEnabled != enabled {
                lastModelTime = 0
                modelLink?.isEnabled = enabled
            }
        }

        func gestureRecognizer(_ recognizer:UIGestureRecognizer, shouldReceive touch:UITouch)->Bool {
            guard let touched = touch.view else { return true }
            return !attached.values.contains { touched === $0.container || touched.isDescendant(of:$0.container) }
        }

        @objc private func onBlank() { data?.backgroundTap() }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            guard let d = data, view.bounds.width > 1, view.bounds.height > 1 else { return }
            let size = view.bounds.size
            if size != lastSize || pendingLayout {
                let nextWidth=max(1,size.width-d.horizontalMargins.leading-d.horizontalMargins.trailing)
                let widthChanged = rowWidth != nextWidth
                rowWidth=nextWidth
                rowLeft=view.effectiveUserInterfaceLayoutDirection == .rightToLeft ? d.horizontalMargins.trailing:d.horizontalMargins.leading
                lastSize = size
                pendingLayout = false
                geometryBusy = true
                scroll.frame = view.bounds
                let anchor = d.document.isTimed ? min(size.height,d.wide ? size.height * 0.25 : 64) : 0
                let inset = UIEdgeInsets(top:anchor,left:0,bottom:d.document.isTimed ? size.height + 100 : 0,right:0)
                if inset != scroll.contentInset { scroll.contentInset = inset; requested = nil }
                if widthChanged {
                    // Invalidate old geometry atomically. Keep row controllers
                    // to preserve sentence identity and renderer caches.
                    heights = estimatedHeights(d.document)
                    pendingHeights.removeAll()
                    for row in attached.values { row.measuredWidth = 0 }
                    for row in retained.values { row.measuredWidth = 0 }
                    pendingFollow = true
                }
                rebuildFrames()
                geometryBusy = false
                updateMask()
                updateRows(refreshContent:true)
                if pendingFollow {
                    pendingFollow = false
                    retarget(immediate:!ticking)
                }
                schedulePrefetch()
            }
        }

        private func updateMask() {
            guard let d = data else { return }
            if d.clearEdges || !d.document.isTimed { view.layer.mask = nil; return }
            let anchor = scroll.contentInset.top
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            fade.frame = view.bounds
            fade.locations = [0,NSNumber(value:Double(max(0,anchor-16)/max(1,view.bounds.height))),
                              NSNumber(value:d.wide ? 0.8 : 0.5),1]
            view.layer.mask = fade
            CATransaction.commit()
        }

        func configure(_ new:BellLyricViewport) {
            loadViewIfNeeded()
            let old = data
            // BellLyricsView increments revision for every changed document.
            // Do not compare or map the complete lyric document on media ticks.
            let documentChanged = configuredRevision != new.revision
            // A new document must not be indexed with the previous row geometry,
            // even during synchronous scroll callbacks while clearing rows.
            if documentChanged { pendingLayout = true }
            data = new
            if documentChanged {
                let sameEntries = old?.document.entries.map(\.id) == new.document.entries.map(\.id)
                configuredRevision = new.revision
                requested = nil
                pendingFollow = true
                lastSamplePosition = nil
                pendingHeights.removeAll()
                if !sameEntries {
                    stopMotion()
                    resume?.cancel(); resume = nil
                    manual = false; clickIndex = nil
                    reflows.removeAll()
                    clearRows()
                    focus = Lyrics.Focus(first:0,active:[],interlude:nil)
                    heights = estimatedHeights(new.document)
                }
            }
            let styleChanged = old?.typography != new.typography || old?.reading != new.reading ||
                               old?.translation != new.translation || old?.karaoke != new.karaoke
            if styleChanged {
                // Retain old rendered rows across caption changes; make new
                // measurements only where the corresponding content changes.
                pendingFollow = true
                for row in retained.values { row.measuredWidth = 0 }
            }
            if old?.wide != new.wide || old?.clearEdges != new.clearEdges || old?.horizontalMargins != new.horizontalMargins {
                pendingLayout = true
                requested = nil
            }
            let didClick = old != nil && old?.jump.revision != new.jump.revision &&
                           new.jump.index != nil
            if didClick {
                resume?.cancel(); resume = nil
                manual = false
                clickIndex = new.jump.index
                clickExpires = CACurrentMediaTime() + 1.5
                requested = nil
            }
            if !new.active || !new.follow {
                stopMotion()
                requested = nil
                if !new.active {
                    resume?.cancel(); resume = nil
                    manual = false; clickIndex = nil
                }
            }
            updateModelLink()
            let immediateStateChange = documentChanged || styleChanged || didClick ||
                old?.active != new.active || old?.follow != new.follow || old?.motion != new.motion ||
                old?.blur != new.blur || old?.wide != new.wide || old?.clearEdges != new.clearEdges || old?.canSeek != new.canSeek ||
                old?.timing.status != new.timing.status || old?.timing.elapsedKnown != new.timing.elapsedKnown ||
                old?.timing.visualClockRevision != new.timing.visualClockRevision
            // Playing snapshots update the anchor here; only the 30Hz model
            // link normally publishes them to the rows. Paused/remote/seek
            // states without a running link must update synchronously.
            if immediateStateChange || modelLink?.isEnabled != true {
                sampleModel(force:true, allowRetarget:!pendingLayout && !pendingFollow)
            }
            if pendingLayout { view.setNeedsLayout() }
            else if pendingFollow {
                pendingFollow = false
                retarget(immediate:!new.motion)
            } else if didClick || old?.active != new.active || old?.follow != new.follow {
                retarget(immediate:!new.motion)
            }
        }

        private func sampleModel(force:Bool = false, allowRetarget:Bool = true) {
            guard let d = data else { return }
            let position = d.timing.displayClockPosition
            // An exhausted or unknown visual clock must not keep waking UI.
            if modelLink?.isEnabled == true && !d.timing.isVisualClockAdvancing {updateModelLink()}
            guard force || position != lastSamplePosition || clickIndex != nil else { return }
            lastSamplePosition = position
            let next = position == nil && d.document.isTimed
                ? Lyrics.Focus(first:focus.first,active:[],interlude:nil) : d.document.focus(at:position)
            let oldClick = clickIndex
            if next.first == clickIndex || CACurrentMediaTime() >= clickExpires { clickIndex = nil }
            let changed = next != focus
            if next.interlude != focus.interlude {
                // Retain the disappearing gap through its final height report.
                if let prior = focus.interlude { interludeTransitions.insert(prior) }
                if let upcoming = next.interlude { interludeTransitions.insert(upcoming) }
            }
            if changed || oldClick != clickIndex || force {
                rebaseFocus(clickIndex ?? next.active.last ?? next.first)
            }
            focus = next
            if !geometryBusy && !pendingLayout { updateRows(refreshContent:true) }
            if allowRetarget,position != nil, changed || oldClick != clickIndex { retarget(immediate:!d.motion) }
            schedulePrefetch()
        }

        // Standalone accompaniment is absent outside its visibility interval,
        // so its unmeasured extent is zero, not a phantom 68-point row.
        private func estimatedHeights(_ document:Lyrics)->[CGFloat] {
            document.entries.map { entry in
                if document.isTimed, case .line(let line, _) = entry, line.isBackground { return 0 }
                return 68
            }
        }

        private func rebuildFrames(startingAt requestedStart:Int = 0) {
            let start:Int
            if frames.count != heights.count {
                frames = Array(repeating:.zero,count:heights.count)
                start = 0
            } else { start = min(max(0,requestedStart),heights.count) }
            var y = start > 0 ? frames[start-1].maxY : 0
            for i in start..<heights.count {
                frames[i] = CGRect(x:rowLeft,y:y,width:rowWidth,height:heights[i])
                y += heights[i]
            }
            let size = CGSize(width:lastSize.width,height:y)
            if scroll.contentSize != size { scroll.contentSize = size }
            for (index,row) in attached where index >= start && frames.indices.contains(index) {
                setRowFrame(row,frames[index])
            }
        }

        // Binary lookup into monotonic measured content geometry.
        private func firstRow(afterY y:CGFloat)->Int {
            var lo=0, hi=frames.count
            while lo<hi {
                let mid=(lo+hi)/2
                if frames[mid].maxY <= y { lo=mid+1 } else { hi=mid }
            }
            return lo
        }

        private func updateRows(refreshContent:Bool = false) {
            guard acceptsRows, !geometryBusy, !pendingLayout, !frames.isEmpty,
                  let d = data, frames.count == d.document.entries.count,
                  frames.count == heights.count, lastSize.width > 1 else { return }
            let visible = scroll.bounds.insetBy(dx:0,dy:-keepAlive)
            let first = firstRow(afterY:visible.minY)
            var end = first
            while end < frames.count, frames[end].minY < visible.maxY { end += 1 }
            let range = first..<end
            let target = clickIndex ?? focus.first
            var extras = Set<Int>()
            if d.follow && !manual {
                if frames.indices.contains(target), !range.contains(target) { extras.insert(target) }
                if let gap = focus.interlude, frames.indices.contains(gap), !range.contains(gap) {
                    extras.insert(gap)
                }
            }
            // The binary visible-range lookup may skip zero-height vocals at
            // its boundary. Mount newly active ones in the visible band even
            // while manually browsing, or at the current auto-follow focus.
            for index in focus.active where heights.indices.contains(index) && heights[index] == 0 && !range.contains(index) {
                let y = frames[index].minY
                if (d.follow && !manual) || (y >= visible.minY && y < visible.maxY) { extras.insert(index) }
            }
            preparedAhead.formIntersection(rangePrefetch(after:range))
            extras.formUnion(preparedAhead)
            if range == mountedRange && extras == mountedExtraTargets {
                guard refreshContent else { return }
                geometryBusy = true
                for (index,row) in attached { configureRow(row,index:index) }
                geometryBusy = false
                flushHeightsSoon()
                return
            }
            geometryBusy = true
            mountedRange = range
            mountedExtraTargets = extras
            var wanted = Set(range)
            wanted.formUnion(extras)
            for index in Array(attached.keys) where !wanted.contains(index) { detachRow(index) }
            for index in wanted.sorted() {
                if let existing = attached[index] {
                    if refreshContent { configureRow(existing,index:index) }
                } else {
                    let row = attachRow(index)
                    configureRow(row,index:index)
                }
            }
            ordered = nodes.keys.sorted(by:>)
            geometryBusy = false
            flushHeightsSoon()
        }

        private func rangePrefetch(after range:Range<Int>)->Range<Int> {
            range.upperBound..<min(frames.count,range.upperBound+prefetchLimit)
        }

        // Never start a shaping task from scrollViewDidScroll's synchronous
        // callback. A stable 30Hz model sample schedules at most one actual
        // row per turn; the subsequent sentence transition reuses it.
        private func schedulePrefetch() {
            guard !prefetchScheduled, acceptsRows, !geometryBusy, !pendingLayout,
                  !manual, began == nil, let d = data, d.active && d.follow,
                  let range = mountedRange,
                  rangePrefetch(after:range).contains(where:{ attached[$0] == nil }) else { return }
            let generation = rowGeneration
            prefetchScheduled = true
            DispatchQueue.main.async { [weak self] in
                guard let self,self.rowGeneration == generation else { return }
                self.prefetchScheduled = false
                self.prefetchOne()
            }
        }

        private func prefetchOne() {
            guard acceptsRows, !geometryBusy, !pendingLayout, !manual, began == nil,
                  let d = data, d.active && d.follow, let range = mountedRange,
                  let index = rangePrefetch(after:range).first(where:{ attached[$0] == nil }) else { return }
            geometryBusy = true
            preparedAhead.insert(index)
            mountedExtraTargets.insert(index)
            let row = attachRow(index)
            configureRow(row,index:index)
            // Use the real, retained hosting row and CoreText/CA hierarchy.
            // Its geometry report is batched in the existing measurement flush.
            row.host.view.setNeedsLayout()
            row.host.view.layoutIfNeeded()
            ordered = nodes.keys.sorted(by:>)
            geometryBusy = false
            flushHeightsSoon()
        }

        private func attachRow(_ index:Int)->Row {
            let row:Row
            if let cached = retained.removeValue(forKey:index) {
                retainedOrder.removeAll { $0 == index }
                row = cached
            } else {
                row = Row()
                row.host.safeAreaRegions = []
                row.host.sizingOptions = .intrinsicContentSize
                row.host.view.backgroundColor = .clear
                row.host.view.clipsToBounds = false
                row.container.backgroundColor = .clear
                row.container.clipsToBounds = false
            }
            row.index = index
            row.id = data?.document.entries[index].id ?? ""
            row.isAttached = true
            if let data, row.feed.snapshot != data.timing { row.feed.snapshot = data.timing }
            attached[index] = row
            addChild(row.host)
            scroll.addSubview(row.container)
            row.container.addSubview(row.host.view)
            setRowFrame(row,frames[index])
            row.host.didMove(toParent:self)
            let generation = rowGeneration
            row.feed.reportHeight = { [weak self,weak row] height in
                guard let self, let row, row.isAttached, self.rowGeneration == generation,
                      self.attached[index] === row else { return }
                self.queueHeight(height,index:index)
            }
            if nodes[index] == nil { nodes[index] = Node() }
            row.host.view.transform = .identity
            return row
        }

        private func detachRow(_ index:Int) {
            guard let row = attached.removeValue(forKey:index) else { return }
            preparedAhead.remove(index)
            row.isAttached = false
            row.feed.reportHeight = nil
            row.host.willMove(toParent:nil)
            row.host.view.transform = .identity
            row.host.view.removeFromSuperview()
            row.container.removeFromSuperview()
            row.host.removeFromParent()
            nodes.removeValue(forKey:index)
            // Detached views stop their frame-clock work via didMoveToWindow.
            // Keep a bounded per-index cache so revisiting a line preserves its shaping.
            retained[index] = row
            retainedOrder.removeAll { $0 == index }
            retainedOrder.append(index)
            while retainedOrder.count > cacheLimit {
                let oldest = retainedOrder.removeFirst()
                retained.removeValue(forKey:oldest)
            }
        }

        private func setRowFrame(_ row:Row,_ frame:CGRect) {
            // The outer container stays in scroll geometry while the inner
            // retained lyric view carries the independent spring transform.
            guard row.container.frame != frame || row.host.view.bounds.size != frame.size else { return }
            UIView.performWithoutAnimation {
                row.container.frame = frame
                row.host.view.bounds = CGRect(origin:.zero,size:frame.size)
                row.host.view.center = CGPoint(x:frame.width/2,y:frame.height/2)
            }
        }

        private func clearRows() {
            rowGeneration &+= 1
            for index in Array(attached.keys) { detachRow(index) }
            retained.removeAll(); retainedOrder.removeAll()
            nodes.removeAll(); ordered.removeAll()
            mountedRange=nil;mountedExtraTargets.removeAll()
            preparedAhead.removeAll();prefetchScheduled=false;interludeTransitions.removeAll()
        }

        private func configureRow(_ row:Row,index:Int) {
            guard let d = data, d.document.entries.indices.contains(index) else { return }
            let selected = focus.active.contains(index)
            let previousTimed = row.key?.active == true || row.key?.gap == true
            let gap = focus.interlude == index
            let first = focus.active.first ?? focus.first, last = focus.active.last ?? focus.first
            let distance = d.document.isTimed && d.blur ? max(0,first-index,index-last) : 0
            let position = lastSamplePosition ?? d.timing.displayClockPosition
            let backingVisibility:[Bool]
            switch d.document.entries[index] {
            case .line(let line,let backing):
                let vocalRows = line.isBackground ? [line] : backing
                backingVisibility = vocalRows.map { backingLine in
                    !d.document.isTimed ||
                    (position.map { time in
                        time >= min(backingLine.start ?? 0,line.start ?? 0) &&
                        time < max(backingLine.end ?? .infinity,line.end ?? .infinity)
                     } ?? false)
                }
            }
            let key = RowKey(active:selected,distance:distance,gap:gap,browsing:manual,
                             enabled:d.active,motion:d.motion,typography:d.typography,
                             reading:d.reading,translation:d.translation,karaoke:d.karaoke,canSeek:d.canSeek,
                             backingVisibility:backingVisibility)
            // Every mounted row, including off-focus enhanced/backing text,
            // must consume discontinuities before its retained renderer resumes.
            let clockStateChanged = row.feed.snapshot.status != d.timing.status ||
                row.feed.snapshot.elapsedKnown != d.timing.elapsedKnown ||
                row.feed.snapshot.visualClockRevision != d.timing.visualClockRevision
            if d.document.isTimed && (selected || gap || previousTimed || clockStateChanged) ||
               row.revision != d.revision || row.key?.enabled != d.active ||
               row.key?.karaoke != d.karaoke || row.key?.backingVisibility != backingVisibility {
                if row.feed.snapshot != d.timing { row.feed.snapshot = d.timing }
            }
            let previous = row.key
            let revisionChanged = row.revision != d.revision
            let layoutChanged = revisionChanged || previous?.gap != key.gap ||
                previous?.typography != key.typography || previous?.reading != key.reading ||
                previous?.translation != key.translation || previous?.karaoke != key.karaoke ||
                previous?.backingVisibility != key.backingVisibility
            let rebuild = layoutChanged || previous?.active != key.active ||
                previous?.enabled != key.enabled || previous?.motion != key.motion || previous?.canSeek != key.canSeek
            if previous != key || revisionChanged {
                row.key = key; row.revision = d.revision
                // Radius/manual are rendering state only; leave the actual
                // SwiftUI content root untouched on distance-only updates.
                row.feed.animates = d.motion
                row.feed.manual = manual
                row.feed.radius = CGFloat(distance)*3
                if rebuild {
                    let visualFocus = focus, builder = d.row
                    row.feed.build = { builder(index,visualFocus,$0) }
                }
            }
            if layoutChanged || row.measuredWidth != rowWidth {
                row.measuredWidth = rowWidth
                let actual = row.host.sizeThatFits(in:CGSize(width:rowWidth,height:.greatestFiniteMagnitude))
                queueHeight(actual.height,index:index)
            }
        }

        private func queueHeight(_ height:CGFloat,index:Int) {
            guard height.isFinite, height >= 0, heights.indices.contains(index) else { return }
            let scale = max(1,view.window?.screen.scale ?? traitCollection.displayScale)
            let rounded = ceil(height * scale) / scale
            guard abs(heights[index] - rounded) >= 0.5 / scale else {
                pendingHeights.removeValue(forKey:index)
                return
            }
            pendingHeights[index] = rounded
            flushHeightsSoon()
        }

        private func flushHeightsSoon() {
            guard !pendingHeights.isEmpty, !heightFlushScheduled else { return }
            heightFlushScheduled = true
            DispatchQueue.main.async { [weak self] in self?.flushHeights() }
        }

        private func flushHeights() {
            heightFlushScheduled = false
            guard !pendingHeights.isEmpty, !pendingLayout else { return }
            guard !geometryBusy else { flushHeightsSoon(); return }
            let updates = pendingHeights
            pendingHeights.removeAll()
            let visible = min(frames.count-1,firstRow(afterY:scroll.bounds.minY))
            let focusIndex = clickIndex ?? focus.first
            // A settled automatic follow (including caption reflow) owns its
            // focused item, whereas manual browsing owns the visible item.
            let settledFollowing = !manual && data?.active == true && data?.follow == true &&
                ((requested == focusIndex && began == nil) || !reflows.isEmpty)
            let anchor = settledFollowing && frames.indices.contains(focusIndex) ? focusIndex : visible
            let oldTop = frames.indices.contains(anchor) ? frames[anchor].minY : 0
            // Capture before changing contentSize, which UIKit may clamp.
            let oldOffset = scroll.contentOffset.y
            var interludeShifts:[(Int,CGFloat)] = []
            geometryBusy = true
            for (index,height) in updates where heights.indices.contains(index) {
                if interludeTransitions.contains(index) {
                    let delta = height-heights[index]
                    if delta != 0 { interludeShifts.append((index,delta)) }
                    if focus.interlude != index { interludeTransitions.remove(index) }
                }
                heights[index] = height
            }
            rebuildFrames(startingAt:updates.keys.min() ?? 0)
            // Keep currently visible content stationary when a preceding
            // row's measurement changes. Shift the ongoing cubic's endpoints
            // too, avoiding a discontinuity in the spring-chain scroll delta.
            if frames.indices.contains(anchor) {
                let shift = frames[anchor].minY-oldTop
                let proposed=oldOffset+shift
                let adjusted=manual ? proposed : max(-scroll.contentInset.top,min(proposed,scroll.contentSize.height+scroll.contentInset.bottom-scroll.bounds.height))
                if (shift != 0 || !manual), scroll.contentOffset.y != adjusted {
                    scroll.setContentOffset(CGPoint(x:0,y:adjusted),animated:false)
                }
                let applied=scroll.contentOffset.y-oldOffset
                origin += applied; destination += applied; lastOffset += applied
            }
            // An interlude's dots are leading content. Move subsequent spring
            // coordinates exactly once, allowing their presentation to settle
            // from the previous geometry. An anchor compensation above has
            // already consumed any shift preceding that anchor.
            if ticking && !manual && !interludeShifts.isEmpty {
                CATransaction.begin(); CATransaction.setDisableActions(true)
                for (gap,delta) in interludeShifts where gap >= anchor {
                    for (index,var node) in Array(nodes) where index > gap {
                        node.offset -= delta
                        nodes[index] = node
                        if let row = attached[index] {
                            var transform = CATransform3DIdentity
                            transform.m42 = node.offset
                            row.host.view.layer.transform = transform
                        }
                    }
                }
                CATransaction.commit()
            }
            geometryBusy = false
            updateRows()
            if reflows.isEmpty { retarget(immediate:false) }
            schedulePrefetch()
        }

        func captionReflow(_ source:UIView,working:Bool) {
            let id = ObjectIdentifier(source)
            if working {
                if reflows.insert(id).inserted && reflows.count == 1 {
                    requested = nil; stopMotion()
                }
            } else if reflows.remove(id) != nil && reflows.isEmpty {
                // Wait for the final intrinsic-size report before following.
                DispatchQueue.main.async { [weak self] in self?.retarget(immediate:false) }
            }
        }

        func scrollViewDidScroll(_ scrollView:UIScrollView) { updateRows() }

        func scrollViewWillBeginDragging(_ scrollView:UIScrollView) {
            resume?.cancel(); resume=nil
            manual=true; clickIndex=nil; requested=nil
            stopMotion(); data?.interaction(); data?.browsingChanged(true)
            updateRows(refreshContent:true)
        }
        func scrollViewDidEndDragging(_ scrollView:UIScrollView,willDecelerate decelerate:Bool) {
            if !decelerate { data?.browsingChanged(false); scheduleResume() }
        }
        func scrollViewDidEndDecelerating(_ scrollView:UIScrollView) { data?.browsingChanged(false); scheduleResume() }
        private func scheduleResume() {
            resume?.cancel()
            resume=Task { @MainActor [weak self] in
                do { try await Task.sleep(for:.milliseconds(2500)) } catch { return }
                guard let self, data?.active == true else { return }
                manual=false; updateRows(refreshContent:true); retarget(immediate:false)
            }
        }

        private func rebaseFocus(_ new:Int) {
            let old=lastFocus
            for (index,var node) in Array(nodes) where (index<=old) != (index<=new) {
                node.velocity += index<=old ? -scrollVelocity : scrollVelocity
                nodes[index]=node
            }
            lastFocus=new
        }

        private func target(_ index:Int)->CGFloat {
            let y=frames[index].minY-scroll.contentInset.top
            return max(-scroll.contentInset.top,min(y,scroll.contentSize.height+scroll.contentInset.bottom-scroll.bounds.height))
        }

        private func retarget(immediate:Bool) {
            let index=clickIndex ?? focus.first
            guard acceptsRows, reflows.isEmpty, let d=data, d.follow, d.active, !manual,
                  !pendingLayout, scroll.bounds.height>0, frames.indices.contains(index) else { return }
            // Ensure the requested row is mounted even on a long seek; its
            // measured height is applied by the normal geometry flush.
            updateRows()
            let y=target(index)
            let sameTarget = requested == index
            if !immediate, sameTarget, abs(y-destination)<0.5 { return }
            let now = CACurrentMediaTime()
            let oldStart = began
            // A geometry correction retargets the existing follow immediately,
            // carrying its last physical velocity and remaining deadline.
            // A genuinely new lyric still uses Accompanist's full 650ms spec.
            let remaining = oldStart.map { max(1.0/120,followDuration-(now-$0)) }
            requested=index; origin=scroll.contentOffset.y; destination=y; initialVelocity=scrollVelocity
            if immediate || !d.motion || (sameTarget && oldStart == nil) {
                scroll.setContentOffset(CGPoint(x:0,y:y),animated:false)
                lastOffset=scroll.contentOffset.y
                if immediate || !d.motion { stopMotion() }
                return
            }
            if abs(y-origin)<0.5 && !ticking { return }
            followDuration = sameTarget ? (remaining ?? 0.650) : 0.650
            began=now; lastOffset=origin
            if !ticking {
                at=now; ticking=true; BellLyricFrameClock.shared.add(self)
            }
        }

        func advanceLyricFrame(_ now:CFTimeInterval)->Bool {
            guard let d=data,d.active,d.follow,!manual,
                  view.window?.windowScene?.activationState == .foregroundActive else {
                stopMotion(); return false
            }
            let dt=CGFloat(max(0.00001,min(0.05,now-at))); at=now
            if let start=began {
                let p=CGFloat(min(1,max(0,(now-start)/followDuration)))
                let y=origin+(destination-origin)*bellLyricEase(p)+initialVelocity*CGFloat(followDuration)*p*(1-p)*(1-p)
                scroll.setContentOffset(CGPoint(x:0,y:y),animated:false)
                let offset=scroll.contentOffset.y,delta=offset-lastOffset
                scrollVelocity=delta/dt; lastOffset=offset
                for (index,var node) in Array(nodes) where index>lastFocus {
                    node.offset+=delta; nodes[index]=node
                }
                if p>=1 {
                    began=nil;scrollVelocity=0
                    schedulePrefetch()
                }
            }
            // Preserve Accompanist's coupled 220/19/0.45/0.12/0.6 model
            // and integration order. No dictionary subscript is held during
            // a UIKit callback, and no row geometry is measured in this loop.
            let steps=max(1,Int(ceil(dt*240))),h=dt/CGFloat(steps)
            var state=nodes
            for _ in 0..<steps {
                for index in ordered {
                    guard var node=state[index] else { continue }
                    let response=max(0.6,1-CGFloat(max(0,index-lastFocus))*0.12)
                    let dest=index>lastFocus ? (state[index-1]?.offset ?? 0)*0.45 : 0
                    node.velocity+=(-220*response*(node.offset-dest)-19*pow(response,0.3)*node.velocity)*h
                    node.offset+=node.velocity*h
                    if abs(node.offset)>scroll.bounds.height {
                        node.offset=max(-scroll.bounds.height,min(scroll.bounds.height,node.offset));node.velocity=0
                    }
                    state[index]=node
                }
            }
            nodes=state
            CATransaction.begin();CATransaction.setDisableActions(true)
            for (index,row) in attached {
                // Move the retained view without changing its logical frame.
                var transform=CATransform3DIdentity
                transform.m42=state[index]?.offset ?? 0
                if !CATransform3DEqualToTransform(row.host.view.layer.transform,transform) {row.host.view.layer.transform=transform}
            }
            CATransaction.commit()
            if began==nil && !state.values.contains(where:{abs($0.offset)>0.08 || abs($0.velocity)>0.08}) {
                stopMotion()
            }
            return ticking
        }

        private func stopMotion() {
            BellLyricFrameClock.shared.remove(self)
            ticking=false;began=nil;scrollVelocity=0
            nodes=nodes.mapValues{_ in Node()}
            CATransaction.begin();CATransaction.setDisableActions(true)
            for row in attached.values { row.host.view.layer.transform = CATransform3DIdentity }
            CATransaction.commit()
        }

        func stop() {
            acceptsRows=false
            modelLink?.isEnabled=false
            resume?.cancel();resume=nil
            manual=false;clickIndex=nil;requested=nil;reflows.removeAll()
            stopMotion()
            clearRows()
            pendingHeights.removeAll()
        }
    }
}
