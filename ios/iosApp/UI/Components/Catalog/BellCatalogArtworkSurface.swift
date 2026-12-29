// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

// Artwork transformations are derived from authorized image bytes. One bounded render
// per account/art revision/requested pixels/effect; image fetching stays in BellModel.
struct CatalogRGB: Hashable, Sendable {
    var r: Double; var g: Double; var b: Double
    init(_ r: Double, _ g: Double, _ b: Double) { self.r = r; self.g = g; self.b = b }
    init(hex: Int) { self.init(Double(hex >> 16 & 255)/255, Double(hex >> 8 & 255)/255, Double(hex & 255)/255) }
    var color: Color { Color(.sRGB, red: r, green: g, blue: b) }
    // Compose Color.lerp interpolates in Oklab, then converts to the destination sRGB space.
    func mixed(with other: CatalogRGB, fraction t: Double) -> CatalogRGB {
        func lab(_ c: CatalogRGB) -> (Double,Double,Double) {
            func lin(_ x: Double) -> Double { x <= 0.04045 ? x/12.92 : pow((x+0.055)/1.055,2.4) }
            let r=lin(c.r),g=lin(c.g),b=lin(c.b)
            let l=cbrt(0.4122214708*r+0.5363325363*g+0.0514459929*b)
            let m=cbrt(0.2119034982*r+0.6806995451*g+0.1073969566*b)
            let s=cbrt(0.0883024619*r+0.2817188376*g+0.6299787005*b)
            return (0.2104542553*l+0.793617785*m-0.0040720468*s,1.9779984951*l-2.428592205*m+0.4505937099*s,0.0259040371*l+0.7827717662*m-0.808675766*s)
        }
        let x=lab(self),y=lab(other)
        let L=x.0+(y.0-x.0)*t,A=x.1+(y.1-x.1)*t,B=x.2+(y.2-x.2)*t
        func cube(_ a:Double)->Double { a*a*a }
        let l=cube(L+0.3963377774*A+0.2158037573*B), m=cube(L-0.1055613458*A-0.0638541728*B), s=cube(L-0.0894841775*A-1.291485548*B)
        func srgb(_ v:Double)->Double { min(1,max(0,v<=0.0031308 ? 12.92*v : 1.055*pow(v,1/2.4)-0.055)) }
        return .init(srgb(4.0767416621*l-3.3077115913*m+0.2309699292*s),srgb(-1.2684380046*l+2.6097574011*m-0.3413193965*s),srgb(-0.0041960863*l-0.7034186147*m+1.707614701*s))
    }
    var artistBackground: CatalogRGB {
        let tint=mixed(with:.init(0,0,0),fraction:0.24)
        func linear(_ c:Double)->Double { c<=0.04045 ? c/12.92 : pow((c+0.055)/1.055,2.4) }
        let lum=0.2126*linear(tint.r)+0.7152*linear(tint.g)+0.0722*linear(tint.b)
        return lum>0.14 ? tint.mixed(with:.init(0,0,0),fraction:1-cbrt(0.14/lum)) : tint
    }
    var dark: Color { mixed(with:.init(0,0,0),fraction:0.2).color }
    var captionShade: Double {
        func luminance(_ alpha: Double) -> Double {
            func linear(_ c: Double) -> Double {
                let v = c*(1-alpha)
                return v <= 0.04045 ? v/12.92 : pow((v+0.055)/1.055,2.4)
            }
            return 0.2126*linear(r)+0.7152*linear(g)+0.0722*linear(b)
        }
        guard luminance(0) > 0.12 else { return 0 }
        var lo = 0.0, hi = 1.0
        for _ in 0..<8 {
            let mid = (lo+hi)/2
            if luminance(mid) > 0.12 { lo=mid } else { hi=mid }
        }
        return hi
    }
    static let neutral = CatalogRGB(hex: 0x48484a)
    static func genre(_ name: String) -> CatalogRGB {
        let colors = [0xd72a6b, 0x4979d8, 0xa78a0b, 0x7041b5, 0xe45638]
        let hash = name.utf16.reduce(UInt32(0)) { ($0 &* 31) &+ UInt32($1) }
        return CatalogRGB(hex: colors[Int(hash & 0x7fffffff) % colors.count])
    }
}

enum CatalogEffect: Hashable, Sendable {
    case portrait, artistHero, reflection(CGFloat), duotone(CatalogRGB)
}

private struct CatalogCG: @unchecked Sendable { let cg: CGImage }

struct CatalogPaint: @unchecked Sendable {
    let base: CatalogRGB
    let extra: CGImage?
}

