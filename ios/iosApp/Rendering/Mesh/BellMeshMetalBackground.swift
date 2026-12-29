// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import CoreImage
@preconcurrency import MetalKit
import OSLog
import QuartzCore
import SwiftUI
import UIKit
import ObjectiveC
import Darwin

/// Configure only Bell's own layers using the verified QuartzCore ObjC Bool ABI.
@MainActor enum BellNativeLayerComposition {
    private typealias BoolSet = @convention(c) (AnyObject,Selector,Bool)->Void
    private typealias CharSet = @convention(c) (AnyObject,Selector,Int8)->Void
    private typealias BoolGet = @convention(c) (AnyObject,Selector)->Bool
    private typealias CharGet = @convention(c) (AnyObject,Selector)->Int8
    @discardableResult private static func setFalse(_ layer:CALayer,getter:String,setter:String)->Bool {
        let gs=NSSelectorFromString(getter),ss=NSSelectorFromString(setter)
        guard let cls=object_getClass(layer),let g=class_getInstanceMethod(cls,gs),
              let s=class_getInstanceMethod(cls,ss),method_getNumberOfArguments(g)==2,
              method_getNumberOfArguments(s)==3 else{return false}
        let gr=method_copyReturnType(g);defer{free(gr)}
        let sr=method_copyReturnType(s);defer{free(sr)}
        guard let arg=method_copyArgumentType(s,2) else{return false}
        defer{free(arg)}
        guard String(cString:sr)=="v" else{return false}
        switch (String(cString:gr),String(cString:arg)) {
        case ("B","B"):
            unsafeBitCast(method_getImplementation(s),to:BoolSet.self)(layer,ss,false)
            return !unsafeBitCast(method_getImplementation(g),to:BoolGet.self)(layer,gs)
        case ("c","c"):
            unsafeBitCast(method_getImplementation(s),to:CharSet.self)(layer,ss,0)
            return unsafeBitCast(method_getImplementation(g),to:CharGet.self)(layer,gs)==0
        default:return false
        }
    }
    static func disableDisplayCompositing(_ layer:CALayer)->Bool {
        setFalse(layer,getter:"allowsDisplayCompositing",setter:"setAllowsDisplayCompositing:")
    }
    static func disableGroupBlending(_ layer:CALayer) {
        setFalse(layer,getter:"allowsGroupBlending",setter:"setAllowsGroupBlending:")
    }
    static func makePassThrough(_ view:UIView) {
        view.isOpaque=false;view.layer.isOpaque=false;view.layer.shouldRasterize=false
        view.layer.allowsGroupOpacity=false;disableGroupBlending(view.layer)
    }
}

@MainActor
final class BellMeshSelectionSource {
    weak var renderer: BellMeshRenderer?
    func capture(identity:String) async -> (image:UIImage, frame:CGRect)? {
        guard let renderer else { return nil }
        return await renderer.capture(identity:identity)
    }
}

@MainActor
struct BellMeshMetalBackground: UIViewRepresentable {
    let selectionSource:BellMeshSelectionSource
    let identity: String
    let cover: CGImage?
    let coverResolved: Bool
    let visible: Bool
    let foreground: Bool
    let playing: Bool
    let lyrics: Bool
    let reactive: Bool
    let reduceMotion: Bool
    let mix: Float?
    let readSpectrum: () async -> (levels: SIMD3<Float>, sequence: UInt32)?
    let cancelSpectrum: () -> Void

    func makeCoordinator() -> BellMeshRenderer { BellMeshRenderer() }
    func makeUIView(context: Context) -> BellMeshMetalSurface {
        let view = BellMeshMetalSurface()
        context.coordinator.attach(view)
        return view
    }
    func updateUIView(_ uiView: BellMeshMetalSurface, context: Context) {
        selectionSource.renderer=context.coordinator
        context.coordinator.update(self)
    }
    static func dismantleUIView(_ uiView: BellMeshMetalSurface, coordinator: BellMeshRenderer) {
        coordinator.detach()
    }
}

@MainActor
final class BellMeshMetalSurface: MTKView {
    weak var owner: BellMeshRenderer?

