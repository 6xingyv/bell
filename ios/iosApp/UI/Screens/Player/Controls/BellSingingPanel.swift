// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVKit
import MediaPlayer
import SwiftUI
import UIKit

/// Both controls are anchored to the lyrics pane. A gesture's owner never moves to
/// another generation when a new track, route or account takes over.
@MainActor
struct BellInlineSinging: View {
    let model:BellModel
    let owner:BellModel.SingingOwner
    let fromTop:Bool
    let reveal:()->Void
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var gainStart:Float?
    @State private var dragGain:Float?
    @State private var pitchStart:Int?
    @State private var pitchExpanded=false
    @State private var pitchDragging=false
    @State private var lastPitch:Int?
    private var level:Float? {
        if case .active(let gain)? = model.displayVocals {return gain}
        return nil
    }
    var body:some View {
            HStack(alignment:fromTop ? .top : .bottom,spacing:10) {
                if level != nil, let pitch=model.displayPitchSemitones {pitchControl(pitch)}
                gainControl
            }.animation(reduced ? nil : .interpolatingSpring(mass:1,stiffness:245,damping:25,initialVelocity:0),value:level != nil)
             .animation(reduced ? nil : .interpolatingSpring(mass:1,stiffness:235,damping:23,initialVelocity:0),value:dragGain != nil)
             .onChange(of:level != nil) { _, enabled in if !enabled {pitchExpanded=false;pitchStart=nil;pitchDragging=false;lastPitch=nil} }
    }
    private var gainControl:some View {
        let open=level != nil, large=dragGain != nil
        let gain=min(1,max(0,dragGain ?? level ?? 1))
        return ZStack(alignment:.bottom) {
            Capsule().fill(.white.opacity(0.22))
            if open {
                GeometryReader { box in
                    VStack(spacing:0) { Spacer(minLength:0);Rectangle().fill(.white.opacity(0.9)).frame(height:box.size.height*CGFloat(gain)) }
                }
            }
            BellSingGlyph().frame(width:(large ? 76 : 38)*0.53,height:(large ? 76 : 38)*0.53)
                .blendMode(open ? .destinationOut : .normal).padding(.bottom,large ? 22 : 9)
        }.compositingGroup().frame(width:large ? 76 : 38,height:38+(open ? 40 : 0)+(large ? 82 : 0)).clipShape(Capsule()).contentShape(Capsule())
         .gesture(DragGesture(minimumDistance:0,coordinateSpace:.global).onChanged { point in
             guard model.singingOwner==owner else {return}
             if gainStart==nil {gainStart=level}
             guard let start=gainStart,abs(point.translation.height)>6 || dragGain != nil else {return}
             let value=min(1,max(0,start-Float(point.translation.height)/160))
             dragGain=value
             if value<1 {model.setSingingLevel(value,for:owner)}
             reveal()
         }.onEnded { point in
             defer {dragGain=nil;gainStart=nil}
             guard model.singingOwner==owner else {return}
             if let gain=dragGain {
                 if gain>=1 {model.stopSinging(for:owner,restoreLevel:gainStart)}
             } else if abs(point.translation.height)<8 && abs(point.translation.width)<8 {
                 if open || model.preparingVocals {model.stopSinging(for:owner)}
                 else {model.setSingingLevel(model.preferredVocalGain,for:owner)}
             }
             reveal()
         })
         .accessibilityLabel("Sing").accessibilityAddTraits(.isButton)
         .accessibilityValue(Text(level.map { String(Int(($0*100).rounded()))+"%" } ?? ""))
         .accessibilityAction {
             guard model.singingOwner==owner else{return}
             if level != nil || model.preparingVocals {model.stopSinging(for:owner)}
             else {model.setSingingLevel(model.preferredVocalGain,for:owner)}
             reveal()
         }
         .accessibilityAdjustableAction { direction in
             guard model.singingOwner==owner, let old=level else{return}
             let value:Float
             switch direction { case .increment:value=min(1,old+0.05);case .decrement:value=max(0,old-0.05);@unknown default:return }
             if value>=1 {model.stopSinging(for:owner,restoreLevel:old)} else {model.setSingingLevel(value,for:owner)}
             reveal()
         }
    }
    private func pitchControl(_ selected:Int)->some View {
        ZStack {
            Capsule().fill(.white.opacity(0.25))
            if pitchExpanded {
                ForEach(-6...6,id:\.self) { tick in
                    ZStack {
                        Capsule().fill(.white.opacity(tick==selected ? 1 : abs(tick-selected)>1 ? 0.7 : 0))
                            .frame(width:tick==selected ? 28 : tick==0 ? 12 : 4,height:tick==selected ? 28 : 2)
                        if tick==selected {Text(verbatim:tick>0 ? "+\(tick)" : "\(tick)").font(.caption.bold()).foregroundStyle(.black)}
                    }.offset(y:-CGFloat(tick)*12)
                }
            } else {Image(systemName:"arrow.up.and.arrow.down").font(.system(size:22))}
        }.frame(width:pitchDragging ? 62 : 38,height:pitchExpanded ? 182 : 38).clipShape(Capsule()).contentShape(Capsule())
         .gesture(DragGesture(minimumDistance:0,coordinateSpace:.global).onChanged { point in
             guard model.singingOwner==owner, model.displayPitchSemitones != nil else {return}
             if pitchStart==nil {pitchStart=selected;lastPitch=selected}
             guard abs(point.translation.height)>6 || pitchDragging else {return}
             pitchDragging=true;pitchExpanded=true
             let next=min(6,max(-6,(pitchStart ?? selected)-Int((point.translation.height/12).rounded())))
             if lastPitch != next {lastPitch=next;model.setPlaybackPitch(next);UISelectionFeedbackGenerator().selectionChanged()}
             reveal()
         }.onEnded { _ in
             if model.singingOwner==owner && !pitchDragging {pitchExpanded.toggle()}
             pitchStart=nil;pitchDragging=false;lastPitch=nil;reveal()
         }).animation(reduced ? nil : .spring(response:0.32,dampingFraction:0.8),value:pitchExpanded)
         .accessibilityLabel("Pitch").accessibilityValue(Text("\(selected) semitones"))
         .accessibilityAdjustableAction { direction in
             guard model.singingOwner==owner else{return}
             switch direction {case .increment:model.setPlaybackPitch(min(6,selected+1));case .decrement:model.setPlaybackPitch(max(-6,selected-1));@unknown default:return}
             reveal()
         }
    }
}

