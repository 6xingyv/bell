// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import QuartzCore

enum MiniInk { case title, artist, status }

/// One group clock for the visible title and subtitle. Only mounted,
/// overflowing labels participate; inactive/transition labels consume no clock.
@MainActor
final class MiniMarqueeGroup {
    private let members = NSHashTable<MiniMarqueeView>.weakObjects()
    private var pending = false

    func register(_ view: MiniMarqueeView) {
        members.add(view)
        schedule()
    }
    func unregister(_ view: MiniMarqueeView) {
        members.remove(view)
        schedule()
    }
    func schedule() {
        guard !pending else { return }
        pending = true
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.pending = false
            let active = self.members.allObjects.filter { $0.animationEligible }
            guard let duration = active.map(\.duration).max(), duration > 0 else { return }
            // A changed group length starts a fresh coordinated cycle.
            // Unchanged members keep their animation and original epoch.
            let now = CACurrentMediaTime()
            let changedDuration = active.contains { member in
                member.animationDuration.map { $0 != duration } ?? false
            }
            if changedDuration { active.forEach { $0.stop() } }
            let begin = active.compactMap(\.animationStart).min() ?? now
            for member in active { member.animate(groupDuration: duration, begin: begin) }
        }
    }
}

struct MiniMarquee: UIViewRepresentable {
    let text: String
    let moving: Bool
    let typeSize: DynamicTypeSize
    let rtl: Bool
    var ink: MiniInk = .title
    var compact = false
    var group: MiniMarqueeGroup? = nil
    func makeUIView(context: Context) -> MiniMarqueeView { .init(frame: .zero) }
    func updateUIView(_ view: MiniMarqueeView, context: Context) {
        view.configure(text, moving: moving, rtl: rtl, ink: ink, compact: compact, typeSize:typeSize, group: group)
    }
    func sizeThatFits(_ proposal: ProposedViewSize, uiView: MiniMarqueeView, context: Context) -> CGSize? {
        .init(width: proposal.width.flatMap { $0.isFinite ? max(0,$0) : nil } ?? uiView.titleWidth, height: uiView.lineHeight)
    }
    static func dismantleUIView(_ view: MiniMarqueeView, coordinator: ()) { view.detach() }
}

@MainActor
final class MiniReplicatedText: UIView {
    override class var layerClass: AnyClass { CAReplicatorLayer.self }
    var replicator: CAReplicatorLayer { layer as! CAReplicatorLayer }
}

