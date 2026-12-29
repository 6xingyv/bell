// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import CoreText
import QuartzCore
import UIKit

/// Geometry and exact Accompanist playback samples for the retained Core
/// Animation ink hierarchy. The filename stays stable for the Xcode project;
/// no Metal view, drawable, atlas, pipeline, or GPU-specific ownership exists.
enum BellLyricFXSurface {
    struct Ink {
        let run: CTRun
        let glyphs: CFRange
        let bounds: CGRect
        let origin: CGPoint
        let row:Int
        // Native shaped coverage identity.
        let wordIndex: Int, sourceRange: NSRange
        let liftStart:Double,liftDuration:Double,liftHeight:CGFloat
        let effectStart:Double,effectDuration:Double
        let glows:Bool,swell:CGFloat,pivot:CGPoint
    }
    struct Band {
        struct Stop {let start:Double,end:Double,left:CGFloat,right:CGFloat}
        let stops:[Stop],rtl:Bool,feather:CGFloat
        let start: TimeInterval?
        let sweepEnd: TimeInterval?
        enum Phase: Equatable { case unlit, sweeping, lit }
        func phase(_ time: TimeInterval?, animated: Bool) -> Phase {
            guard let start else { return .lit }
            guard let time, time >= start else { return .unlit }
            if animated, let sweepEnd, time < sweepEnd, !stops.isEmpty { return .sweeping }
            return .lit
        }
        func center(_ time:Double)->CGFloat {
            guard !stops.isEmpty else{return 0}
            var lo=0,hi=stops.count
            while lo<hi {let mid=lo+(hi-lo)/2;if stops[mid].start<=time {lo=mid+1}else{hi=mid}}
            let index=max(0,lo-1), key=stops[index],direction:CGFloat=rtl ? -1:1
            let from=(rtl ? key.right:key.left)-(index==0 ? direction*feather/2:0)
            let to=(rtl ? key.left:key.right)+(index==stops.count-1 ? direction*feather/2:0)
            let p=key.end<=key.start ? (time>=key.start ? 1.0:0) : min(1,max(0,(time-key.start)/(key.end-key.start)))
            return from+(to-from)*CGFloat(p)
        }
    }
    struct Sample {
        let lift: CGFloat
        let scale: CGFloat
        let glowRadius: CGFloat
        let glowOpacity: Float
    }

    static func sample(_ ink: Ink, karaoke: Bool, position: TimeInterval?, reduced: Bool, displayScale: CGFloat) -> Sample {
        guard karaoke, let position else { return Sample(lift: 0, scale: 1, glowRadius: 0, glowOpacity: 0) }
        let t = reduced ? 1 : min(1, max(0, (position - ink.liftStart) / ink.liftDuration))
        let p = reduced ? 1 : min(1, max(0, (position - ink.effectStart) / ink.effectDuration))
        let lift = ink.liftHeight * CGFloat((1-t)*(1-t))
        let swell = 1 + ink.swell * CGFloat(4*p*(1-p))
        // Accompanist caches 64 render-pixel glow levels, independent of density.
        let phase = Double(Float(p))
        let bounce = Float(min(1, max(0, phase*(1-phase)/0.21)))
        let index = ink.glows ? Int(bounce*64) : 0
        let strength = CGFloat(index)/64
        return Sample(lift: lift, scale: swell, glowRadius: 10*strength/max(1,displayScale), glowOpacity: Float(0.4*strength))
    }

    /// Core Animation derives the glow from the same glyph coverage. No
    /// second text copy or rectangular shadow path is drawn. The row sweep
    /// mask affects the glyph and its shadow together as before.
    @MainActor static func apply(_ sample: Sample, to layer: CALayer) {
        layer.setAffineTransform(CGAffineTransform(scaleX: sample.scale, y: sample.scale))
        layer.shadowRadius = sample.glowRadius
        layer.shadowOpacity = sample.glowOpacity
    }
}