    init() {
        super.init(frame: .zero, device: BellMetalLibraries.device)
        isUserInteractionEnabled = false
        accessibilityElementsHidden = true
        isOpaque = false
        colorPixelFormat = .bgra8Unorm
        clearColor = MTLClearColor(red: 0.145, green: 0.145, blue: 0.153, alpha: 1)
        isPaused = true
        enableSetNeedsDisplay = true
        preferredFramesPerSecond = 60
        autoResizeDrawable = true
        framebufferOnly = true
        if let layer = layer as? CAMetalLayer {
            layer.colorspace = CGColorSpace(name: CGColorSpace.sRGB)
            layer.maximumDrawableCount = 2
            let compositor=BellNativeLayerComposition.disableDisplayCompositing(layer)
            Logger(subsystem:"com.mocharealm.bell",category:"MeshMetal").debug("CA backdrop display-compositing disabled: \(compositor)")
        }
        alpha = 0
    }

    @available(*, unavailable)
    required init(coder: NSCoder) { fatalError("Programmatic Bell Metal surface only.") }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        owner?.visibilityChanged()
    }

    var actuallyVisible: Bool {
        guard let scene = window?.windowScene, scene.activationState == .foregroundActive,
              window?.isHidden == false, !isHidden, bounds.width > 0, bounds.height > 0 else { return false }
        return true
    }
}

private enum BellMeshMetalError: Error { case noFunction(String), noQueue, noBuffer, noColorSpace }

private final class BellMeshGPU: @unchecked Sendable {
    let device: MTLDevice
    let queue: MTLCommandQueue
    let images: CIContext
    let sRGB: CGColorSpace
    let tone: MTLComputePipelineState
    let grid: MTLComputePipelineState
    let scene: MTLComputePipelineState
    let gaussian: MTLComputePipelineState
    let draw: MTLRenderPipelineState
    let indices: MTLBuffer

    init(device: MTLDevice, library: MTLLibrary) throws {
        self.device = device
        guard let queue = device.makeCommandQueue() else { throw BellMeshMetalError.noQueue }
        self.queue = queue
        guard let color = CGColorSpace(name: CGColorSpace.sRGB) else { throw BellMeshMetalError.noColorSpace }
        sRGB = color
        images = CIContext(mtlDevice: device, options: [.cacheIntermediates: false])

        func function(_ name: String) throws -> MTLFunction {
            guard let function = library.makeFunction(name: name) else { throw BellMeshMetalError.noFunction(name) }
            return function
        }
        tone = try device.makeComputePipelineState(function: function("bell_mesh_album_tone"))
        grid = try device.makeComputePipelineState(function: function("bell_mesh_grid"))
        scene = try device.makeComputePipelineState(function: function("bell_mesh_scene"))
        gaussian = try device.makeComputePipelineState(function: function("bell_mesh_gaussian"))
        let desc = MTLRenderPipelineDescriptor()
        desc.colorAttachments[0].pixelFormat = .bgra8Unorm
        desc.vertexFunction = try function("bell_mesh_vertex")
        desc.fragmentFunction = try function("bell_mesh_fragment")
        draw = try device.makeRenderPipelineState(descriptor: desc)
        guard let indexBuffer = BellMeshWarp.indices.withUnsafeBytes({ bytes -> MTLBuffer? in
            guard let base = bytes.baseAddress else { return nil }
            return device.makeBuffer(bytes: base, length: bytes.count, options: .storageModeShared)
        }) else { throw BellMeshMetalError.noBuffer }
        indices = indexBuffer
    }

    func privateTexture(width: Int, height: Int, pixel: MTLPixelFormat, usage: MTLTextureUsage) -> MTLTexture? {
        let descriptor = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: pixel, width: width,
                                                                  height: height, mipmapped: false)
        descriptor.storageMode = .private
        descriptor.usage = usage
        return device.makeTexture(descriptor: descriptor)
    }

    func work(_ encoder: MTLComputeCommandEncoder, pipe: MTLComputePipelineState, width: Int, height: Int) {
        // Rounded groups also work on iOS GPUs without non-uniform dispatch.
        let x = min(pipe.threadExecutionWidth, 16)
        let y = max(1, min(8, pipe.maxTotalThreadsPerThreadgroup / x))
        encoder.dispatchThreadgroups(MTLSize(width: (width+x-1)/x, height: (height+y-1)/y, depth: 1),
                                     threadsPerThreadgroup: MTLSize(width: x, height: y, depth: 1))
    }
}

