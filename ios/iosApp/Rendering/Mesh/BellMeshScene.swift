// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import simd

/// Bell Mesh scene controls. Geometry for 81 fixed knots is generated once
/// per authenticated album picture; sampling the 65² grid is done in Metal.
enum BellMeshWarp {
    private struct Random {
        var state: UInt64
        init(_ tag: String) {
            var value: UInt64 = 14_695_981_039_346_656_037
            for byte in tag.utf8 { value = (value ^ UInt64(byte)) &* 1_099_511_628_211 }
            state = value == 0 ? 1 : value
        }

        mutating func real(_ low: Double, _ high: Double) -> Double {
            state ^= state >> 12
            state ^= state << 25
            state ^= state >> 27
            let sample = (state &* 2_685_821_657_736_338_717) >> 11
            return low + (high - low) * (Double(sample) / 9_007_199_254_740_992)
        }
    }

    private struct Vortex {
        let x: Double, y: Double, radius: Double, push: Double, spin: Double
        init(_ r: inout Random) {
            x = r.real(0.14, 0.86); y = r.real(0.14, 0.86); radius = r.real(0.20, 0.40)
            push = r.real(0.05, 0.15); spin = r.real(-0.12, 0.12)
        }
    }

    private struct Fold {
        let x: Double, y: Double, tx: Double, ty: Double, length: Double, depth: Double, slide: Double
        let phase: Double, phase2: Double, bend: Double, bend2: Double, falloff: Double
        init(_ r: inout Random, x: Double, y: Double, angle: Double, paired: Fold? = nil) {
            self.x = x; self.y = y
            tx = cos(angle); ty = sin(angle)
            length = r.real(0.70, 0.94); depth = r.real(1.24, 1.56); slide = r.real(-0.035, 0.035)
            phase = paired?.phase ?? r.real(-.pi, .pi)
            phase2 = paired?.phase2 ?? r.real(-.pi, .pi)
            bend = paired?.bend ?? r.real(0.045, 0.09)
            bend2 = paired?.bend2 ?? r.real(0.018, 0.048)
            let width = r.real(0.078, 0.115)
            falloff = r.real(0.9, 1.18) / (width * width)
        }
    }

    static func knots(for artwork: String) -> [SIMD4<Float>] {
        var r = Random(artwork)
        let tilt = r.real(-.pi, .pi)
        let c = cos(tilt), s = sin(tilt)
        let stretchX = r.real(0.06, 0.17), stretchY = r.real(0.08, 0.20)
        let shear = r.real(-0.09, 0.09), twist = r.real(-0.09, 0.09), amplitude = r.real(0.035, 0.075)
        let waves = (0..<8).map { _ in r.real(-1, 1) }
        let calmMotion = r.real(0.025, 0.055), calmFold = r.real(0.08, 0.16)
        let vortexCount = Int(r.real(2, 5))
        let eddies = (0..<vortexCount).map { _ in Vortex(&r) }
        let theta = r.real(.pi / 18, .pi / 6)
        let angle = r.real(0, 1) < 0.5 ? theta : .pi - theta
        let x = r.real(0.38, 0.62), y = r.real(0.38, 0.62), spread = r.real(0.13, 0.20)
        let offsetX = -sin(angle) * spread, offsetY = cos(angle) * spread
        let first = Fold(&r, x: x + offsetX, y: y + offsetY, angle: angle)
        let second = Fold(&r, x: x - offsetX, y: y - offsetY, angle: angle, paired: first)
        let foldX = r.real(0.34, 0.66), foldY = r.real(0.34, 0.66), foldAngle = r.real(.pi / 3, 2 * .pi / 3)
        let third = Fold(&r, x: foldX, y: foldY, angle: angle + foldAngle)
        let folds = [first, second, third]

        func edge(_ at: Double, delta: Double) -> Float {
            if at == 0 { return Float(min(-0.025, delta)) }
            if at == 1 { return Float(max(1.025, 1 + delta)) }
            return Float(at + delta)
        }

        return (0..<81).map { index in
            let x = Double(index % 9) / 8, y = 1 - Double(index / 9) / 8
            let u = x - 0.5, v = y - 0.5
            let a = (u*c + v*s)*stretchX, b = (v*c - u*s)*stretchY
            let sx = sin(x * .pi), sy = sin(y * .pi)
            func wave(_ i: Int) -> Double {
                amplitude * (0.35 + 0.65*sx*sy) *
                    (waves[i]*sx*cos(y * .pi) + waves[i+1]*sy*cos(x * .pi) +
                     0.55*(waves[i+2]*sy*sin(2*x * .pi) + waves[i+3]*sx*sin(2*y * .pi)))
            }
            var dx = a*c - b*s + (shear - twist)*v + wave(0)
            var dy = a*s + b*c + (twist + 0.35*shear)*u + wave(4)
            for eddy in eddies {
                let ex = (x - eddy.x) / eddy.radius, ey = (y - eddy.y) / eddy.radius
                let strength = exp(-0.5*(ex*ex + ey*ey))
                dx += (eddy.push*ex - eddy.spin*ey)*strength
                dy += (eddy.push*ey + eddy.spin*ex)*strength
            }
            var fx = 0.0, fy = 0.0
            for fold in folds {
                let px = x - fold.x, py = y - fold.y
                let along = (px*fold.tx + py*fold.ty) / fold.length
                let p = Double.pi * along + fold.phase, q = 2 * .pi * along + fold.phase2
                let distance = py*fold.tx - px*fold.ty - fold.bend*sin(p) - fold.bend2*sin(q)
                let slope = Double.pi*(fold.bend*cos(p) + 2*fold.bend2*cos(q)) / fold.length
                let square = along*along, fourth = square*square
                let weight = exp(-0.5*(fourth*fourth + distance*distance*fold.falloff))
                let normal = -distance*fold.depth/hypot(1, slope)
                fx += weight*(fold.tx*fold.slide + (-fold.ty - slope*fold.tx)*normal)
                fy += weight*(fold.ty*fold.slide + (fold.tx - slope*fold.ty)*normal)
            }
            return SIMD4(edge(x, delta: dx*calmMotion + fx*calmFold), 1-edge(y, delta: dy*calmMotion + fy*calmFold),
                         edge(x, delta: dx + fx), 1-edge(y, delta: dy + fy))
        }
    }

