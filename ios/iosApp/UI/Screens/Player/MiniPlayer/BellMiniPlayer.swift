// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVKit
import MediaPlayer
import SwiftUI
import UIKit

/// Measured from the capsule the shell actually offered, not UIScreen or a size class.
/// Full -> transport-only tablet -> phone. The different thresholds preserve 44pt touch
/// targets rather than copying Android's 32dp slots. The thresholds themselves never animate.
private enum MiniArrangement: Equatable {
    case phone, tablet, full
    static let hit: CGFloat = 44
    static let mediumWidth: CGFloat = 8 + 5 * hit + 4 + 104 + 8
    static let fullWidth = mediumWidth + 3 * hit

    static func fitting(_ width: CGFloat, tablet: Bool, previous: Self?) -> Self {
        guard tablet else { return .phone }
        if width >= fullWidth + (previous == nil || previous == .full ? 0 : 8) { return .full }
        if width >= mediumWidth + (previous == .phone ? 10 : 0) { return .tablet }
        return .phone
    }
}

private enum MiniSlot: Equatable { case metadata, shuffle, previous, play, next, repeatMode, more, lyrics, queue }

/// Each transport has a single identity at both ends of the transition. Clamp using this
/// frame's interior before placing retained subviews: a resize can jump both thresholds.
private struct MiniSlotPlacement: AnimatableModifier {
    let slot: MiniSlot
    let width: CGFloat
    let height: CGFloat
    let rtl: Bool
    var wide: CGFloat
    var extras: CGFloat
    var phoneNext: CGFloat
    var animatableData: AnimatablePair<CGFloat, AnimatablePair<CGFloat, CGFloat>> {
        get { .init(wide, .init(extras, phoneNext)) }
        set { wide = newValue.first; extras = newValue.second.first; phoneNext = newValue.second.second }
    }

    func body(content: Content) -> some View {
        let dim = geometry()
        // Position relative to centre using logical edges, including the RTL layout.
        return content
            .frame(width: max(0, dim.box.width), height: height)
            .clipped()
            .contentShape(Rectangle())
            .opacity(dim.alpha)
            .allowsHitTesting(dim.enabled)
            .accessibilityHidden(!dim.enabled)
            .disabled(!dim.enabled)
            .frame(width: width, height: height, alignment: .center)
            .offset(x: (rtl ? -1 : 1) * (dim.box.midX - width/2), y: dim.dy)
    }