@MainActor
final class BellMeshRenderer: NSObject, MTKViewDelegate {
    private struct Album {
        let key: String
        let source: CGImage
        let image: MTLTexture
        let points: MTLBuffer
        let tone: MTLBuffer
    }
    private struct Scratch {
        let size: SIMD2<Int>
        let first: MTLTexture
        let second: MTLTexture
    }

    nonisolated private static let log = Logger(subsystem: "com.mocharealm.bell", category: "MeshMetal")
    private static var compilers: [ObjectIdentifier: Task<BellMeshGPU?, Never>] = [:]
    private var waitingForPipeline = false
    private weak var view: BellMeshMetalSurface?
    private var request: BellMeshMetalBackground?
    private var gpu: BellMeshGPU?
    private var current: Album?
    private var previous: Album?
    private var cache: [Album] = []
    private var scratch: Scratch?
    private var scene = BellMeshSceneState()
    private var lastDraw: CFTimeInterval?
    private var redraw = true
    private var inFlight = 0
    private var commandFailures = 0
    private var spectrumTask: Task<Void, Never>?
    private var spectrumEnvelope = BellMeshSpectrumEnvelope()
    private var audioLevels: SIMD3<Float> = .zero
    private var wasWantingSpectrum = false
    private var lastSpectrumKey: String?
    private var spectralEpoch: UInt64 = 0
    private var blurWeights: [Float] = [Float](repeating: 0, count: 32)
    private var lastSigma: Float = -1

    // Final display pass, not the artwork input: retain only references already owned
    // by the live renderer. Allocate a readback target solely when Share opens.
    private var selectionFrame:(key:String, uniforms:BellMeshUniforms, points:MTLBuffer,
                                oldPoints:MTLBuffer, color:MTLTexture, bounds:CGRect)?
    func capture(identity:String) async -> (image:UIImage, frame:CGRect)? {
        guard let frame=selectionFrame, frame.key==identity, request?.identity==identity,
              let gpu, let buffer=gpu.queue.makeCommandBuffer(), frame.bounds.width>1, frame.bounds.height>1 else {return nil}
        let scale=min(1,768/max(frame.bounds.width,frame.bounds.height))
        let width=max(1,Int((frame.bounds.width*scale).rounded())), height=max(1,Int((frame.bounds.height*scale).rounded()))
        let descriptor=MTLTextureDescriptor.texture2DDescriptor(pixelFormat:.bgra8Unorm,width:width,height:height,mipmapped:false)
        descriptor.storageMode = .shared
        descriptor.usage = .renderTarget
        guard let target=gpu.queue.device.makeTexture(descriptor:descriptor) else {return nil}
        let pass=MTLRenderPassDescriptor()
        let attachment=pass.colorAttachments[0]!
        attachment.texture=target; attachment.loadAction = .clear; attachment.storeAction = .store
        attachment.clearColor=MTLClearColor(red:0.145,green:0.145,blue:0.153,alpha:1)
        guard let encoder=buffer.makeRenderCommandEncoder(descriptor:pass) else {return nil}
        var uniforms=frame.uniforms
        encoder.setRenderPipelineState(gpu.draw)
        encoder.setVertexBuffer(frame.points,offset:0,index:0)
        encoder.setVertexBuffer(frame.oldPoints,offset:0,index:1)
        encoder.setVertexBytes(&uniforms,length:MemoryLayout<BellMeshUniforms>.stride,index:2)
        encoder.setFragmentTexture(frame.color,index:0)
        encoder.setFragmentBytes(&uniforms,length:MemoryLayout<BellMeshUniforms>.stride,index:0)
        encoder.drawIndexedPrimitives(type:.triangle,indexCount:BellMeshWarp.indices.count,indexType:.uint16,indexBuffer:gpu.indices,indexBufferOffset:0)
        encoder.endEncoding()
        let ok:Bool=await withCheckedContinuation { continuation in
            buffer.addCompletedHandler { command in continuation.resume(returning:command.status == .completed) }
            buffer.commit()
        }
        guard ok, !Task.isCancelled, request?.identity==identity else {return nil}
        var pixels=Data(count:width*height*4)
        pixels.withUnsafeMutableBytes { raw in
            if let base=raw.baseAddress {target.getBytes(base,bytesPerRow:width*4,from:MTLRegionMake2D(0,0,width,height),mipmapLevel:0)}
        }
        guard let provider=CGDataProvider(data:pixels as CFData),let space=CGColorSpace(name:CGColorSpace.sRGB),
              let image=CGImage(width:width,height:height,bitsPerComponent:8,bitsPerPixel:32,bytesPerRow:width*4,space:space,
                                bitmapInfo:[.byteOrder32Little,CGBitmapInfo(rawValue:CGImageAlphaInfo.premultipliedFirst.rawValue)],
                                provider:provider,decode:nil,shouldInterpolate:true,intent:.defaultIntent) else {return nil}
        return (UIImage(cgImage:image),frame.bounds)
    }

