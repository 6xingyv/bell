// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVKit
import MediaPlayer
import SwiftUI
import UIKit

struct BellPlaybackContactOwner: Hashable {
    let account: Int
    let route: String?
    let group: String?
    let source: String
    let entry: String?
    struct Scope: Hashable { let account:Int; let route:String?; let group:String? }
    var scope: Scope { .init(account:account,route:route,group:group) }
    @MainActor init(_ model: BellModel) {
        account = model.accountEpoch
        let currentRoute = model.remoteTargetID
        route = currentRoute
        group = model.listening.group?.id
        source = model.displayItem?.id ?? ""
        entry = currentRoute == nil ? model.queue.currentID : model.outputDevice?.playingEntryID
    }
}

private struct MiniSwipeSong: Equatable {
    let entry: String
    let item: Item
    // Metadata/art updates should not invalidate a gesture, but reordering and duplicates must.
    static func ==(l: Self, r: Self) -> Bool { l.entry == r.entry && l.item.id == r.item.id }
}

@MainActor
struct MiniMediaContact: View {
    let model: BellModel
    let item: Item
    let compact: Bool
    var maximumFontTypeSize:DynamicTypeSize = .xxxLarge
    let visible: Bool
    let expand: () -> Void
    let onArtworkFrame: (CGRect) -> Void
    let hideArtwork: Bool
    let onPull: (CGFloat) -> Void
    let finishPull: (CGFloat,CGFloat) -> Void
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.locale) private var locale
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.layoutDirection) private var direction
    private struct DragSession {
        var owner: BellPlaybackContactOwner
        var horizontal: Bool
        var forward: Bool
        var candidate: MiniSwipeSong?
    }
    @Environment(\.bellMiniPlayerReturnFocus) private var returnFocus
    @AccessibilityFocusState private var openerFocused: Bool
    private struct Mark {
        let owner: BellPlaybackContactOwner
        let item: Item
        var artwork: UIImage?
        let preceding: String?
        let following: String?
    }
    // Whether a command should be sent is decided solely by the gesture handler.
    // Both local/remote callbacks and a confirmed swipe use this same presentation.
    private enum Stage: Equatable { case awaiting, returning, confirmed }
    private struct Settle {
        var ticket = UUID()
        let origin: BellPlaybackContactOwner
        let from: Item
        let oldArt: UIImage?
        let incoming: Item?
        let targetEntry: String?
        var destination: BellPlaybackContactOwner?
        var stage: Stage
        // Physical trailing-to-leading sign; zero is an unordered crossfade.
        let sign: CGFloat
        var progress: CGFloat
        func matches(_ actual: BellPlaybackContactOwner) -> Bool {
            origin.scope == actual.scope && incoming?.id == actual.source &&
                targetEntry != nil && targetEntry == actual.entry
        }
    }
    @State private var marqueeGroup = MiniMarqueeGroup()
    @State private var drag: DragSession?
    @State private var settling: Settle?
    @State private var lastMark: Mark?
    @GestureState private var displacement: CGSize? = nil

    private var owner: BellPlaybackContactOwner { .init(model) }
    private var motionAllowed: Bool { visible && scenePhase == .active && !reduced && !voiceOver }
    private var artToken: ObjectIdentifier? {
        model.displayArtworkResolved ? model.currentArtworkImage.map { ObjectIdentifier($0) } : nil
    }
    private var resolvedArt: UIImage? { model.displayArtworkResolved ? model.currentArtworkImage : nil }
    private var presentedSettle: Settle? {
        guard motionAllowed, let p = settling else { return nil }
        let current = owner
        if let destination = p.destination { return destination == current ? p : nil }
        return p.origin == current || (p.stage == .awaiting && p.matches(current)) ? p : nil
    }
    // Consult queue order only on an actual ownership change, never on timeline ticks.
    private func mark(_ current: BellPlaybackContactOwner) -> Mark? {
        guard let song = model.displayItem, song.id == current.source else { return nil }
        var previous: String? = nil, next: String? = nil
        if current.route == nil {
            let q = model.queue
            if let entry = current.entry, let index = q.entries.firstIndex(where:{ $0.id == entry }) {
                // KMP queue and native admitted item may update in different turns.
                guard q.entries[index].item.id == song.id else { return nil }
                if index > 0 { previous = q.entries[index-1].id }
                if index+1 < q.entries.count { next = q.entries[index+1].id }
                else if q.entries.count > 1 && model.queueRepeat == .all { next = q.entries.first?.id }
            }
        } else if let device = model.outputDevice, let entry = current.entry,
                  let index = device.queue.firstIndex(where:{ $0.entryID == entry }) {
            if let listed = device.queue[index].item, listed.id != song.id { return nil }
            if index > 0 { previous = device.queue[index-1].entryID }
            if index+1 < device.queue.count { next = device.queue[index+1].entryID }
        }
        return .init(owner:current,item:song,artwork:resolvedArt,preceding:previous,following:next)
    }

    private func observeOccurrence(_ actual: BellPlaybackContactOwner) {
        guard visible, let fresh = mark(actual) else {
            // Do not swap in a mixed queue/song pair or an old account's cover.
            if !visible || lastMark?.owner.scope != actual.scope { lastMark=nil; settling=nil; drag=nil }
            return
        }
        let old = lastMark
        lastMark = fresh
        guard motionAllowed, let old, old.owner.scope == fresh.owner.scope else {
            drag=nil; settling=nil; return
        }
        if var waiting = settling, waiting.stage == .awaiting, waiting.matches(actual) {
            // Confirm the existing preview from its current position; never send a second command.
            waiting.ticket = UUID(); waiting.stage = .confirmed; waiting.destination = actual
            drag = nil; settling = waiting; return
        }
        guard old.owner != fresh.owner else { return }
        drag = nil
        let changedID = old.item.id != fresh.item.id
        let changedEntry = old.owner.entry != nil && fresh.owner.entry != nil && old.owner.entry != fresh.owner.entry
        guard changedID || changedEntry else { settling=nil; return } // resolving a missing ID is not a skip
        var sign: CGFloat = 0
        if let outgoing = old.owner.entry, let incoming = actual.entry, outgoing != incoming {
            let forward = old.following == incoming || fresh.preceding == outgoing
            let backward = old.preceding == incoming || fresh.following == outgoing
            // In a two-item repeat queue both directions may be possible; do not invent one.
            if forward != backward { sign = (forward == (direction == .leftToRight)) ? -1 : 1 }
        }
        settling = .init(origin:old.owner,from:old.item,oldArt:old.artwork,incoming:fresh.item,
                         targetEntry:actual.entry,destination:actual,stage:.confirmed,sign:sign,progress:0)
    }

    private func driveSettle(_ ticket: UUID?) async {
        guard let ticket, var phase = settling, phase.ticket == ticket, motionAllowed else { return }
        if phase.stage == .awaiting {
            // Held, never displayed as completed before real admission. If no reply arrives,
            // return to the current item; a later genuine change is a new read-only transition.
            try? await Task.sleep(for:.milliseconds(650))
            guard !Task.isCancelled, settling?.ticket == ticket else { return }
            if phase.matches(owner) {
                observeOccurrence(owner)
                if settling?.ticket == ticket { settling = nil } // incoherent queue/song snapshot
                return
            }
            guard owner == phase.origin else { settling=nil; return }
            phase.ticket = UUID(); phase.stage = .returning; settling = phase
            return
        }
        // This task belongs to the mounted phase, so old and incoming lines have both
        // been laid out before interpolation. It is cancelled on a newer occurrence.
        let goal: CGFloat = phase.stage == .confirmed ? 1 : 0
        withAnimation(.easeOut(duration:0.18)) { settling?.progress = goal }
        try? await Task.sleep(for:.milliseconds(190))
        if !Task.isCancelled, settling?.ticket == ticket { settling = nil }
    }

    private func neighbour(forward: Bool) -> MiniSwipeSong? {
        // During a route handoff, don't send a group queue command with a device occurrence or vice versa.
        guard !model.remote.transferBusy, !model.listening.busy,
              model.remoteTargetID == nil || model.listening.group == nil else { return nil }
        if model.remoteTargetID != nil {
            guard let device = model.outputDevice, let active = device.playingEntryID,
                  let index = device.queue.firstIndex(where:{ $0.entryID == active }),
                  device.queue[index].item?.id == item.id else { return nil }
            let dest = index + (forward ? 1 : -1)
            guard device.queue.indices.contains(dest), let id = device.queue[dest].entryID, id != active,
                  let target = device.queue[dest].item else { return nil }
            return .init(entry:id,item:target)
        }
        let q = model.queue
        guard let active = q.currentID, let index = q.entries.firstIndex(where:{ $0.id == active }),
              q.entries[index].item.id == item.id else { return nil }
        var dest = index + (forward ? 1 : -1)
        if forward, dest == q.entries.count, model.queueRepeat == .all { dest = 0 }
        guard q.entries.indices.contains(dest), dest != index else { return nil }
        return .init(entry:q.entries[dest].id,item:q.entries[dest].item)
    }
    private var status: (symbol:String,text:String)? {
        if let device = model.outputDevice {
            return ("airplay.audio", model.displayPlayback.status == .loading ? String(localized:"Buffering…",locale:locale) : String(localized:"Playing on \(device.name)",locale:locale))
        }
        if let group = model.listening.group {
            let n = group.participants.count
            return ("shareplay", String(localized:"\(n) people listening",locale:locale))
        }
        return nil
    }

    var body: some View {
        GeometryReader { g in
            let w = g.size.width, h = g.size.height
            let coverOnly = w < 86
            let art = min(30,max(0,w-4))
            Button(action:expand) {
                HStack(spacing:coverOnly || art == 0 ? 0 : 8) {
                    if art > 0 {
                        ZStack {
                            BellTrackArtwork(model:model,item:item,side:art,radius:5,
                                             animateArtwork:motionAllowed && presentedSettle == nil)
                            if let p = presentedSettle, p.stage == .confirmed, let old = p.oldArt {
                                Image(uiImage:old).resizable().scaledToFill()
                                    .frame(width:art,height:art).clipped()
                                    .opacity(1-Double(p.progress)).accessibilityHidden(true)
                            }
                        }.frame(width:art,height:art)
                            .clipShape(RoundedRectangle(cornerRadius:5,style:.continuous))
                            .opacity(hideArtwork ? 0 : 1)
                            .onGeometryChange(for:CGRect.self) { $0.frame(in:.named("bell.miniplayer.anchor")) } action: { onArtworkFrame($0) }
                            .id(owner.scope).accessibilityHidden(true)
                    }
                    if !coverOnly {
                        GeometryReader { column in caption(width:column.size.width,height:h) }
                    }
                }.frame(width:w,height:h).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Open Now Playing, \(item.title)"))
            .accessibilityValue(Text(verbatim:status?.text ?? item.subtitle))
            .accessibilityFocused($openerFocused)
            .accessibilityShowsLargeContentViewer()
            .accessibilityActions {
                // Queue lookup is on activation, not on every playback tick.
                if model.displayCanPrevious {
                    Button("Previous track") {
                        if visible, let prev = neighbour(forward:false) { model.choose(entryID:prev.entry) }
                        else if visible { model.step(-1) }
                    }
                }
                if model.displayCanNext {
                    Button("Next track") {
                        if visible, let next = neighbour(forward:true) { model.choose(entryID:next.entry) }
                        else if visible { model.step(1) }
                    }
                }
            }
            .highPriorityGesture(swipe(width:w), including:voiceOver ? .subviews : .all)
            .onChange(of:returnFocus) { _, generation in
                if generation != 0, voiceOver, visible { openerFocused = true }
            }
            .onChange(of:displacement == nil) { _, released in
                if released, let remaining = drag {
                    if !remaining.horizontal { finishPull(0, 0) }
                    drag = nil
                }
            }
            .onChange(of:owner,initial:true) { _, now in observeOccurrence(now) }
            .onChange(of:artToken) { _,_ in
                // Async artwork is already loaded by the model; retain only the current
                // proved owner so a changed account/session cannot leak an outgoing image.
                if visible, lastMark?.owner == owner { lastMark?.artwork = resolvedArt }
            }
            .task(id:settling?.ticket) { await driveSettle(settling?.ticket) }
            .onChange(of:motionAllowed) { _, enabled in
                drag = nil; settling = nil; lastMark = enabled ? mark(owner) : nil
            }
            .onChange(of:visible) { _, shown in
                if !shown { lastMark = nil; drag = nil; settling = nil }
            }
            .onDisappear { lastMark = nil; drag = nil; settling = nil }
        }
    }

    private func caption(width: CGFloat, height: CGFloat) -> some View {
        let status = status
        let sliding = drag?.horizontal == true && drag?.owner == owner
        let settle = presentedSettle
        let x = motionAllowed && sliding ? max(-width,min(width,displacement?.width ?? 0)) : 0
        let candidate = settle?.incoming ?? (sliding ? drag?.candidate?.item : nil)
        let sign = settle?.sign ?? (x < 0 ? -1 : 1)
        let offset = settle.map { $0.progress * $0.sign * width } ?? (candidate != nil ? x : x*0.16)
        let fade = settle?.sign == 0
        let amount = Double(settle?.progress ?? 0)
        let origin = settle?.from ?? item
        return VStack(alignment:.leading, spacing:0) {
            if let status {
                HStack(spacing:4) {
                    Image(systemName:status.symbol).font(.system(size:12)).fixedSize()
                    MiniMarquee(text:status.text,moving:marqueeEnabled,typeSize:min(typeSize,maximumFontTypeSize),rtl:direction == .rightToLeft,ink:.status,compact:compact)
                        .frame(minWidth:0,maxWidth:.infinity,alignment:.leading)
                }.frame(width:max(0,width),alignment:.leading).foregroundStyle(Color(uiColor:.systemGreen))
            }
            field(origin.title, incoming:candidate?.title, ink:.title, width:width, offset:offset,
                  incomingOffset:offset-sign*width, fade:fade, amount:amount)
            if status == nil && !typeSize.isAccessibilitySize && (!origin.subtitle.isEmpty || candidate?.subtitle.isEmpty == false) {
                field(origin.subtitle, incoming:candidate?.subtitle, ink:.artist, width:width, offset:offset,
                      incomingOffset:offset-sign*width, fade:fade, amount:amount)
            }
        }.frame(width:max(0,width),height:height,alignment:.leading)
    }

    private var marqueeEnabled: Bool { motionAllowed && !typeSize.isAccessibilitySize }

    private func field(_ value: String, incoming: String?, ink: MiniInk, width: CGFloat, offset: CGFloat,
                       incomingOffset: CGFloat, fade: Bool, amount: Double) -> some View {
        let changes = motionAllowed && incoming != nil && incoming != value
        return ZStack(alignment:.leading) {
            MiniMarquee(text:value,moving:marqueeEnabled && !changes,typeSize:min(typeSize,maximumFontTypeSize),rtl:direction == .rightToLeft,ink:ink,compact:compact,group:marqueeGroup)
                .offset(x:changes ? offset : 0).opacity(changes && fade ? 1-amount : 1)
            if changes, let incoming {
                MiniMarquee(text:incoming,moving:false,typeSize:min(typeSize,maximumFontTypeSize),rtl:direction == .rightToLeft,ink:ink,compact:compact)
                    .offset(x:incomingOffset).opacity(fade ? amount : 1).accessibilityHidden(true)
            }
        }
        // The mask is fixed while the two layers slide. Its opaque centre is the whole
        // assigned text lane; only the extra eight points on either side attenuate.
        .frame(width:max(0,width),alignment:.leading)
        .bellMiniTextEdges()
    }

    private func swipe(width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance:14)
            .updating($displacement) { value,state,_ in state = value.translation }
            .onChanged { value in
                let d = value.translation
                let forward = direction == .rightToLeft ? d.width > 0 : d.width < 0
                guard visible, settling == nil, model.displayItem?.id == item.id else { return }
                if drag == nil {
                    let horizontal = abs(d.width) > abs(d.height)
                    drag = DragSession(owner:owner,horizontal:horizontal,forward:forward,
                                       candidate:horizontal ? neighbour(forward:forward) : nil)
                } else if drag?.horizontal == true, drag?.owner == owner, drag?.forward != forward {
                    drag?.forward = forward; drag?.candidate = neighbour(forward:forward)
                }
                if drag?.horizontal == false { onPull(max(0,-d.height)) }
            }
            .onEnded { value in
                defer { drag = nil }
                guard let s = drag, s.owner == owner, model.displayItem?.id == item.id, visible else { return }
                let d = value.translation, projected = value.predictedEndTranslation
                if !s.horizontal {
                    finishPull(max(0,-d.height), max(0,-projected.height))
                    return
                }
                let dx = d.width, velocity = value.velocity.width
                let candidate = s.candidate
                let progression = width > 0 ? abs(dx) / width : 0
                let positiveSwipe = dx > 0
                // Gliss release gate: actual horizontal speed or half the
                // hosting width; a reversing release always returns.
                let accepted = width > 0 && dx != 0 && velocity.isFinite &&
                    (abs(velocity) > width * 0.5 || progression >= 0.5) &&
                    (positiveSwipe ? velocity >= 0 : velocity <= 0)
                let commit = accepted &&
                    (direction == .rightToLeft ? positiveSwipe : !positiveSwipe) == s.forward &&
                    candidate != nil && candidate == neighbour(forward:s.forward)
                if motionAllowed {
                    // Finger displacement is an affordance, not a server acknowledgement.
                    // Preserve its exact position; settling starts only after real admission.
                    let held = min(1,abs(dx)/max(1,width))*(candidate == nil ? 0.16 : 1)
                    settling = .init(origin:s.owner,from:item,oldArt:resolvedArt,incoming:candidate?.item,
                                     targetEntry:candidate?.entry,destination:nil,stage:commit ? .awaiting : .returning,
                                     sign:dx < 0 ? -1 : 1,progress:held)
                }
                if commit, let candidate { model.choose(entryID:candidate.entry) }
            }
    }
}

private extension View {
    func bellMiniTextEdges() -> some View {
        self
        .padding(.horizontal,8)
        .mask {
            HStack(spacing:0) {
                LinearGradient(colors:[.clear,.white],startPoint:.leading,endPoint:.trailing).frame(width:8)
                Rectangle().fill(.white)
                LinearGradient(colors:[.white,.clear],startPoint:.leading,endPoint:.trailing).frame(width:8)
            }
        }
        .padding(.horizontal,-8)
    }
}