private actor CatalogColorWorker {
    static let shared = CatalogColorWorker()
    private let context: CIContext = {
        let rgb = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        return CIContext(options: [.cacheIntermediates: false, .workingColorSpace: rgb, .outputColorSpace: rgb])
    }()
    func derive(_ input: CatalogCG, _ effect: CatalogEffect) -> CatalogPaint {
        let source = input.cg
        let base = Self.dominant(source)
        switch effect {
        case .portrait, .artistHero: return CatalogPaint(base: base, extra: nil)
        case .reflection(let points):
            let img = CIImage(cgImage: source)
            let ratio = min(1, 160 / max(img.extent.width, img.extent.height))
            let small = img.transformed(by: CGAffineTransform(scaleX: ratio, y: ratio))
            let blurred = small.clampedToExtent().applyingFilter("CIColorControls", parameters: [kCIInputSaturationKey: 1.5])
                .applyingFilter("CIGaussianBlur", parameters: [kCIInputRadiusKey: 48 * small.extent.width/max(1,points)]).cropped(to: small.extent)
            return CatalogPaint(base: base, extra: context.createCGImage(blurred, from: small.extent))
        case .duotone(let tone):
            // Same Rec.709 luminance -> shadow/highlight map as SearchScreen.kt; retain alpha.
            let img = CIImage(cgImage: source)
            let low = CatalogRGB(0,0,0).mixed(with:tone,fraction:0.26)
            let high = tone.mixed(with:.init(1,1,1),fraction:0.51)
            func row(_ lo: Double,_ hi: Double) -> CIVector {
                let gain = CGFloat(hi-lo)
                return CIVector(x: 0.2126*gain, y: 0.7152*gain, z: 0.0722*gain, w: 0)
            }
            let mapped = img.applyingFilter("CIColorMatrix", parameters: [
                "inputRVector": row(low.r,high.r), "inputGVector": row(low.g,high.g), "inputBVector": row(low.b,high.b),
                "inputAVector": CIVector(x: 0,y: 0,z: 0,w: 1),
                "inputBiasVector": CIVector(x: CGFloat(low.r), y: CGFloat(low.g), z: CGFloat(low.b), w: 0)
            ])
            return CatalogPaint(base: base, extra: context.createCGImage(mapped, from: img.extent))
        }
    }
    nonisolated private static func dominant(_ image: CGImage) -> CatalogRGB {
        let side = 24
        var bytes = [UInt8](repeating: 0, count: side*side*4)
        let ok = bytes.withUnsafeMutableBytes { raw -> Bool in
            guard let space = CGColorSpace(name: CGColorSpace.sRGB),
                  let ctx = CGContext(data: raw.baseAddress, width: side, height: side, bitsPerComponent: 8,
                                      bytesPerRow: side*4, space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue) else { return false }
            ctx.draw(image, in: CGRect(x: 0, y: 0, width: CGFloat(side), height: CGFloat(side)))
            return true
        }
        guard ok else { return .neutral }
        struct Bucket { var weight = 0.0; var r = 0.0; var g = 0.0; var b = 0.0 }
        var buckets = [Bucket](repeating: Bucket(), count: 512)
        var neutral = 0.0, luminance = 0.0, chromatic = 0.0
        for n in stride(from: 0, to: bytes.count, by: 4) {
            let alpha = Double(bytes[n+3])/255
            guard alpha >= 0.5 else { continue }
            let r = min(1,Double(bytes[n])/255/alpha), g = min(1,Double(bytes[n+1])/255/alpha), b = min(1,Double(bytes[n+2])/255/alpha)
            let hi = max(r,max(g,b)), lo = min(r,min(g,b)), sat = (hi-lo)/max(0.001,hi)
            if sat <= 0.12 || hi < 0.12 { neutral += alpha; luminance += alpha*(0.2126*r + 0.7152*g + 0.0722*b) }
            else { chromatic += alpha }
            guard hi >= 0.12, hi <= 0.95, sat > 0.12 else { continue }
            let k = (Int(r*7) << 6) | (Int(g*7) << 3) | Int(b*7), w = 0.4+sat
            buckets[k].weight += w; buckets[k].r += r*w; buckets[k].g += g*w; buckets[k].b += b*w
        }
        let best = buckets.max { $0.weight < $1.weight } ?? Bucket()
        if neutral > 0 && (chromatic < neutral*0.15 || best.weight == 0) {
            let v = min(0.5,max(0.18,luminance/neutral)); return .init(v,v,v)
        }
        guard best.weight > 0 else { return .neutral }
        let r = best.r/best.weight, g = best.g/best.weight, b = best.b/best.weight, hi = max(r,max(g,b))
        let f = min(0.8,max(0.3,hi))/max(hi,0.001)
        return .init(r*f,g*f,b*f)
    }
}