    func attach(_ view: BellMeshMetalSurface) {
        self.view = view
        view.owner = self
        view.delegate = self
    }

    private func preparePipelineIfVisible() {
        guard gpu == nil, !waitingForPipeline, let view, view.actuallyVisible,
              request?.visible == true, request?.foreground == true, let device = view.device else { return }
        let key = ObjectIdentifier(device as AnyObject)
        if Self.compilers[key] == nil {
            let library = BellMetalLibraries.prepare(on: device)
            Self.compilers[key] = Task.detached(priority: .utility) {
                guard let prepared = await library.value else { return nil }
                do { return try BellMeshGPU(device: device, library: prepared.value) }
                catch {
                    Self.log.error("Mesh pipeline is unavailable. The static background remains active.")
                    return nil
                }
            }
        }
        let work = Self.compilers[key]
        waitingForPipeline = true
        Task { [weak self, weak view] in
            let ready = await work?.value
            guard let self, let view, self.view === view else { return }
            gpu = ready
            // Terminal per device success or failure, no work repeated per draw.
            redraw = true
            visibilityChanged()
        }
    }

    func update(_ next: BellMeshMetalBackground) {
        let before = request
        let changed = before?.identity != next.identity || before?.cover !== next.cover ||
            before?.coverResolved != next.coverResolved || before?.playing != next.playing ||
            before?.lyrics != next.lyrics || before?.reduceMotion != next.reduceMotion ||
            before?.visible != next.visible || before?.foreground != next.foreground ||
            before?.reactive != next.reactive || before?.mix != next.mix
        if before?.identity != next.identity {
            stopSpectrum(with: before?.cancelSpectrum)
        }
        request = next
        if next.coverResolved, next.cover == nil {
            current = nil; previous = nil; selectionFrame=nil; view?.alpha = 0
        }
        if changed { redraw = true; visibilityChanged() }
    }

    func detach() {
        stopSpectrum(with: request?.cancelSpectrum)
        view?.isPaused = true
        view?.enableSetNeedsDisplay = false
        view?.delegate = nil
        view?.owner = nil
        view = nil
        waitingForPipeline = false
        gpu = nil
        request = nil
        selectionFrame=nil
        current = nil; previous = nil; cache = []; scratch = nil
        lastDraw = nil
    }

    private var attachedVisible: Bool {
        request?.visible == true && request?.foreground == true && view?.actuallyVisible == true && gpu != nil
    }

