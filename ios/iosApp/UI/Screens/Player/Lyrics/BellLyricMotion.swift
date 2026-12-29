// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

import UIKit
import QuartzCore

// Inverse x of cubic(0.4,0,0.2,1): Compose FastOutSlowIn.
func bellLyricEase(_ x:CGFloat)->CGFloat {
    if x<=0{return 0};if x>=1{return 1}
    var lo:CGFloat=0,hi:CGFloat=1
    for _ in 0..<15 {let t=(hi+lo)/2,u=1-t
        if 1.2*u*u*t+0.6*u*t*t+t*t*t<x {lo=t} else {hi=t}}
    let t=(hi+lo)/2;return t*t*(3-2*t)
}

// Every timed participant, including the scroll chain, shares the same frame timestamp.
@MainActor protocol BellLyricFrameClient:AnyObject {
    func advanceLyricFrame(_ now:CFTimeInterval)->Bool
}
@MainActor final class BellLyricFrameClock {
    static let shared=BellLyricFrameClock()
    private final class Slot {weak var client:(any BellLyricFrameClient)?;init(_ client:any BellLyricFrameClient){self.client=client}}
    private var slots:[Slot]=[],link:CADisplayLink?
    func add(_ client:any BellLyricFrameClient) {
        if !slots.contains(where:{$0.client === client}) {slots.append(Slot(client))}
        if link==nil {let l=CADisplayLink(target:self,selector:#selector(frame));link=l
            l.preferredFrameRateRange=CAFrameRateRange(minimum:30,maximum:120,preferred:120)
            l.add(to:.main,forMode:.common)}
    }
    func remove(_ client:any BellLyricFrameClient) {
        slots.removeAll{$0.client == nil || $0.client === client}
        if slots.isEmpty {link?.invalidate();link=nil}
    }
    @objc private func frame(_ sender:CADisplayLink) {
        let snapshot=slots
        for slot in snapshot {
            if let client=slot.client,!client.advanceLyricFrame(sender.targetTimestamp){remove(client)}
        }
        if slots.contains(where:{$0.client == nil}) {slots.removeAll{$0.client == nil}}
        if slots.isEmpty {link?.invalidate();link=nil}
    }
}

struct BellLyricBreathingDots:UIViewRepresentable {
    let timing:PlaybackSnapshot,interval:Range<Double>,right:Bool,lineHeight:CGFloat
    let foreground:Bool,reduced:Bool
    func makeUIView(context:Context)->Dots {Dots()}
    func updateUIView(_ v:Dots,context:Context){v.configure(self)}
    func sizeThatFits(_ proposal:ProposedViewSize,uiView:Dots,context:Context)->CGSize? {
        guard let width=proposal.width else{return nil}
        return CGSize(width:width,height:uiView.extent)
    }
    static func dismantleUIView(_ v:Dots,coordinator:()){BellLyricFrameClock.shared.remove(v)}
    @MainActor final class Dots:UIView,BellLyricFrameClient {
        private var state:BellLyricBreathingDots?,previous:Double?
        private let marks=(0..<3).map{_ in CALayer()}
        private(set) var extent:CGFloat=0
        override init(frame:CGRect) {
            super.init(frame:frame);isUserInteractionEnabled=false;isAccessibilityElement=true
            accessibilityLabel=String(localized:"Instrumental Interlude")
            for dot in marks {dot.bounds=CGRect(x:0,y:0,width:16,height:16);dot.cornerRadius=8;dot.backgroundColor=UIColor.white.cgColor;layer.addSublayer(dot)}
        }
        @available(*,unavailable) required init?(coder:NSCoder){fatalError()}
        override var intrinsicContentSize:CGSize {CGSize(width:UIView.noIntrinsicMetric,height:extent)}
        override func layoutSubviews(){super.layoutSubviews();paint()}
        override func didMoveToWindow(){super.didMoveToWindow();if let state {configure(state)}}
        func configure(_ value:BellLyricBreathingDots){
            state=value;paint()
            if window != nil,value.foreground,!value.reduced,value.timing.isVisualClockAdvancing {
                BellLyricFrameClock.shared.add(self)
            } else {BellLyricFrameClock.shared.remove(self)}
        }
        func advanceLyricFrame(_ now:CFTimeInterval)->Bool {
            guard window?.windowScene?.activationState == .foregroundActive,let time=state?.timing.displayClockPosition,time != previous else{return false}
            paint();return true
        }
        private func paint(){
            guard let d=state else{return}
            guard let pos=d.timing.displayClockPosition else{return}
            previous=pos
            let t=pos-d.interval.lowerBound,duration=d.interval.upperBound-d.interval.lowerBound
            guard t.isFinite,duration.isFinite,duration>0 else{return}
            func smooth(_ value:Double)->Double {let x=max(0,min(1,value));return x*x*(3-2*x)}
            let f=min(1,duration/6.4), enter=3*f, exit=duration-0.2*f, still=exit-0.2*f, dip=still-3*f
            let breath=max(0,dip-enter),cycles=max(1,Int((breath/1.5).rounded())) | 1
            let scale:Double = if d.reduced {1}
                else if t<enter {smooth(t/enter)*(breath>0.016 ? 0.8:1)}
                else if t<dip && breath>0.016 {0.9-0.1*cos((t-enter)/breath*Double(cycles)*Double.pi)}
                else if t<still {0.8+0.2*cos(min(1,max(0,(t-dip)/max(0.000001,still-dip)))*2*Double.pi)}
                else if t<exit {1} else {smooth((duration-t)/max(0.000001,duration-exit))}
            let alpha=min(smooth(t/enter),smooth((duration-t)/max(0.000001,duration-exit)))
            let visible=d.reduced ? 1:min(smooth(t/0.22),smooth((duration-t)/0.22))
            let h=max(16,d.lineHeight),height=((h+16)*visible*contentScaleFactor).rounded()/contentScaleFactor
            if extent != height {extent=height;invalidateIntrinsicContentSize()}
            let mid=d.right ? bounds.width-36:36
            CATransaction.begin();CATransaction.setDisableActions(true)
            for (i,dot) in marks.enumerated(){
                dot.position=CGPoint(x:mid+(CGFloat(i)-1)*28*scale,y:h*0.5)
                dot.setAffineTransform(CGAffineTransform(scaleX:scale,y:scale))
                dot.opacity=Float(alpha*(0.2+0.8*max(0,min(1,(t-enter)/max(0.001,(exit-enter)/3)-Double(i)))))
            }
            CATransaction.commit()
        }
    }
}

struct BellLyricReveal<BodyContent:View>: View {
    let visible:Bool, anchor:UnitPoint, reduced:Bool
    @ViewBuilder let content:()->BodyContent
    var body:some View {
        content().modifier(Phase(value:visible ? 1:0,anchor:anchor))
            .accessibilityHidden(!visible).allowsHitTesting(visible)
            .animation(reduced ? nil : .interpolatingSpring(mass:1,stiffness:180,damping:2*sqrt(180)),value:visible)
    }
    struct Phase:AnimatableModifier {
        var value:CGFloat
        let anchor:UnitPoint
        var animatableData:CGFloat {get{value}set{value=newValue}}
        func body(content:Content)->some View {
            let p=min(1,max(0,value))
            return content.scaleEffect(0.8+0.2*p,anchor:anchor).opacity(min(1,p/0.65))
                .blur(radius:8*(1-p)).hiddenHeight(fraction:p,anchor:anchor)
        }
    }
}
private extension View {
    func hiddenHeight(fraction:CGFloat,anchor:UnitPoint)->some View {
        modifier(BellLyricHeight(fraction:fraction,anchor:anchor))
    }
}
private struct BellLyricHeight:ViewModifier {
    let fraction:CGFloat,anchor:UnitPoint
    func body(content:Content)->some View {BellLyricHeightLayout(fraction:fraction,anchor:anchor){content}}
}
private struct BellLyricHeightLayout:Layout {
    let fraction:CGFloat,anchor:UnitPoint
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize {
        let s=subviews.first?.sizeThatFits(.init(width:proposal.width,height:nil)) ?? .zero
        return CGSize(width:s.width,height:s.height*fraction)
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        guard let sub=subviews.first else{return}
        sub.place(at:CGPoint(x:bounds.minX,y:bounds.minY+bounds.height*anchor.y),anchor:UnitPoint(x:0,y:anchor.y),
                  proposal:.init(width:bounds.width,height:nil))
    }
}