    static let indices: [UInt16] = {
        var result: [UInt16] = []
        result.reserveCapacity(64 * 64 * 6)
        for y in 0..<64 { for x in 0..<64 {
            let at = UInt16(y * 65 + x)
            result += [at, at + 1, at + 65, at + 1, at + 66, at + 65]
        } }
        return result
    }()
}

struct BellMeshUniforms {
    var viewport: SIMD4<Float>
    var orbit: SIMD4<Float>
    var layers: SIMD4<Float>
    var tone: SIMD4<Float>
    var shape: SIMD4<Float>
}

struct BellMeshSceneState {
    private var phase: Double = 0
    private var wavePhase: Double = 0
    private var lyric: Float = 0
    private var lyricStart: Float = 0
    private var lyricTarget: Float = 0
    private var progress: Float = 1
    private var blur: Float = 80
    private var drive: Float = 0
    private(set) var fade: Float = 1
    private var wide = Spring(), tall = Spring(), saturation = Spring()

    var settling: Bool {
        fade < 1 || progress < 1 || drive > 0.001 || wide.moving || tall.moving || saturation.moving || blurMoving
    }
    private var blurMoving = false

    mutating func newAlbum(hasPrevious: Bool, reduced: Bool) { fade = hasPrevious && !reduced ? 0 : 1 }
    mutating func reverseAlbumFade() { fade = 1 - fade }

    mutating func frame(size: SIMD2<Float>, seconds: Float, playing: Bool, lyrics: Bool,
                        levels: SIMD3<Float>, reactive: Bool, reduced: Bool, mix: Float?) ->
        (BellMeshUniforms, resolution: SIMD2<Int>, blurSigma: Float) {
        let delta = min(0.1, max(0, seconds))
        let wideMix = wide.step(size.x >= 1024 && size.x >= size.y*1.3, delta, snap: reduced)
        let tallMix = tall.step(size.x > 1024 || size.y > 1200, delta, snap: reduced)
        let satMix = saturation.step(size.x >= 1024, delta, snap: reduced)
        if playing && !reduced {
            let phaseStep = Double(delta * (91 + 39 * wideMix))
            phase += phaseStep
            wavePhase += phaseStep * Double(0.00075 + 0.00075 * wideMix)
        }
        let mode: Float = lyrics ? 1 : 0
        if mode != lyricTarget { lyricStart = lyric; lyricTarget = mode; progress = 0 }
        progress = reduced ? 1 : min(1, progress + delta / 0.4)
        lyric = Self.interpolate(lyricStart, lyricTarget, Self.ease(progress))
        let blurTarget = lyrics ? Self.interpolate(42.5 + 5*tallMix, 60, wideMix) : 80 + 20*wideMix
        blur = reduced ? blurTarget : Self.approach(blur, blurTarget, 30 * delta)
        blurMoving = abs(blurTarget-blur) > 0.001
        if reduced { fade = 1 }
        else if fade < 1, let mix { fade = max(fade, min(1, max(0, mix))) }
        else { fade += (1-fade) * (delta / 0.3) }
        if fade >= 0.999 { fade = 1 }
        drive = Self.approach(drive, reactive && playing && lyrics && !reduced ? 1 : 0, 2.5 * delta)

        let low = levels.x * drive, mid = levels.y * drive, high = levels.z * drive
        let bass = 0.9*low + 0.1*mid
        let zoom = (1 + 0.33*bass*bass)*(1.25 - 0.25*lyric)
        let density = Self.interpolate(min(size.x/645, size.y/1398), min(size.x/1366, size.y/1024), wideMix)
        let scale = 0.07 / ((max(1,density) * 20).rounded() * 0.05)
        let res = SIMD2(Int(min(160,max(12,(size.x*scale*0.5).rounded()))),
                        Int(min(160,max(12,(size.y*scale*0.5).rounded()))))
        let angle = phase * .pi / 30
        let longest = max(size.x,size.y)
        let triangle = Float(acos(min(1,max(-1,sin(wavePhase * .pi)))) / .pi)
        let wave = Self.smooth(min(1,max(0,Self.smooth(triangle)/0.78)))
        let uniforms = BellMeshUniforms(
            viewport: SIMD4(2*size.x/longest/zoom, -2*size.y/longest/zoom, size.x,size.y),
            orbit: SIMD4(0.1 + Float(cos(angle/140)), -Float(sin(angle/140)),
                         Float(cos(angle/70))/1.4, Float(sin(angle/70))/1.4),
            layers: SIMD4(Float(cos(angle/120))/2.8, Float(sin(angle/120))/2.8,
                          Float(cos(angle/90)) / -1.4, Float(sin(angle/90)) / -1.4),
            tone: SIMD4(fade, Self.interpolate(1.8,2.4,satMix), 1+low*0.076, high*0.166+(1-lyric)*0.5),
            shape: SIMD4(lyric,wave,Self.smooth(fade),longest*0.03))
        return (uniforms, res, blur*0.07)
    }