    func visibilityChanged() {
        guard let view else { return }
        preparePipelineIfVisible()
        let visible = attachedVisible
        if !visible {
            view.isPaused = true
            view.enableSetNeedsDisplay = false
            lastDraw = nil
            redraw = true
            stopSpectrum(with: request?.cancelSpectrum)
            return
        }
        let renderPossible = request?.cover != nil || current != nil
        let moving = renderPossible && request?.reduceMotion == false &&
            (request?.playing == true || scene.settling || previous != nil)
        // Public screen capability supports the ordinary Apple caps (60
        // cover, 120 lyrics). The private low-capability product whitelist
        // is not an available public API. Paused/hidden surfaces remain idle.
        let screenMaximum = view.window?.windowScene?.screen.maximumFramesPerSecond ?? 60
        let preferred = min(screenMaximum, request?.lyrics == true ? 120 : 60)
        if view.preferredFramesPerSecond != preferred { view.preferredFramesPerSecond = preferred }
        view.isPaused = !moving
        view.enableSetNeedsDisplay = !moving && renderPossible
        if !moving, redraw, renderPossible { view.setNeedsDisplay() }
        updateSpectrumDemand()
    }

    private func updateSpectrumDemand() {
        guard attachedVisible, let r = request, current?.key == r.identity,
              r.playing, r.lyrics, r.reactive, !r.reduceMotion else {
            stopSpectrum(with: request?.cancelSpectrum)
            return
        }
        guard spectrumTask == nil else { return }
        wasWantingSpectrum = true
        let key = r.identity
        lastSpectrumKey = key
        spectralEpoch &+= 1
        let ticket = spectralEpoch
        spectrumTask = Task { [weak self] in
            defer {
                if let self, spectralEpoch == ticket { stopSpectrum(with: request?.cancelSpectrum) }
            }
            var previous = CACurrentMediaTime()
            while !Task.isCancelled {
                guard let self, attachedVisible, spectralEpoch == ticket, request?.identity == key else { break }
                let levels = await r.readSpectrum()
                guard !Task.isCancelled, attachedVisible, spectralEpoch == ticket, lastSpectrumKey == key else { break }
                let now = CACurrentMediaTime()
                audioLevels = spectrumEnvelope.update(levels, seconds: Float(min(0.25, max(0.001, now-previous))))
                previous = now
                do { try await Task.sleep(for: .milliseconds(16)) } catch { break }
            }
        }
    }

    private func stopSpectrum(with cancellation: (() -> Void)?) {
        // Settled, opt-out frames arrive here too; don't reallocate the envelope
        // or enqueue native cancellation when this surface did not request it.
        guard spectrumTask != nil || wasWantingSpectrum else { return }
        spectralEpoch &+= 1
        spectrumTask?.cancel()
        spectrumTask = nil
        lastSpectrumKey = nil
        if wasWantingSpectrum { cancellation?() }
        wasWantingSpectrum = false
        spectrumEnvelope = BellMeshSpectrumEnvelope()
        audioLevels = .zero
    }

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {
        redraw = true
        visibilityChanged()
    }

