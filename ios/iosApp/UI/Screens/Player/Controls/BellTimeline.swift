// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

@MainActor
struct BellTimeline: View {
    let model: BellModel
    let song: Item
    private enum Badge:Hashable { case buffer, remote(String), mix, sing }
    @State private var scrub: Double?
    @State private var scrubOwner: BellPlaybackContactOwner?
    @State private var pending: (owner:BellPlaybackContactOwner,position:Double,date:Date)?
    @Environment(\.accessibilityReduceMotion) private var reduced

    @ScaledMetric private var labelSize: CGFloat = 12
    @Environment(\.scenePhase) private var phase
    @Environment(\.locale) private var locale

    var body: some View {
        let state = model.displayPlayback
        // The local renderer and the independent, owner-checked remote
        // cursor supply the same visual clock without borrowing native evidence.
        let interpolate = phase == .active &&
            state.isVisualClockAdvancing && state.nativeBuffering != true &&
            scrubOwner == nil && pending == nil && !reduced
        return TimelineView(.explicit(state.lyricPaintDates(enabled:interpolate))) { _ in
            controls(state, interpolate:interpolate)
        }
    }

    private func controls(_ state:PlaybackSnapshot, interpolate:Bool) -> some View {
        let raw = state.duration ?? song.duration ?? 0
        let duration = raw.isFinite ? max(0, raw) : 0
        let owner=BellPlaybackContactOwner(model)
        let preview=pending.flatMap { $0.owner == owner && Date().timeIntervalSince($0.date)<1.5 ? $0.position:nil }
        let clock = (interpolate || model.remoteTargetID != nil) ? (state.displayClockPosition ?? state.position) : state.position
        let position = min(max(0,scrub ?? preview ?? (clock.isFinite ? clock : 0)), duration)
        let displayedSeconds=scrub == nil ? position.rounded(.toNearestOrAwayFromZero) : position
        let known = duration > 0 && (scrub != nil || preview != nil || state.elapsedKnown)
        let canSeek = duration > 0 && model.displayCanSeek
        let buffering = state.nativeBuffering == true || state.status == .loading
        let p = model.displayOverlapProgress
        let mix = (p?.isFinite == true && !buffering && scrub == nil) ? p : nil
        let badge:Badge? = {
            if buffering { return .buffer }
            if let device=model.outputDevice { return .remote(device.name) }
            if mix != nil { return .mix }
            if case .active(_)?=model.displayVocals { return .sing }
            return nil
        }()
        let fraction = known ? CGFloat(position/duration) : 0
        return ZStack(alignment:.top) {
                BellMediaRail(value:fraction,enabled:canSeek,buffering:buffering && scrub == nil,mixing:mix != nil,
                    begin:{if canSeek {scrubOwner=BellPlaybackContactOwner(model)}},
                    change:{ value in
                        if scrubOwner==BellPlaybackContactOwner(model) {scrub=Double(value)*duration}
                    },commit:{ value in
                        defer { scrub=nil;scrubOwner=nil }
                        guard canSeek,model.displayCanSeek,model.displayItem?.id==song.id,
                              scrubOwner==BellPlaybackContactOwner(model) else{return}
                        let requested=Double(value)*duration
                        pending=(owner,requested,Date())
                        model.seek(requested)
                    },cancel:{scrub=nil;scrubOwner=nil})
                    .frame(height:44).offset(y:-8.5)
                HStack(spacing: 6) {
                    Text(known ? time(displayedSeconds) : "–:––")
                    Spacer(minLength:0)
                    Text(known && duration > 0 ? time(max(0,duration-displayedSeconds),remaining:true) : "–:––")
                }.font(.system(size:labelSize,weight:.semibold).monospacedDigit())
                    .foregroundStyle(scrubOwner == nil ? Color.white.opacity(0.78) : Color(uiColor:.label))
                    .overlay {
                        ZStack { if let badge { status(badge).id(badge).transition(.opacity) } }
                            .animation(reduced ? nil : .easeInOut(duration:0.12),value:badge)
                    }.padding(.top,27).allowsHitTesting(false)
            }
            .frame(maxWidth:.infinity).contentShape(Rectangle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("Playback progress")
            .accessibilityValue(Text(known ? time(position) + " / " + time(duration) : "–:––"))
            .accessibilityHint(canSeek ? Text("Adjust to seek") : Text("Seeking unavailable"))
            .accessibilityAdjustableAction { move in
                guard canSeek else { return }
                switch move {
                case .increment: model.seek(min(duration,position+10))
                case .decrement: model.seek(max(0,position-10))
                @unknown default: break
                }
            }
            .animation(reduced ? nil : .easeOut(duration: 0.18), value: mix != nil)
            .onChange(of:state.position) { _, value in
                if let pending, abs(value-pending.position)<1 { self.pending=nil }
            }
            .onChange(of:owner) { _,_ in pending=nil; scrub=nil; scrubOwner=nil }
            .task(id:pending?.date) {
                guard pending != nil else{return}
                do {try await Task.sleep(for:.milliseconds(1500))} catch {return}
                pending=nil
            }
            .onChange(of: canSeek) { _, enabled in if !enabled { scrub = nil; scrubOwner = nil } }
    }
    private func time(_ seconds:Double,remaining:Bool=false)->String {
        guard seconds.isFinite else{return "–:––"}
        let magnitude=min(max(0,seconds),Double(Int64.max / 1000))
        let pattern:Duration.TimeFormatStyle.Pattern =
            magnitude>=3600 ? .hourMinuteSecond : .minuteSecond
        let duration=Duration.seconds(remaining ? -magnitude:magnitude)
        let rendered=duration.formatted(Duration.TimeFormatStyle(pattern:pattern,locale:locale))
        // The remaining duration retains a minus sign when reaching zero.
        // For negative nonzero durations the formatter controls sign placement.
        return remaining && magnitude==0 ? "−"+rendered:rendered
    }
    @ViewBuilder private func status(_ badge:Badge) -> some View {
        switch badge {
        case .mix: BellTimelineGlowLabel(mixing:true)
        case .sing: BellTimelineGlowLabel(mixing:false)
        case .buffer: pill(Text("Buffering…"))
        case .remote(let device): pill(Text("Playing on \(device)"))
        }
    }
    private func pill(_ text:Text) -> some View {
        text.font(.system(size:11,weight:.medium)).lineLimit(1).foregroundStyle(.white.opacity(0.82))
            .padding(.horizontal,7).padding(.vertical,2)
            .background(.white.opacity(0.1),in:RoundedRectangle(cornerRadius:5))
    }

}

/// Mirror MixingLabel and SingLabel: nine horizontal samples and a 5pt glyph glow.
private struct BellTimelineGlowLabel:View {
    let mixing:Bool
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var began=Date()
    @State private var settled=false
    var body:some View {
        TimelineView(.animation(minimumInterval:1.0/30,paused:reduced || settled)) { tick in
            let elapsed=max(0,tick.date.timeIntervalSince(began))
            let t=reduced || settled ? 1 : min(1,max(0,(elapsed-1.1)/0.95))
            let center=reduced ? 0.5 : -1+3*(elapsed/1.9).truncatingRemainder(dividingBy:1)
            let glow=mixing ? max(0,1-abs(center-0.5)) : t
            let colors=(0...8).map { index -> Color in
                let x=Double(index)/8
                let intensity=mixing ? max(0,1-abs(center-x)) : min(1,max(0,(t*1.9-x)/0.9))
                return .white.opacity(0.34+0.66*intensity)
            }
            Text(mixing ? LocalizedStringKey("Mixing") : LocalizedStringKey("Sing"))
                .font(.system(size:12,weight:.semibold)).lineLimit(1)
                .foregroundStyle(LinearGradient(colors:colors,startPoint:.leading,endPoint:.trailing))
                .shadow(color:.white.opacity(0.8*glow),radius:5)
                .padding(.horizontal,7).padding(.vertical,1)
        }
        .task(id:mixing) {
            began=Date(); settled=false
            guard !mixing,!reduced else{return}
            do {try await Task.sleep(for:.milliseconds(2050))} catch{return}
            settled=true
        }
    }
}

/// The system delivers touch cancellation (sheet presentation, route change,
/// application deactivation) to this control; dragging never commits on cancel.
@MainActor
struct BellMediaRail: UIViewRepresentable {
    let value: CGFloat
    var enabled=true, buffering=false, mixing=false
    var transitionSafeDownbeat:CGFloat? = nil
    let begin:()->Void, change:(CGFloat)->Void, commit:(CGFloat)->Void, cancel:()->Void
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.layoutDirection) private var direction
    @Environment(\.scenePhase) private var phase
    func makeUIView(context: Context) -> Rail { Rail(frame:.zero) }
    func updateUIView(_ rail:Rail,context:Context) {
        rail.begin=begin; rail.change=change; rail.commit=commit; rail.cancel=cancel
        rail.isEnabled=enabled;rail.reduce=reduced; rail.rtl=direction == .rightToLeft
        rail.buffering=buffering && phase == .active;rail.mixing=mixing
        rail.transitionPoint=transitionSafeDownbeat.flatMap { $0.isFinite && (0...1).contains($0) ? $0:nil }
        rail.inputValue=min(1,max(0,value.isFinite ? value : 0)); rail.setNeedsLayout()
    }
    static func dismantleUIView(_ rail: Rail, coordinator: ()) { rail.dispose() }
    final class Rail:UIControl {
        fileprivate var begin:(()->Void)?,change:((CGFloat)->Void)?,commit:((CGFloat)->Void)?,cancel:(()->Void)?
        fileprivate var rtl=false,reduce=false,buffering=false,mixing=false
        fileprivate var inputValue:CGFloat=0
        private let base=CALayer(),valueLayer=CALayer(),shimmer=CAGradientLayer(),halo=CALayer()
        // The transport does not currently export a verified transition-safe
        // downbeat. A transition ID, fade duration or overlap progress is not one.
        fileprivate var transitionPoint:CGFloat?
        private var stretch:CGFloat=0
        private var trackingValue:CGFloat?
        private var trackingStart:CGPoint?
        private var startingLength:CGFloat=0
        private var moved=false
        private let impacts=UIImpactFeedbackGenerator(style:.light)
        private var trackingCancelled=false
        private var expanded=false
        private var lastMixing=false
        private func animateExpansion(_ active:Bool) {
            expanded=active
            let before=base.presentation()?.frame ?? base.frame
            if !active {stretch=0}
            setNeedsLayout();layoutIfNeeded()
            guard !reduce,before.width>0,before.height>0,base.bounds.width>0,base.bounds.height>0 else{return}
            for target in [base,halo] {
                for (key,from,to) in [("transform.scale.x", before.width/base.bounds.width, CGFloat(1)),
                                     ("transform.scale.y", before.height/base.bounds.height, CGFloat(1)),
                                     ("position.x", before.midX, target.position.x)] {
                    let animation=CASpringAnimation(keyPath:key)
                    animation.mass=active ? 1:2;animation.stiffness=active ? 288:500
                    animation.damping=active ? 26.5:40;animation.initialVelocity=0
                    animation.fromValue=from;animation.toValue=to
                    animation.duration=1
                    target.add(animation,forKey:"bell-track-" + key)
                }
            }
        }
        override init(frame:CGRect) {
            super.init(frame:frame); isAccessibilityElement=false
            layer.addSublayer(halo);layer.addSublayer(base);base.addSublayer(valueLayer);base.addSublayer(shimmer)
            base.masksToBounds=true; halo.shadowColor=UIColor.white.cgColor
            shimmer.colors=[UIColor.clear.cgColor,UIColor.white.withAlphaComponent(0.75).cgColor,UIColor.clear.cgColor]
            shimmer.startPoint=CGPoint(x:0,y:0.5);shimmer.endPoint=CGPoint(x:1,y:0.5)
            isExclusiveTouch=true
        }
        @available(*,unavailable) required init?(coder:NSCoder){fatalError()}
        private func fraction(_ touch:UITouch?)->CGFloat {
            guard let touch,let trackingStart,bounds.width>0 else{return trackingValue ?? inputValue}
            let x=touch.location(in:self).x-trackingStart.x
            let length=startingLength+(rtl ? -x:x)
            let clamped=min(bounds.width,max(0,length))
            // Stretch only the drawn rail; the committed seek stays in range.
            stretch=min(12,max(-12,(length-clamped)*(rtl ? -1:1)))
            let fraction=clamped/bounds.width
            if let point=transitionPoint, abs(fraction-point)<=0.01 {return point}
            return fraction
        }
        override func beginTracking(_ touch:UITouch,with event:UIEvent?)->Bool {
            guard isEnabled,bounds.width>0 else{return false}
            moved=false; trackingCancelled=false; trackingStart=touch.location(in:self)
            startingLength=inputValue*bounds.width;trackingValue=inputValue
            begin?();impacts.prepare();animateExpansion(true);return true
        }
        override func continueTracking(_ touch:UITouch,with event:UIEvent?)->Bool {
            guard !trackingCancelled,let start=trackingStart else{return false}
            if abs(touch.location(in:self).y-start.y)>=180 {
                trackingCancelled=true;trackingValue=nil;trackingStart=nil
                cancel?();animateExpansion(false);return false
            }
            if abs(touch.location(in:self).x-start.x)>=4 {moved=true}
            let n=fraction(touch)
            if let old=trackingValue,n != old && (n==0 || n==1 || n==transitionPoint) {impacts.impactOccurred()}
            trackingValue=n;change?(n);setNeedsLayout();return true
        }
        override func endTracking(_ touch:UITouch?,with event:UIEvent?) {
            guard !trackingCancelled,trackingValue != nil else{return}
            let n:CGFloat
            if !moved, let touch, let start=trackingStart,abs(touch.location(in:self).x-start.x)<4,bounds.width>0 {
                let raw=min(1,max(0,touch.location(in:self).x/bounds.width))
                n=rtl ? 1-raw:raw
            } else {n=fraction(touch)}
            trackingValue=nil;trackingStart=nil;commit?(n);animateExpansion(false)
        }
        override func cancelTracking(with event:UIEvent?) {
            super.cancelTracking(with:event)
            guard trackingValue != nil else{return};trackingValue=nil;trackingStart=nil;cancel?();animateExpansion(false)
        }
        override func didMoveToWindow() {super.didMoveToWindow();setNeedsLayout()}
        fileprivate func dispose() {
            shimmer.removeAllAnimations();base.removeAllAnimations();halo.removeAllAnimations();begin=nil;change=nil;commit=nil;cancel=nil
        }
        override func layoutSubviews() {
            super.layoutSubviews()
            CATransaction.begin();CATransaction.setDisableActions(true)
            let editing=expanded
            let h:CGFloat=editing ? 16:7
            let expandedWidth=bounds.width*(editing ? 1.05:1)
            let rail=CGRect(x:bounds.midX-expandedWidth/2+min(0,stretch),y:bounds.midY-h/2,
                            width:expandedWidth+abs(stretch),height:h)
            base.frame=rail;base.cornerRadius=h/2; base.backgroundColor=UIColor.white.withAlphaComponent(isEnabled ? 0.24 : 0.16).cgColor
            let f=trackingValue ?? inputValue, filled=rail.width*f
            valueLayer.frame=CGRect(x:rtl ? rail.width-filled:0,y:0,width:filled,height:h)
            valueLayer.backgroundColor=UIColor.white.withAlphaComponent(editing || mixing ? 1 : 0.78).cgColor
            halo.frame=rail
            halo.cornerRadius=h/2;halo.shadowRadius=4;halo.shadowOffset = .zero
            halo.backgroundColor=UIColor.clear.cgColor
            let targetOpacity:Float=mixing && filled>0 ? 0.45:0
            let mixChanged=lastMixing != mixing
            let oldOpacity=halo.presentation()?.shadowOpacity ?? halo.shadowOpacity
            halo.shadowOpacity=targetOpacity;halo.isHidden=filled<=0
            if mixChanged && !reduce {
                let fade=CABasicAnimation(keyPath:"shadowOpacity");fade.fromValue=oldOpacity
                fade.toValue=targetOpacity;fade.duration=0.65
                halo.add(fade,forKey:"bell-mix-glow-opacity")
            }
            lastMixing=mixing
            // Native partial cap shadow path, 0x100dfa20c. The left cap is
            // joined to a flat elapsed edge until the right rounded track cap.
            if filled>0 && rail.width>=h {
                let r=h/2, e=filled,w=rail.width
                let path=UIBezierPath(arcCenter:CGPoint(x:r,y:r),radius:r,startAngle:.pi/2,endAngle:3 * .pi/2,clockwise:true)
                if e<=w-r {path.addLine(to:CGPoint(x:e,y:0));path.addLine(to:CGPoint(x:e,y:h))}
                else if e>=w {path.addLine(to:CGPoint(x:w-r,y:0));path.addArc(withCenter:CGPoint(x:w-r,y:r),radius:r,startAngle:3 * .pi/2,endAngle:.pi/2,clockwise:true)}
                else {
                    let dx=r-(w-e),angle=CGFloat.pi/2-acos(dx/r),chord=2*sqrt(r*r-dx*dx)
                    path.addLine(to:CGPoint(x:w-r,y:0))
                    path.addArc(withCenter:CGPoint(x:w-r,y:r),radius:r,startAngle:3 * .pi/2,endAngle:angle+3 * .pi/2,clockwise:true)
                    path.addLine(to:CGPoint(x:path.currentPoint.x,y:path.currentPoint.y+chord))
                    path.addArc(withCenter:CGPoint(x:w-r,y:r),radius:r,startAngle:.pi/2-angle,endAngle:.pi/2,clockwise:true)
                }
                path.close()
                var transform=CGAffineTransform(a:-1,b:0,c:0,d:1,tx:w,ty:0)
                halo.shadowPath=rtl ? path.cgPath.copy(using:&transform) : path.cgPath
            } else {halo.shadowPath=nil}
            shimmer.frame=base.bounds;shimmer.isHidden = !buffering
            if buffering && !reduce && window != nil && rail.width>0 {
                if shimmer.animation(forKey:"flow")==nil {
                    let a=CABasicAnimation(keyPath:"transform.translation.x")
                    a.fromValue=(rtl ? 1 : -1)*rail.width;a.toValue=(rtl ? -1 : 1)*rail.width
                    a.duration=1.25;a.repeatCount = .infinity
                    shimmer.add(a,forKey:"flow")
                }
            } else { shimmer.removeAnimation(forKey:"flow") }
            CATransaction.commit()
        }
    }
}