// Same visible affordance as the local enabled control, but no transport
// or separator command can be issued without the generation-scoped owner.
struct BellUnavailableSinging: View {
    var body:some View {
        Button(action:{}) {
            ZStack {
                Capsule().fill(.white.opacity(0.22))
                BellSingGlyph().frame(width:38*0.53,height:38*0.53)
            }.frame(width:38,height:38)
        }.buttonStyle(.plain).disabled(true).opacity(0.45)
            .accessibilityLabel("Sing")
    }
}

private struct BellSingGlyph:View {
    var body:some View {
        Canvas { context,size in
            let scale=size.width/20
            context.translateBy(x:size.width/2,y:size.height/2)
            context.scaleBy(x:scale,y:scale)
            var mic=context; mic.rotate(by:.degrees(44))
            var head=mic
            head.clip(to:Path(CGRect(x:-4,y:-12,width:8,height:6.3)))
            head.fill(Path(ellipseIn:CGRect(x:-3.65,y:-11.75,width:7.3,height:7.3)),with:.color(.white))
            var handle=Path()
            for points in [[CGPoint(x:-2.25,y:-5),CGPoint(x:-1.55,y:10.25),CGPoint(x:1.55,y:10.25),CGPoint(x:2.25,y:-5)],
                           [CGPoint(x:-0.94,y:-4.5),CGPoint(x:0.94,y:-4.5),CGPoint(x:0.58,y:8.85),CGPoint(x:-0.58,y:8.85)]] {
                handle.move(to:points[0]);for p in points.dropFirst(){handle.addLine(to:p)};handle.closeSubpath()
            }
            mic.fill(handle,with:.color(.white),style:.init(eoFill:true))
            var tail=Path();tail.move(to:CGPoint(x:0,y:9.5));tail.addLine(to:CGPoint(x:0,y:11.3))
            mic.stroke(tail,with:.color(.white),style:.init(lineWidth:1.55,lineCap:.round))
            for (x,y,r) in [(-6.5,-5.0,3.0),(-0.4,8.5,2.6),(6.2,4.4,3.8)] {
                var sc=context;sc.translateBy(x:x,y:y);sc.scaleBy(x:r,y:r)
                var star=Path();star.move(to:.init(x:0,y:-1))
                for (end,control) in [(CGPoint(x:1,y:0),CGPoint(x:0.18,y:-0.18)),(.init(x:0,y:1),.init(x:0.18,y:0.18)),(.init(x:-1,y:0),.init(x:-0.18,y:0.18)),(.init(x:0,y:-1),.init(x:-0.18,y:-0.18))] {
                    star.addCurve(to:end,control1:control,control2:control)
                }
                star.closeSubpath();sc.fill(star,with:.color(.white))
            }
        }.accessibilityHidden(true)
    }
}