    func draw(in mtk: MTKView) {
        guard attachedVisible, let request, let gpu, inFlight < 2 else { return }
        guard request.cover != nil || current != nil else { return }
        let pixels = mtk.drawableSize
        guard pixels.width > 1, pixels.height > 1, pixels.width.isFinite, pixels.height.isFinite,
              let buffer = gpu.queue.makeCommandBuffer() else { return }
        buffer.label = "Bell Mesh"

        var candidate = current
        var fadeFrom = previous
        var nextScene = scene
        var newAsset: Album?
        if let nextCover = request.cover, candidate?.key != request.identity || candidate?.source !== nextCover {
            // Publish a new immutable cover only after all of its preparation
            // and its first mesh render have reached the same GPU command buffer.
            let next = cache.first { $0.key == request.identity && $0.source === nextCover } ??
                prepare(nextCover, key: request.identity, gpu: gpu, command: buffer)
            if let next {
                let reversing = fadeFrom?.key == next.key && fadeFrom?.source === next.source && nextScene.fade < 1 && !request.reduceMotion
                fadeFrom = candidate
                candidate = next
                newAsset = next
                if reversing { nextScene.reverseAlbumFade() }
                else { nextScene.newAlbum(hasPrevious: fadeFrom != nil, reduced: request.reduceMotion) }
            }
        }
        guard let current = candidate else { return }
        let now = CACurrentMediaTime()
        let delta = lastDraw.map { Float(now - $0) } ?? 0
        let values = nextScene.frame(size: SIMD2(Float(pixels.width), Float(pixels.height)), seconds: delta,
                                     playing: request.playing, lyrics: request.lyrics, levels: audioLevels,
                                     reactive: request.reactive, reduced: request.reduceMotion, mix: request.mix)
        if nextScene.fade >= 1 { fadeFrom = nil }
        let old = fadeFrom ?? current
        guard let work = textures(values.resolution, gpu: gpu) else { return }
        var uniforms = values.0
        guard let raster = buffer.makeComputeCommandEncoder() else { return }
        raster.label = "Mesh three cover layers and 4x resolve"
        raster.setComputePipelineState(gpu.scene)
        raster.setTexture(current.image, index: 0)
        raster.setTexture(old.image, index: 1)
        raster.setTexture(work.first, index: 2)
        raster.setBytes(&uniforms, length: MemoryLayout<BellMeshUniforms>.stride, index: 0)
        raster.setBuffer(current.tone, offset: 0, index: 1)
        raster.setBuffer(old.tone, offset: 0, index: 2)
        gpu.work(raster, pipe: gpu.scene, width: work.size.x, height: work.size.y)
        raster.endEncoding()

        let sigma = values.blurSigma
        if sigma != lastSigma {
            for i in blurWeights.indices { blurWeights[i] = exp(-Float(i*i)/(2*sigma*sigma)) }
            lastSigma = sigma
        }
        guard blur(buffer, gpu: gpu, work: work, sigma: sigma, horizontal: true),
              blur(buffer, gpu: gpu, work: work, sigma: sigma, horizontal: false),
              let pass = mtk.currentRenderPassDescriptor, let display = mtk.currentDrawable,
              let render = buffer.makeRenderCommandEncoder(descriptor: pass) else { return }
        render.label = "Mesh 65x65 warped mesh"
        render.setRenderPipelineState(gpu.draw)
        render.setVertexBuffer(current.points, offset: 0, index: 0)
        render.setVertexBuffer(old.points, offset: 0, index: 1)
        render.setVertexBytes(&uniforms, length: MemoryLayout<BellMeshUniforms>.stride, index: 2)
        render.setFragmentTexture(work.first, index: 0)
        render.setFragmentBytes(&uniforms, length: MemoryLayout<BellMeshUniforms>.stride, index: 0)
        render.drawIndexedPrimitives(type: .triangle, indexCount: BellMeshWarp.indices.count, indexType: .uint16,
                                     indexBuffer: gpu.indices, indexBufferOffset: 0)
        render.endEncoding()
        selectionFrame = current.key == request.identity && current.source === request.cover
            ? (current.key,uniforms,current.points,old.points,work.first,mtk.convert(mtk.bounds,to:nil)) : nil
        buffer.present(display)
        // Only commit cache state for fully encoded frames. The serial Metal
        // queue orders asset writes before a subsequent frame may sample them.
        self.current = current
        previous = fadeFrom
        scene = nextScene
        lastDraw = now
        if let newAsset {
            cache.removeAll { $0.key == newAsset.key }
            cache.append(newAsset)
            // Retained CGImage identity prevents a same-key image revision
            // from reusing stale texture state. Bound the extra retention,
            // including old decoded artwork, rather than cache four huge images.
            let budget = 24 * 1024 * 1024
            while cache.count > 1 &&
                    (cache.count > 4 || cache.reduce(0, { $0 + $1.source.bytesPerRow * $1.source.height }) > budget) {
                cache.removeFirst()
            }
        }
        inFlight += 1
        redraw = false
        mtk.alpha = 1
        buffer.addCompletedHandler { [weak self] command in
            let success = command.status == .completed
            Task { @MainActor [weak self] in
                guard let self else { return }
                inFlight -= 1
                if !success {
                    self.current = nil; previous = nil; cache = []; selectionFrame = nil
                    view?.alpha = 0
                    commandFailures += 1
                    if commandFailures >= 2 {
                        self.gpu = nil
                        Self.log.error("Mesh rendering stopped after repeated Metal command failures.")
                    }
                    if attachedVisible { redraw = true }
                } else { commandFailures = 0 }
                visibilityChanged()
            }
        }
        buffer.commit()
        visibilityChanged()
    }