    private func geometry() -> (box: CGRect, dy: CGFloat, alpha: Double, enabled: Bool) {
        let w = max(0, width), hit = min(MiniArrangement.hit, w)
        // In an exceptionally narrow collapsed dock keep one usable opener rather
        // than drawing two partial buttons; its full player still has transport.
        if w < 2 * MiniArrangement.hit {
            let media = slot == .metadata
            return (.init(x:0,y:0,width:media ? w : 0,height:height),0,media ? 1 : 0,
                    media && w >= MiniArrangement.hit)
        }
        let end = w - min(8, max(0,(w-2*hit)/2))
        func clamp(_ x: CGFloat) -> CGFloat { min(1, max(0, x)) }
        func lerp(_ a: CGFloat, _ b: CGFloat, _ p: CGFloat) -> CGFloat { a + (b-a)*p }
        let wideFloor: CGFloat = 176
        let t = min(clamp(wide), clamp((w-wideFloor)/(MiniArrangement.mediumWidth-wideFloor)))
        let a = min(clamp(extras), clamp((w-MiniArrangement.mediumWidth)/(3*MiniArrangement.hit)))
        let lead = lerp(min(12, max(0,end-2*hit)), 8, t)
        let mobileNext = min(clamp(phoneNext), clamp((end-lead-hit-78)/MiniArrangement.hit))
        let nw = hit * lerp(mobileNext, 1, t)
        let mobilePlay = max(0, end-hit-hit*mobileNext)
        let playX = min(lerp(mobilePlay, lead+2*hit, t), max(0, end-hit-nw))
        let afterNext = playX + hit + nw
        let accessoryX = end - 3*hit*a
        let mediaX = lerp(lead, lead+5*hit+4, t)
        let mediaEnd = lerp(mobilePlay, accessoryX, t)
        let crossing = 4*t*(1-t)
        let inFlight = t > 0.001 && t < 0.999
        var x: CGFloat = 0, slotWidth = hit, y: CGFloat = 0, opacity: CGFloat = 1
        var enabled = true
        switch slot {
        case .metadata:
            x = mediaX; slotWidth = max(0, mediaEnd-mediaX)
            opacity = 1 - 0.38*crossing
            enabled = !inFlight && slotWidth >= MiniArrangement.hit
        case .shuffle, .previous, .repeatMode:
            switch slot {
            case .shuffle: x = lead
            case .previous: x = lead + hit*t
            default: x = afterNext
            }
            opacity = t*t
            enabled = t >= 0.999
        case .play:
            x = playX; y = -4*crossing; opacity = 1-0.40*crossing
        case .next:
            x = playX + hit; slotWidth = nw; y = -4*crossing
            opacity = clamp(nw/MiniArrangement.hit)*(1-0.40*crossing)
            enabled = nw >= MiniArrangement.hit-0.01
        case .more, .lyrics, .queue:
            let n: CGFloat = slot == .more ? 0 : slot == .lyrics ? 1 : 2
            x = accessoryX + n*hit*a; slotWidth = hit*a; opacity = a*a
            enabled = a >= 0.999 && !inFlight
        }
        return (.init(x:x, y:0, width:slotWidth, height:height), y, Double(opacity),
                enabled && slotWidth >= MiniArrangement.hit-0.01)
    }
}