@MainActor
final class MiniMarqueeView: UIView {
    private let strip = MiniReplicatedText(), label = UILabel()
    private let fade = CAGradientLayer()
    private weak var group: MiniMarqueeGroup?
    private var moving = false, rtl = false, compact = false, ink = MiniInk.title
    private var contentSizeCategory:UIContentSizeCategory = .large
    private var lastBounds = CGRect.null
    private var sceneSuspended = true
    private var start: CFTimeInterval?
    private(set) var animationDuration: Double?
    private let gap: CGFloat = 32
    private let delay: Double = 3
    private let scrollRate: Double = 30
    private var leftFade: CGFloat { ink == .status ? (rtl ? 8:0):8 }
    private var rightFade: CGFloat { ink == .status ? (rtl ? 0:8):40 }
    private var leadingFade: CGFloat { rtl ? rightFade : leftFade }
    var titleWidth: CGFloat { label.intrinsicContentSize.width }
    var lineHeight: CGFloat { label.intrinsicContentSize.height }
    var animationEligible: Bool {
        let scale = max(1, traitCollection.displayScale)
        guard moving, !sceneSuspended, window?.windowScene?.activationState == .foregroundActive,
              bounds.width > 0, bounds.height > 0, titleWidth > 0 else { return false }
        return (titleWidth-bounds.width)*scale > 0.5
    }
    private var cycleDistance: CGFloat {
        if ink == .status { return titleWidth + bounds.width + 16 + 48/max(1,traitCollection.displayScale) }
        return titleWidth + gap
    }
    private var hold: Double { ink == .status ? 1.6:delay }
    var duration: Double {
        let rate = ink == .status ? 40/Double(max(1,traitCollection.displayScale)):scrollRate
        return hold + Double(cycleDistance)/rate
    }
    var animationStart: CFTimeInterval? { start }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        accessibilityElementsHidden = true
        clipsToBounds = true
        addSubview(strip)
        strip.addSubview(label)
        label.numberOfLines = 1
        fade.startPoint = CGPoint(x:0,y:0.5)
        fade.endPoint = CGPoint(x:1,y:0.5)
    }

    required init?(coder: NSCoder) { return nil }
    private func preferredFont() -> UIFont {
        let style:UIFont.TextStyle=ink == .status ? .caption1 :
            (compact ? (ink == .title ? .footnote:.caption1):.subheadline)
        let traits=UITraitCollection(preferredContentSizeCategory:contentSizeCategory)
        let preferred=UIFont.preferredFont(forTextStyle:style,compatibleWith:traits)
        guard ink == .title else{return preferred}
        // Preserve the public preferred-font descriptor (including the
        // platform's text style); only replace its weight trait.
        var fontTraits=(preferred.fontDescriptor.object(forKey:.traits) as? [UIFontDescriptor.TraitKey:Any]) ?? [:]
        fontTraits[.weight]=compact ? UIFont.Weight.semibold.rawValue:UIFont.Weight.medium.rawValue
        return UIFont(descriptor:preferred.fontDescriptor.addingAttributes([.traits:fontTraits]),size:0)
    }
    private func category(_ size:DynamicTypeSize)->UIContentSizeCategory {
        switch size {
        case .xSmall:return .extraSmall
        case .small:return .small
        case .medium:return .medium
        case .large:return .large
        case .xLarge:return .extraLarge
        case .xxLarge:return .extraExtraLarge
        case .xxxLarge:return .extraExtraExtraLarge
        case .accessibility1:return .accessibilityMedium
        case .accessibility2:return .accessibilityLarge
        case .accessibility3:return .accessibilityExtraLarge
        case .accessibility4:return .accessibilityExtraExtraLarge
        case .accessibility5:return .accessibilityExtraExtraExtraLarge
        @unknown default:return traitCollection.preferredContentSizeCategory
        }
    }
    func configure(_ text: String, moving: Bool, rtl: Bool, ink: MiniInk, compact: Bool,
                   typeSize:DynamicTypeSize, group: MiniMarqueeGroup?) {
        contentSizeCategory=category(typeSize)
        let changedGroup = self.group !== group
        if changedGroup {
            self.group?.unregister(self)
            self.group = group
        }
        let changed = label.text != text || self.moving != moving || self.rtl != rtl ||
            self.ink != ink || self.compact != compact
        self.moving = moving; self.rtl = rtl; self.ink = ink; self.compact = compact
        let font = preferredFont()
        guard changed || changedGroup || label.font != font else { return }
        label.text = text
        label.font = font
        label.textAlignment = rtl ? .right : .left
        label.textColor = ink == .status ? .systemGreen : .label
        if changedGroup && !sceneSuspended { group?.register(self) }
        invalidate()
    }
    private func invalidate() {
        lastBounds = .null
        stop()
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }
    func stop() {
        strip.layer.removeAnimation(forKey:"marquee")
        start = nil
        animationDuration = nil
    }
    func detach() {
        stopSceneObservation()
        moving = false
        sceneSuspended = true
        group?.unregister(self)
        stop()
        group = nil
    }
    private func stopSceneObservation() {
        NotificationCenter.default.removeObserver(self, name: UIScene.willDeactivateNotification, object:nil)
        NotificationCenter.default.removeObserver(self, name: UIScene.didActivateNotification, object:nil)
    }
    override func didMoveToWindow() {
        super.didMoveToWindow()
        stopSceneObservation()
        group?.unregister(self)
        sceneSuspended = window?.windowScene?.activationState != .foregroundActive
        if let scene = window?.windowScene {
            NotificationCenter.default.addObserver(self,selector:#selector(scenePhaseChanged(_:)),
                                                   name:UIScene.willDeactivateNotification,object:scene)
            NotificationCenter.default.addObserver(self,selector:#selector(scenePhaseChanged(_:)),
                                                   name:UIScene.didActivateNotification,object:scene)
        }
        invalidate()
        if !sceneSuspended { group?.register(self) }
    }
    @objc private func scenePhaseChanged(_ note: Notification) {
        // willDeactivate can precede activationState's actual change:
        // don't schedule a restart from the outgoing scene notification.
        sceneSuspended = note.name != UIScene.didActivateNotification
        stop()
        if sceneSuspended {
            group?.unregister(self)
        } else {
            invalidate()
            group?.register(self)
        }
    }
    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            label.font = preferredFont()
            invalidate()
        }
    }
    override var intrinsicContentSize: CGSize { .init(width:titleWidth,height:lineHeight) }
    override func layoutSubviews() {
        super.layoutSubviews()
        guard lastBounds != bounds else {
            if animationEligible && strip.layer.animation(forKey:"marquee") == nil {
                if let group { group.schedule() }
                else { animate(groupDuration:duration,begin:CACurrentMediaTime()) }
            }
            return
        }
        lastBounds = bounds
        stop()
        let w = bounds.width, tw = titleWidth
        guard w > 0, bounds.height > 0 else { group?.schedule(); return }
        let run = animationEligible
        let width = run ? tw : w
        let spacing = max(cycleDistance,w)
        strip.frame = bounds
        strip.semanticContentAttribute = rtl ? .forceRightToLeft : .forceLeftToRight
        strip.replicator.instanceCount = run ? 2 : 1
        strip.replicator.instanceTransform = CATransform3DMakeTranslation(rtl ? -spacing : spacing,0,0)
        label.lineBreakMode = run ? .byClipping : .byTruncatingTail
        label.frame = CGRect(x:run ? (rtl ? w-leadingFade-width : leadingFade) : 0,
                             y:0,width:width,height:bounds.height)
        // Public alpha mask on the isolated text surface is equivalent to
        // destination-out at the two edges, without a private compositing filter.
        CATransaction.begin(); CATransaction.setDisableActions(true)
        if run {
            fade.frame = bounds
            fade.colors = [(leftFade == 0 ? UIColor.white:UIColor.clear).cgColor,UIColor.white.cgColor,UIColor.white.cgColor,(rightFade == 0 ? UIColor.white:UIColor.clear).cgColor]
            let l = min(leftFade,w/2), r = min(rightFade,w-l)
            fade.locations = [0,NSNumber(value:Double(l/w)),NSNumber(value:Double((w-r)/w)),1]
            layer.mask = fade
        } else { layer.mask = nil }
        CATransaction.commit()
        if let group { group.schedule() }
        else if run { animate(groupDuration:duration,begin:CACurrentMediaTime()) }
    }
    func animate(groupDuration: Double, begin: CFTimeInterval) {
        guard animationEligible, groupDuration > 0 else { return }
        if start != nil && strip.layer.animation(forKey:"marquee") != nil { return }
        stop()
        let travel = Double(cycleDistance)
        let end = rtl ? travel : -travel
        let animation = CAKeyframeAnimation(keyPath:"transform.translation.x")
        let smooth = ink == .status ? CAMediaTimingFunction(controlPoints:1.0/3,0,2.0/3,1) : CAMediaTimingFunction(name:.easeInEaseOut)
        let linear = CAMediaTimingFunction(name:.linear)
        if duration >= groupDuration {
            animation.values = [0,0,end]
            animation.keyTimes = [0,NSNumber(value:hold/groupDuration),1]
            animation.timingFunctions = [linear,smooth]
        } else {
            animation.values = [0,0,end,end]
            animation.keyTimes = [0,NSNumber(value:hold/groupDuration),NSNumber(value:duration/groupDuration),1]
            animation.timingFunctions = [linear,smooth,linear]
        }
        animation.duration = groupDuration
        animation.beginTime = strip.layer.convertTime(begin,from:nil)
        animation.repeatCount = .infinity
        animation.preferredFrameRateRange = CAFrameRateRange(minimum:60,maximum:120,preferred:60)
        start = begin
        animationDuration = groupDuration
        strip.layer.add(animation,forKey:"marquee")
    }
}