    private func prepare(_ source: CGImage, key: String, gpu: BellMeshGPU, command: MTLCommandBuffer) -> Album? {
        let width = min(128,source.width), height = min(128,source.height)
        guard width > 0, height > 0,
              let image = gpu.privateTexture(width: width, height: height, pixel: .bgra8Unorm,
                                              usage: [.shaderRead, .shaderWrite, .renderTarget]),
              let points = gpu.device.makeBuffer(length: MemoryLayout<SIMD4<Float>>.stride * 65 * 65, options: .storageModePrivate),
              let tone = gpu.device.makeBuffer(length: MemoryLayout<SIMD4<Float>>.stride, options: .storageModePrivate) else { return nil }
        let colorManaged = CIImage(cgImage: source).transformed(
            by: CGAffineTransform(scaleX: CGFloat(width) / CGFloat(source.width), y: CGFloat(height) / CGFloat(source.height)))
        gpu.images.render(colorManaged, to: image, commandBuffer: command,
                          bounds: CGRect(x: 0, y: 0, width: CGFloat(width), height: CGFloat(height)), colorSpace: gpu.sRGB)

        guard let palette = command.makeComputeCommandEncoder() else { return nil }
        palette.setComputePipelineState(gpu.tone)
        palette.setTexture(image, index: 0)
        palette.setBuffer(tone, offset: 0, index: 0)
        palette.dispatchThreadgroups(MTLSize(width: 1, height: 1, depth: 1),
                                     threadsPerThreadgroup: MTLSize(width: 64, height: 1, depth: 1))
        palette.endEncoding()
        guard let geometry = command.makeComputeCommandEncoder() else { return nil }
        geometry.setComputePipelineState(gpu.grid)
        BellMeshWarp.knots(for: key).withUnsafeBytes { bytes in
            if let base = bytes.baseAddress { geometry.setBytes(base, length: bytes.count, index: 0) }
        }
        geometry.setBuffer(points, offset: 0, index: 1)
        gpu.work(geometry, pipe: gpu.grid, width: 65, height: 65)
        geometry.endEncoding()
        return Album(key: key, source: source, image: image, points: points, tone: tone)
    }

    private func textures(_ size: SIMD2<Int>, gpu: BellMeshGPU) -> Scratch? {
        if let scratch, scratch.size == size { return scratch }
        guard let a = gpu.privateTexture(width: size.x, height: size.y, pixel: .rgba16Float, usage: [.shaderRead, .shaderWrite]),
              let b = gpu.privateTexture(width: size.x, height: size.y, pixel: .rgba16Float, usage: [.shaderRead, .shaderWrite]) else { return nil }
        let value = Scratch(size: size, first: a, second: b)
        scratch = value
        return value
    }

    private func blur(_ command: MTLCommandBuffer, gpu: BellMeshGPU, work: Scratch, sigma: Float, horizontal: Bool) -> Bool {
        guard let encoder = command.makeComputeCommandEncoder() else { return false }
        encoder.label = horizontal ? "Mesh horizontal Gaussian" : "Mesh vertical Gaussian"
        encoder.setComputePipelineState(gpu.gaussian)
        encoder.setTexture(horizontal ? work.first : work.second, index: 0)
        encoder.setTexture(horizontal ? work.second : work.first, index: 1)
        blurWeights.withUnsafeBytes { bytes in
            if let base = bytes.baseAddress { encoder.setBytes(base, length: bytes.count, index: 0) }
        }
        var settings = SIMD2(UInt32(min(31, Int((sigma*4).rounded()))), horizontal ? UInt32(1) : 0)
        encoder.setBytes(&settings, length: MemoryLayout<SIMD2<UInt32>>.stride, index: 1)
        gpu.work(encoder, pipe: gpu.gaussian, width: work.size.x, height: work.size.y)
        encoder.endEncoding()
        return true
    }
}