@MainActor
struct BellMiniPlayer: View {
    let model: BellModel
    let item: Item
    let expand: () -> Void
    var openPanel: ((BellPlayerPanel) -> Void)? = nil
    var tabletMode = false
    var contentVisible = true
    var onArtworkFrame: (CGRect) -> Void = { _ in }
    var hideArtwork = false
    var onPull: (CGFloat) -> Void = { _ in }
    var finishPull: (CGFloat,CGFloat) -> Void = { _,_ in }
    // As in Apple's Music accessory example, inline/expanded comes from the
    // TabView hosting this content, not a custom scroll offset or screen class.
    var compact = false
    var nativeHeight:CGFloat=0
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.layoutDirection) private var direction
    @ScaledMetric(relativeTo: .subheadline) private var accessibleHeight: CGFloat = 52
    @State private var previous: MiniArrangement?
    @State private var menuSheet = false

    var body: some View {
        GeometryReader { g in
            let w = max(0, g.size.width), h = g.size.height
            let mode = MiniArrangement.fitting(w, tablet:tabletMode && !compact && !typeSize.isAccessibilitySize, previous:previous)
            let mobileNext = !compact && w >= 186
            // 24B156 BottomPlayerViewController: only non-inline regular
            // accessory with real height >= scaled 64 enters wideTall (raw3).
            // The native label sizing branch is independent of spare
            // transport width: regular and wide use the same text styles.
            let tallThreshold=max(CGFloat(64),UIFontMetrics(forTextStyle:.body).scaledValue(for:64))
            let tall=tabletMode && !compact && nativeHeight>=tallThreshold
            let maxTextSize:DynamicTypeSize=tall ? .accessibility1:.xxxLarge
            let configure: (MiniSlot) -> MiniSlotPlacement = { slot in
                MiniSlotPlacement(slot:slot,width:w,height:h,rtl:direction == .rightToLeft,
                                  wide:mode != .phone ? 1 : 0,extras:mode == .full ? 1 : 0,
                                  phoneNext:mobileNext ? 1 : 0)
            }
            let playing = model.displayPlayback.status == .playing
            ZStack {
                MiniMediaContact(model:model,item:item,compact:!tall,maximumFontTypeSize:maxTextSize,
                                 visible:contentVisible && model.sceneActive && !menuSheet, expand:expand, onArtworkFrame:onArtworkFrame, hideArtwork:hideArtwork, onPull:onPull, finishPull:finishPull)
                    .modifier(configure(.metadata))
                BellMiniPlaybackIcon(systemName:"shuffle",label:"Shuffle",pointSize:16,active:model.queueShuffle,
                                 action:model.toggleShuffle)
                    .disabled(model.remoteTargetID != nil).modifier(configure(.shuffle))
                BellMiniPlaybackIcon(systemName:"backward.fill",label:"Previous track",pointSize:18) { model.step(-1) }
                    .disabled(!model.displayCanPrevious).modifier(configure(.previous))
                BellMiniPlaybackIcon(systemName:playing ? "pause.fill" : "play.fill",label:playing ? "Pause" : "Play",
                                 action:model.toggle).modifier(configure(.play))
                BellMiniPlaybackIcon(systemName:"forward.fill",label:"Next track",pointSize:19) { model.step(1) }
                    .disabled(!model.displayCanNext).modifier(configure(.next))
                BellMiniPlaybackIcon(systemName:model.queueRepeat == .one ? "repeat.1" : "repeat",label:model.queueRepeat == .one ? "Repeat one":"Repeat all",
                                 pointSize:16,active:model.queueRepeat != .none,action:model.cycleRepeat)
                    .disabled(model.remoteTargetID != nil).modifier(configure(.repeatMode))
                BellTrackMenu(model:model,item:item,onSheet:{ menuSheet = $0 },hasShareableLyrics:(mode == .full && contentVisible && model.sceneActive) ? nil : false).foregroundStyle(.primary).modifier(configure(.more))
                BellMiniPlaybackIcon(systemName:"quote.bubble.fill",label:"Lyrics",pointSize:18) { openPanel?(.lyrics) }
                    .disabled(openPanel == nil || !model.supportsLyrics).modifier(configure(.lyrics))
                BellMiniPlaybackIcon(systemName:"list.bullet",label:"Queue",pointSize:18) { openPanel?(.queue) }
                    .disabled(openPanel == nil).modifier(configure(.queue))
            }
            .clipped()
            .animation(previous == nil || reduced || voiceOver ? nil : .easeInOut(duration: 0.22), value:mode)
            .animation(reduced || voiceOver ? nil : .easeInOut(duration: 0.17), value:mobileNext)
            .onChange(of:mode,initial:true) { _, now in previous = now }
        }
        .frame(height:typeSize.isAccessibilitySize ? min(112,max(62,accessibleHeight)) : (compact ? 44 : 48))
        // tabViewBottomAccessory owns the native material; do not stack another glass plate.
    }
}

// Resting accessory and interactive viewport both get dynamic foreground
// colors from their native glass environment. Do not use the full-screen
// player's white ink for these icons.
@MainActor private struct BellMiniPlaybackIcon: View {
    let systemName:String
    let label:LocalizedStringKey
    var pointSize:CGFloat=20
    var active=false
    let action:()->Void
    var body:some View {
        Button(action:action) {
            MiniAdaptiveSymbol(name:systemName,size:pointSize,active:active)
                .frame(width:pointSize+4,height:pointSize+4)
                .frame(maxWidth:.infinity,maxHeight:.infinity)
                .contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel(label)
            .accessibilityAddTraits(active ? [.isSelected]:[])
    }
}
@MainActor private struct MiniAdaptiveSymbol:UIViewRepresentable {
    let name:String
    let size:CGFloat
    let active:Bool
    func makeUIView(context:Context)->UIImageView {
        let image=UIImageView()
        image.contentMode = .center
        image.isAccessibilityElement=false
        return image
    }
    func updateUIView(_ image:UIImageView,context:Context){
        let config=UIImage.SymbolConfiguration(pointSize:size,weight:.semibold)
        image.image=UIImage(systemName:name,withConfiguration:config)?.withRenderingMode(.alwaysTemplate)
        image.tintColor=active ? UIColor(BellChrome.accent):.label
    }
}