@MainActor private final class CatalogArtworkCache {
    static let shared = CatalogArtworkCache()
    private final class Box: NSObject { let value: CatalogPaint; init(_ v: CatalogPaint) { value = v } }
    private let cache = NSCache<NSString, Box>()
    private let palette = NSCache<NSString, UIColor>()
    private var currentEpoch: Int?
    init() { cache.totalCostLimit = 18*1024*1024; cache.countLimit = 90; palette.countLimit = 300 }
    func effect(_ key: String, paletteKey: String, epoch: Int, source: CatalogCG, mode: CatalogEffect) async -> CatalogPaint {
        if currentEpoch != epoch { currentEpoch = epoch; cache.removeAllObjects(); palette.removeAllObjects() }
        if mode == .portrait, let c = palette.object(forKey: paletteKey as NSString) {
            var r: CGFloat = 0,g: CGFloat = 0,b: CGFloat = 0,a: CGFloat = 0
            if c.getRed(&r, green: &g, blue: &b, alpha: &a) { return .init(base: .init(Double(r),Double(g),Double(b)), extra: nil) }
        }
        if let hit = cache.object(forKey: key as NSString) { return hit.value }
        let result = await CatalogColorWorker.shared.derive(source, mode)
        guard !Task.isCancelled, currentEpoch == epoch else { return result }
        let c = result.base
        palette.setObject(UIColor(red: CGFloat(c.r), green: CGFloat(c.g), blue: CGFloat(c.b), alpha: 1), forKey: paletteKey as NSString)
        cache.setObject(Box(result), forKey: key as NSString, cost: result.extra.map { $0.bytesPerRow * $0.height } ?? 32)
        return result
    }
}

@MainActor private func bellCatalogPaletteKey(model: BellModel, item: Item) -> String {
    "\(ObjectIdentifier(model))/\(model.accountEpoch)/\(item.id.utf8.count):\(item.id)/\(item.artworkKey ?? "")"
}

/// Reuses the artwork-derived palette already shared by the Home and catalog surfaces.
@MainActor func bellCatalogArtworkGradient(model: BellModel, item: Item, cover: CGImage) async -> [Color] {
    let epoch = model.accountEpoch
    let key = bellCatalogPaletteKey(model: model, item: item)
    let paint = await CatalogArtworkCache.shared.effect(key + "/gradient", paletteKey: key, epoch: epoch,
                                                        source: .init(cg: cover), mode: .portrait)
    let base = epoch == model.accountEpoch && !Task.isCancelled ? paint.base : CatalogRGB.neutral
    return [base.color, base.dark]
}

@MainActor struct CatalogImageSurface<Content: View>: View {
    let model: BellModel; let item: Item; let points: CGFloat; let mode: CatalogEffect
    let fallback: Item?
    @ViewBuilder let content: (UIImage?, CatalogPaint) -> Content
    init(model: BellModel, item: Item, points: CGFloat, mode: CatalogEffect, fallback: Item? = nil,
         @ViewBuilder content: @escaping (UIImage?, CatalogPaint) -> Content) {
        self.model = model
        self.item = item
        self.points = points
        self.mode = mode
        self.fallback = fallback
        self.content = content
    }

    @Environment(\.displayScale) private var scale
    @State private var result: (key: String, image: UIImage, paint: CatalogPaint)?
    private var pixels: Int { max(64, min(1000, Int(ceil(points*scale/32))*32)) }
    private var paletteKey: String { bellCatalogPaletteKey(model: model, item: item) + (mode == .artistHero ? "/artistHero/" + (item.backdropTag ?? "") : "") }
    private var key: String { "\(paletteKey)/\(pixels)/\(mode)/\(fallback.map { bellCatalogPaletteKey(model:model,item:$0) } ?? "")" }
    var body: some View {
        let current = result?.key == key ? result : nil
        // Keep the request attached to a concrete host even when a caller's
        // initial @ViewBuilder branch contains no decoded image.
        ZStack { content(current?.image, current?.paint ?? CatalogPaint(base: .neutral, extra: nil)) }
            .task(id: key) {
                let identity = key, epoch = model.accountEpoch
                let backdrop = mode == .artistHero && item.backdropTag != nil ? await model.image(for:item,pixels:pixels,artistBackdrop:true) : nil
                var image = backdrop
                if image == nil && !Task.isCancelled { image = await model.image(for:item,pixels:pixels) }
                var sourceKey = paletteKey
                if image == nil, let fallback, fallback.id != item.id, !Task.isCancelled, epoch == model.accountEpoch {
                    image = await model.image(for:fallback,pixels:pixels)
                    sourceKey = bellCatalogPaletteKey(model:model,item:fallback)
                }
                guard let img=image, let cg=img.cgImage, !Task.isCancelled, epoch == model.accountEpoch else { return }
                let paint = await CatalogArtworkCache.shared.effect(identity, paletteKey:sourceKey, epoch:epoch, source:.init(cg:cg), mode:mode)
                guard !Task.isCancelled, epoch == model.accountEpoch else { return }
                result = (identity, img, paint)
            }
    }
}