    private static func interpolate(_ a: Float, _ b: Float, _ x: Float) -> Float { a + (b-a)*x }
    private static func smooth(_ x: Float) -> Float { x*x*(3-2*x) }
    private static func approach(_ at: Float, _ target: Float, _ delta: Float) -> Float {
        at + min(delta,max(-delta,target-at))
    }
    private static func ease(_ t: Float) -> Float {
        if t <= 0 || t >= 1 { return t }
        var lo: Float = 0, hi: Float = 1
        for _ in 0..<12 {
            let mid = (lo+hi)*0.5, u = 1-mid
            let x = 3*u*u*mid*0.42 + 3*u*mid*mid*0.58 + mid*mid*mid
            if x < t { lo = mid } else { hi = mid }
        }
        return smooth((lo+hi)*0.5)
    }

    private struct Spring {
        private var value: Float = 0, velocity: Float = 0, target: Float = 0
        private var initialized = false
        var moving: Bool { value != target || velocity != 0 }
        mutating func step(_ state: Bool, _ seconds: Float, snap: Bool) -> Float {
            target = state ? 1 : 0
            if !initialized || snap {
                initialized = true; value = target; velocity = 0
            } else if moving {
                let omega = sqrt(Float(420)), displacement = value-target
                let momentum = velocity + omega*displacement, decay = exp(-omega*seconds)
                value = target + (displacement+momentum*seconds)*decay
                velocity = (velocity-omega*momentum*seconds)*decay
                if abs(value-target) < 0.001 && abs(velocity) < 0.01 { value = target; velocity = 0 }
            }
            return min(1,max(0,value))
        }
    }
}

struct BellMeshSpectrumEnvelope {
    private var history = [SIMD3<Float>](repeating: .zero, count: 4)
    private var peak: SIMD3<Float> = .zero, current: SIMD3<Float> = .zero
    private var sampleIndex = 0
    private var remainder: Float = 0
    private var lastSequence: UInt32 = 0

    mutating func update(_ sample: (levels: SIMD3<Float>, sequence: UInt32)?, seconds: Float) -> SIMD3<Float> {
        let sequence = sample?.sequence ?? 0
        if sequence == 0 || sequence != lastSequence {
            let data = sample?.levels ?? .zero
            let finite = SIMD3(data.x.isFinite ? data.x : 0, data.y.isFinite ? data.y : 0, data.z.isFinite ? data.z : 0)
            history[sampleIndex] = sequence != 0 ? simd_clamp(finite, .zero, SIMD3(repeating:1)) : .zero
            sampleIndex = (sampleIndex+1)%4
            lastSequence = sequence
        }
        remainder += min(0.5,max(0,seconds))*120
        let ticks = min(Int(remainder),8)
        remainder = remainder >= 9 ? 0 : remainder-Float(ticks)
        var weighted: SIMD3<Float> = .zero
        for age in 0..<4 { weighted += history[(sampleIndex+age)%4] * (Float(age+1)*0.1) }
        for _ in 0..<ticks {
            peak = simd_max(peak*SIMD3(0.98,0.99,0.999),weighted)
            current += (peak-current)*0.5
        }
        func response(_ x: Float) -> Float {
            x < 0.0001 ? 0 : min(1,max(0,x*x*x*(x*(6*x-15)+10)))
        }
        return SIMD3(response(current.x),response(current.y),response(current.z))
    }
}

