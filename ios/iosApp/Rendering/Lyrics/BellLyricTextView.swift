// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import CoreText
import NaturalLanguage
import SwiftUI
import UIKit

@MainActor
struct BellShapedLyricLine: UIViewRepresentable {
    let line: Lyrics.Line
    let typography: BellLyricTypography
    let karaoke: Bool
    let reading: Bool
    let position: TimeInterval?
    let focused: Bool
    let reduced: Bool
    let enhancedPaint: Bool
    var clock: PlaybackSnapshot? = nil
    var allowProfileEffects: Bool = true

    func makeUIView(context: Context) -> BellLyricTextView {
        let view = BellLyricTextView()
        view.isOpaque = false
        view.isUserInteractionEnabled = false
        view.isAccessibilityElement = true
        apply(to: view)
        return view
    }

    func updateUIView(_ uiView: BellLyricTextView, context: Context) { apply(to: uiView) }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: BellLyricTextView, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite, width > 1 else { return nil }
        return CGSize(width: width, height: uiView.heightThatFits(width))
    }

    private func apply(to view: BellLyricTextView) {
        view.apply(line: line, typography: typography, karaoke: karaoke, reading: reading, position: position, focused: focused, reduced: reduced, enhancedPaint: enhancedPaint, allowProfileEffects: allowProfileEffects)
        view.bind(clock)
    }
}

/// One native text surface for an untimed translation or line pronunciation.
/// Rewrap only when the actual source, font, width or alignment changes.
/// The displayed breaks have no effect on the original accessibility text.
@MainActor
struct BellBalancedLyricCaption: UIViewRepresentable {
    let text:String
    let font:UIFont
    let rightAligned:Bool
    let language:String?
    var translation:String?=nil
    var translationFont:UIFont?=nil
    var translationLanguage:String?=nil

    func makeUIView(context:Context)->CaptionView {CaptionView()}
    func updateUIView(_ view:CaptionView,context:Context) {view.configure(self)}
    func sizeThatFits(_ proposal:ProposedViewSize,uiView:CaptionView,context:Context)->CGSize? {
        guard let width=proposal.width,width.isFinite,width>0 else{return nil}
        uiView.configure(self)
        return CGSize(width:width,height:uiView.heightThatFits(width))
    }

    @MainActor final class CaptionView:UIView {
        private struct Inputs:Equatable {
            let text:String,font:UIFont,right:Bool,language:String?
            let translation:String?,translationFont:UIFont?,translationLanguage:String?
        }
        private var input:Inputs?
        private var widthKey:CGFloat=0
        private var lines:[CTLine]=[],origins:[CGPoint]=[]
        private var height:CGFloat=0

        override init(frame:CGRect) {
            super.init(frame:frame)
            isOpaque=false;backgroundColor = .clear;isUserInteractionEnabled=false
            isAccessibilityElement=true;accessibilityTraits = .staticText
            layer.drawsAsynchronously=false
            contentMode = .redraw
        }
        required init?(coder:NSCoder){return nil}

        func configure(_ value:BellBalancedLyricCaption) {
            let next=Inputs(text:value.text,font:value.font,right:value.rightAligned,language:value.language,
                translation:value.translation,translationFont:value.translationFont,translationLanguage:value.translationLanguage)
            guard input != next else{return}
            input=next;widthKey=0
            accessibilityLabel=value.text
            invalidateIntrinsicContentSize();setNeedsLayout();setNeedsDisplay()
        }

        private static func shape(_ text:String,font:UIFont,width:CGFloat,language:String?,right:Bool)->[CTLine] {
            guard !text.isEmpty else{return []}
            let paragraph=NSMutableParagraphStyle();paragraph.alignment=right ? .right:.left
            paragraph.lineBreakMode = .byWordWrapping;paragraph.lineBreakStrategy = .init(rawValue:3)
            var attributes:[NSAttributedString.Key:Any]=[.font:font,.foregroundColor:UIColor.white,.paragraphStyle:paragraph]
            if let language,!language.isEmpty {attributes[NSAttributedString.Key(rawValue:kCTLanguageAttributeName as String)]=language}
            let source=NSAttributedString(string:text,attributes:attributes)
            let framesetter=CTFramesetterCreateWithAttributedString(source)
            let setter=CTFramesetterGetTypesetter(framesetter)
            if let lines=BellLyricTextView.balancedLines(source,typesetter:setter,width:width,language:language) {return lines}
            // Same native greedy fallback as timed text when an indivisible
            // grapheme or native cluster is wider than the available lane.
            let all=CFRange(location:0,length:source.length)
            let measured=CTFramesetterSuggestFrameSizeWithConstraints(framesetter,all,nil,
                CGSize(width:width,height:.greatestFiniteMagnitude),nil)
            var h=max(ceil(measured.height)+2,ceil(font.lineHeight))
            var frame=CTFramesetterCreateFrame(framesetter,all,CGPath(rect:CGRect(x:0,y:0,width:width,height:h),transform:nil),nil)
            for _ in 0..<4 where CTFrameGetVisibleStringRange(frame).length<source.length {
                h+=ceil(font.lineHeight)
                frame=CTFramesetterCreateFrame(framesetter,all,CGPath(rect:CGRect(x:0,y:0,width:width,height:h),transform:nil),nil)
            }
            return (CTFrameGetLines(frame) as? [CTLine] ?? []).map {
                BellLyricTextView.trimmedVisualLine($0,typesetter:setter,text:text as NSString)
            }
        }

        // Accompanist LyricsPreparation.kt:646–696. Keep explicitly authored
        // phonetic hard breaks; otherwise distribute words (or graphemes)
        // by the balanced translation's non-whitespace UTF16 row weights.
        private static func align(_ phonetic:String,to translationRows:[String])->String {
            let count=translationRows.count
            guard count>=2,!phonetic.contains("\n"),!phonetic.contains("\r") else{return phonetic}
            let weights=translationRows.map{max(1,$0.utf16.filter{unit in
                guard let scalar=Unicode.Scalar(unit) else{return true}
                return !CharacterSet.whitespacesAndNewlines.contains(scalar)
            }.count)}
            let total=Float(weights.reduce(0,+))
            let words=phonetic.split(whereSeparator:{$0.isWhitespace}).map(String.init)
            guard !words.isEmpty else{return phonetic}
            if words.count>=count {
                var rows:[String]=[],start=0,weight=0
                for row in 0..<(count-1) {
                    weight+=weights[row]
                    let remaining=count-row-1,target=Int(Float(words.count*weight)/total)
                    let end=max(start+1,min(words.count-remaining,target))
                    rows.append(words[start..<end].joined(separator:" "));start=end
                }
                rows.append(words[start...].joined(separator:" "))
                return rows.joined(separator:"\n")
            }
            let source=phonetic as NSString
            var candidates:[Int]=[],at=0
            while at<source.length {
                let range=source.rangeOfComposedCharacterSequence(at:at)
                at=NSMaxRange(range)
                if at<source.length {candidates.append(at)}
            }
            guard candidates.count>=count-1 else{return phonetic}
            var rows:[String]=[],start=0,weight=0
            for row in 0..<(count-1) {
                weight+=weights[row]
                let remaining=count-row-1,target=Int(Float(source.length*weight)/total)
                guard let first=candidates.firstIndex(where:{$0>start}) else{return phonetic}
                let last=candidates.count-remaining
                guard first<=last, candidates.indices.contains(last) else{return phonetic}
                let valid=candidates[first...last].filter{
                    !source.substring(with:NSRange(location:start,length:$0-start))
                        .trimmingCharacters(in:.whitespacesAndNewlines).isEmpty
                }
                guard let end=valid.min(by:{abs($0-target)<abs($1-target)}) else{return phonetic}
                rows.append(source.substring(with:NSRange(location:start,length:end-start))
                    .trimmingCharacters(in:.whitespacesAndNewlines));start=end
            }
            rows.append(source.substring(from:start).trimmingCharacters(in:.whitespacesAndNewlines))
            return rows.joined(separator:"\n")
        }

        func heightThatFits(_ proposed:CGFloat)->CGFloat {
            guard let input,proposed.isFinite,proposed>0 else{return 0}
            let width=max(1,floor(proposed))
            if widthKey==width{return height}
            widthKey=width
            var displayed=input.text
            if let translation=input.translation,let font=input.translationFont,!translation.isEmpty {
                let source=translation as NSString
                let translated=Self.shape(translation,font:font,width:width,language:input.translationLanguage,right:input.right)
                let rows=translated.compactMap { line -> String? in
                    let range=CTLineGetStringRange(line)
                    guard range.location>=0,range.length>=0,range.location+range.length<=source.length else{return nil}
                    return source.substring(with:NSRange(location:range.location,length:range.length))
                }
                displayed=Self.align(displayed,to:rows)
            }
            lines=Self.shape(displayed,font:input.font,width:width,language:input.language,right:input.right)
            // As in the timed text path, native font ascent/descent owns
            // baseline spacing; there is no additional fixed paragraph gap.
            let metrics=lines.map { line -> (CGFloat,CGFloat) in
                var ascent:CGFloat=0,descent:CGFloat=0
                _=CTLineGetTypographicBounds(line,&ascent,&descent,nil)
                return ascent+descent>0 ? (ascent,descent):(input.font.ascender,-input.font.descender)
            }
            height=ceil(metrics.reduce(0){$0+$1.0+$1.1})
            var y=height;origins=[]
            for (line,metric) in zip(lines,metrics) {
                y-=metric.0
                let x=CGFloat(CTLineGetPenOffsetForFlush(line,input.right ? 1:0,Double(width)))
                origins.append(CGPoint(x:x,y:y));y-=metric.1
            }
            setNeedsDisplay()
            return height
        }

        override var intrinsicContentSize:CGSize {CGSize(width:UIView.noIntrinsicMetric,height:heightThatFits(bounds.width))}
        override func layoutSubviews(){super.layoutSubviews();_ = heightThatFits(bounds.width)}
        override func draw(_ rect:CGRect){
            guard let context=UIGraphicsGetCurrentContext(),bounds.width>0,bounds.height>0 else{return}
            context.saveGState();defer{context.restoreGState()}
            context.translateBy(x:0,y:bounds.height);context.scaleBy(x:1,y:-1)
            context.textMatrix = .identity
            for (line,origin) in zip(lines,origins){context.textPosition=origin;CTLineDraw(line,context)}
        }
    }
}

/// Typesets an entire lyric sentence once for each layout key. Playback does
/// not change attributes, glyph metrics, or wrapping. Only the paint of the
/// already-shaped glyph clusters changes.
@MainActor
final class BellLyricTextView: UIView,BellLyricFrameClient {
    private struct ShapeKey: Equatable {
        let line: Lyrics.Line
        let reading: Bool
        let allowProfileEffects: Bool
        let typography: BellLyricTypography
        let width: CGFloat
        let textSize: UIContentSizeCategory
        let displayScale: CGFloat
    }

    private struct TimedSpan {
        let textRange: NSRange
        let start: TimeInterval?
        let end: TimeInterval?
        let annotation: String?
    }

    private struct Interval: Equatable {
        let start: TimeInterval
        let end: TimeInterval

    }

    private struct Still {
        let run:CTRun, range:CFRange, origin:CGPoint, row:Int
    }
    private struct Caption {let text:CTLine; let origin:CGPoint; let row:Int}
    private struct GlyphInterval {
        let textRange:NSRange
        let source:NSRange
        let row:Int

        let run: CTRun
        let origin: CGPoint
        var glyphs: CFRange
        var ink: CGRect = .null
        let rightToLeft: Bool
        let interval: Interval
    }

    private struct Shape {
        let id: UUID
        let lines: [CTLine]
        let origins: [CGPoint]
        let height: CGFloat
        let timedGlyphs: [GlyphInterval]
        let paintInputs: [BellLyricFXSurface.Ink]
        let rows:[BellLyricFXSurface.Band]
        let still:[Still]
        let captions:[Caption]
    }

    private struct UnitID:Hashable {let source:Int,ordinal:Int}
    private struct DrawUnit {
        let run:CTRun,range:CFRange,origin:CGPoint,point:CGPoint,row:Int
        let fx:BellLyricFXSurface.Ink?
    }
    private struct InkID:Hashable {let run:ObjectIdentifier,index:Int}
    private static func mappedUnits(_ shape:Shape)->[UnitID:DrawUnit] {
        var effects=[InkID:BellLyricFXSurface.Ink](),indices=[Int:Int](),units=[UnitID:DrawUnit]()
        for fx in shape.paintInputs {
            for i in fx.glyphs.location..<(fx.glyphs.location+fx.glyphs.length) {effects[InkID(run:ObjectIdentifier(fx.run),index:i)]=fx}
        }
        let lines=shape.lines,origins=shape.origins
        for (r,line) in lines.enumerated() {
            for run in CTLineGetGlyphRuns(line) as? [CTRun] ?? [] {
                for j in 0..<CTRunGetGlyphCount(run) {
                    let range=CFRange(location:j,length:1)
                    var index:CFIndex=0,point=CGPoint.zero
                    CTRunGetStringIndices(run,range,&index);CTRunGetPositions(run,range,&point)
                    let ordinal=indices[index,default:0];indices[index]=ordinal+1
                    let origin=origins[r];point.x+=origin.x;point.y+=origin.y
                    units[UnitID(source:index,ordinal:ordinal)]=DrawUnit(run:run,range:range,origin:origin,point:point,row:r,
                        fx:effects[InkID(run:ObjectIdentifier(run),index:j)])
                }
            }
        }
        return units
    }
    @MainActor private final class Morph {
        struct Item {let glyph:DrawUnit,peer:DrawUnit?,mode:Int}
        let compact:Shape,aligned:Shape
        var batches:[[Item]],progress:CGFloat,target:CGFloat,velocity:CGFloat=0,stamp:CFTimeInterval
        init(compact:Shape,aligned:Shape,show:Bool) {
            self.compact=compact;self.aligned=aligned;progress=show ? 0:1;target=show ? 1:0;stamp=CACurrentMediaTime()
            let a=BellLyricTextView.mappedUnits(compact),b=BellLyricTextView.mappedUnits(aligned)
            var groups=Array(repeating:[Item](),count:compact.rows.count+aligned.rows.count)
            for id in Set(a.keys).union(b.keys).sorted(by:{($0.source,$0.ordinal)<($1.source,$1.ordinal)}) {
                if let x=a[id],let y=b[id],x.row==y.row {
                    groups[compact.rows.count+y.row].append(.init(glyph:y,peer:x,mode:0))
                } else {
                    if let x=a[id] {groups[x.row].append(.init(glyph:x,peer:nil,mode:1))}
                    if let y=b[id] {groups[compact.rows.count+y.row].append(.init(glyph:y,peer:nil,mode:2))}
                }
            }
            batches=groups
        }
        var height:CGFloat {compact.height+(aligned.height-compact.height)*progress}
        func advance(_ now:CFTimeInterval)->Bool {
            let dt=CGFloat(min(0.1,max(0,now-stamp)));stamp=now
            let w=sqrt(CGFloat(180)),x=progress-target,c=velocity+w*x,k=exp(-w*dt)
            progress=target+(x+c*dt)*k;velocity=(velocity-w*c*dt)*k
            if abs(progress-target)<0.001 && abs(velocity)<0.01 {progress=target;velocity=0;return false}
            return true
        }
    }
    private var morph:Morph?
    private weak var reflowHost:BellLyricViewport.Host?
    private func markReflow(_ working:Bool) {
        if working && reflowHost==nil {
            var node:UIResponder?=self
            while let value=node {
                if let host=value as? BellLyricViewport.Host {reflowHost=host;break}
                node=value.next
            }
        }
        reflowHost?.captionReflow(self,working:working)
        if !working {reflowHost=nil}
    }
    private lazy var timedInk: UIView = {
        let view = UIView(frame: bounds)
        view.isOpaque = false; view.isUserInteractionEnabled = false
        view.accessibilityElementsHidden = true
        self.insertSubview(view, at: 0)
        return view
    }()
    private var baseInk: BaseInkLayer?
    private var baseShapeID: UUID?
    private var baseScale: CGFloat = 0
    private var baseDrawAll = false
    private struct GraphKey: Equatable {
        let first: UUID; let second: UUID?; let width: CGFloat; let scale: CGFloat
    }
    private var failedShape: GraphKey?
    private var failedMorph: GraphKey?

    // Exactly one body hierarchy is visible: normal timed/still ink or the
    // source/destination morph graph. Each leaf retains one native run range.
    private func publishInkOwner() {
        CATransaction.begin(); CATransaction.setDisableActions(true)
        defer { CATransaction.commit() }
        guard window != nil, bounds.width > 1, bounds.width.isFinite else { return }
        _ = timedInk
        let scale = max(1, traitCollection.displayScale)
        if let morph {
            if retainedMorph?.matches(morph, scale: scale) != true {
                retainedMorph?.root.removeFromSuperlayer(); retainedMorph = nil
                let key = GraphKey(first: morph.compact.id, second: morph.aligned.id, width: floor(bounds.width), scale: scale)
                if failedMorph != key {
                    if let graph = RetainedMorphInk(morph: morph, width: bounds.width, scale: scale) {
                        timedInk.layer.addSublayer(graph.root); retainedMorph = graph; failedMorph = nil
                    } else { failedMorph = key }
                }
            }
            if let graph = retainedMorph {
                graph.paint(morph: morph, bounds: bounds, karaoke: karaoke, position: position)
                baseInk?.isHidden = true; retainedInk?.root.isHidden = true
                graph.root.isHidden = false
                return
            }
        } else {
            retainedMorph?.root.removeFromSuperlayer(); retainedMorph = nil
        }
        guard let layout = shape(width: bounds.width) else { return }
        if layout.paintInputs.isEmpty {
            retainedInk?.root.removeFromSuperlayer(); retainedInk = nil
        } else if retainedInk?.shapeID != layout.id || retainedInk?.scale != scale {
            retainedInk?.root.removeFromSuperlayer(); retainedInk = nil
            let key = GraphKey(first: layout.id, second: nil, width: floor(bounds.width), scale: scale)
            if failedShape != key {
                if let graph = RetainedInk(shape: layout, width: bounds.width, scale: scale) {
                    timedInk.layer.addSublayer(graph.root); retainedInk = graph; failedShape = nil
                } else { failedShape = key }
            }
        }
        // The valid retained graph owns both timed and still ranges under
        // the same visual-row opacity and sweep. Only a fallback draws all.
        if retainedInk == nil {
            if baseShapeID != layout.id || baseScale != scale || !baseDrawAll {
                baseInk?.removeFromSuperlayer()
                let base = BaseInkLayer(shape: layout, width: floor(bounds.width), scale: scale, drawAll: true)
                layer.insertSublayer(base, at: 0)
                baseInk = base; baseShapeID = layout.id; baseScale = scale; baseDrawAll = true
                base.setNeedsDisplay(); base.displayIfNeeded()
            }
            let baseFrame = CGRect(x: 0, y: bounds.height-layout.height, width: floor(bounds.width), height: layout.height)
            if let baseInk {
                if baseInk.frame != baseFrame { baseInk.frame = baseFrame }
                if baseInk.isHidden { baseInk.isHidden = false }
                paintFallback()
            }
        } else {
            baseInk?.removeFromSuperlayer(); baseInk = nil; baseShapeID = nil
        }
        if let graph = retainedInk {
            graph.layout(width: bounds.width, hostHeight: bounds.height)
            graph.paint(karaoke: karaoke, position: position, reduced: reduced)
            if graph.root.isHidden { graph.root.isHidden = false }
        }
    }
    private func paintFallback() {
        guard let baseInk else { return }
        let start = line?.words.compactMap(\.start).min() ?? line?.start
        let unlit = start.map { start in position.map { $0 < start } ?? true } ?? false
        let opacity: Float = unlit ? 0.2 : 1
        if baseInk.opacity != opacity { baseInk.opacity = opacity }
    }
    private var line: Lyrics.Line?
    private var typography = BellLyricTypography([:])
    private var karaoke = true
    private var reading = false
    private var position: TimeInterval?
    private var isLyricLineFocused = false
    private var reduced = false
    private var enhancedPaint = false
    private var allowProfileEffects = true
    private var captionID:UUID?
    private var captionMasks:[(row:Int,layer:CALayer,fade:CAGradientLayer)]=[]
    private var captionBands:[BellLyricFXSurface.Band]=[]
    private var captionCenters:[Int:CGFloat]=[:]
    private var anchor:PlaybackSnapshot?
    private func shouldAnimate(_ time: TimeInterval?) -> Bool {
        guard window != nil, anchor?.isVisualClockAdvancing == true,
              enhancedPaint, karaoke, !reduced, let time, let line, !line.words.isEmpty else { return false }
        return line.start.map { time + 0.32 >= $0 } == true &&
            line.end.map { time < $0 + 1.1 } != false
    }
    func bind(_ clock:PlaybackSnapshot?) {
        anchor=clock
        if shouldAnimate(clock?.displayClockPosition) || morph != nil {
            BellLyricFrameClock.shared.add(self)
        } else {
            BellLyricFrameClock.shared.remove(self)
        }
    }
    func advanceLyricFrame(_ now:CFTimeInterval)->Bool {
        guard window?.windowScene?.activationState == .foregroundActive else{return false}
        var animated=false, changed=false
        let wasMorph = morph != nil
        if let m=morph {
            animated=m.advance(now); changed=true
            if !animated {morph=nil;retainedMorph?.root.removeFromSuperlayer();retainedMorph=nil;markReflow(false)}
            invalidateIntrinsicContentSize();superview?.setNeedsLayout()
        }
        let time=anchor?.displayClockPosition
        if let time, time != position {
            position=time; changed=true
        }
        if changed {
            if wasMorph {
                updateCaptionMasks();publishInkOwner()
            } else {
                // Normal playback mutates only retained paint. Geometry and
                // raster ownership are committed by apply/layoutSubviews.
                CATransaction.begin();CATransaction.setDisableActions(true)
                retainedInk?.paint(karaoke:karaoke,position:position,reduced:reduced)
                paintFallback()
                paintExistingCaptions()
                CATransaction.commit()
            }
        }
        return animated || (changed && shouldAnimate(time))
    }
    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil {
            bind(anchor); updateCaptionMasks();publishInkOwner()
        } else {
            morph=nil;markReflow(false);BellLyricFrameClock.shared.remove(self)
            retainedMorph?.root.removeFromSuperlayer();retainedMorph=nil
            // The viewport's bounded row cache retains current-line ink.
            // Detach stops animation, not the already rasterized backing.
        }
    }
    // Most reflows alternate the compact and pronunciation variants. Both
    // native shaped layouts stay resident for this sentence, never a previous
    // lyric line. Glyph metrics and frame identity survive those toggles.
    private var cachedShapes: [(ShapeKey, Shape)] = []
    private var retainedInk: RetainedInk?
    private var retainedMorph: RetainedMorphInk?

    // Equivalent to the original CGContext gradient with both extension
    // options, even when the sweep lies entirely beyond an edge. Core
    // Animation receives only legal unit-coordinate stops; outside portions
    // fold into the actual endpoint alpha rather than changing the feather.
    // The sweep remains in the original row coordinate system. Extend the
    // mask's backing to the real transformed ink and its shadow instead of
    // clipping at text-layout bounds. Accompanist reserves 32 raster pixels;
    // this is backing allocation only, not a change to any animation curve.
    private static func inkEnvelope(_ layer: CALayer, position: CGPoint, scale: CGFloat, glowRadius: CGFloat, displayScale: CGFloat) -> CGRect {
        let size = layer.bounds.size
        let rect = CGRect(x: position.x - layer.anchorPoint.x * size.width * scale,
                          y: position.y - layer.anchorPoint.y * size.height * scale,
                          width: size.width * scale, height: size.height * scale)
        let outset = glowRadius > 0 ? 32/max(1,displayScale)*scale : 0
        return rect.insetBy(dx: -outset, dy: -outset)
    }

    private static func configureSweep(_ mask: CAGradientLayer, center: CGFloat,
                                       feather: CGFloat, rtl: Bool, width: CGFloat) {
        guard width > 0, width.isFinite, feather > 0, feather.isFinite, center.isFinite else { return }
        let half = feather * (rtl ? -1 : 1) * 0.5
        let start = center-half, end = center+half
        let low = min(start,end), high = max(start,end)
        if low >= 0, high <= width {
            mask.startPoint = CGPoint(x: start/width, y: 0.5)
            mask.endPoint = CGPoint(x: end/width, y: 0.5)
            mask.locations = nil
            mask.colors = [UIColor.white.cgColor, UIColor.white.withAlphaComponent(0.2).cgColor]
            return
        }
        var positions: [CGFloat] = [0]
        if low > 0, low < width { positions.append(low) }
        if high > 0, high < width { positions.append(high) }
        positions.append(width)
        mask.startPoint = CGPoint(x: 0, y: 0.5); mask.endPoint = CGPoint(x: 1, y: 0.5)
        mask.locations = positions.map { NSNumber(value: Double($0/width)) }
        mask.colors = positions.map { x in
            let p = min(1,max(0,(x-start)/(end-start)))
            return UIColor.white.withAlphaComponent(1-0.8*p).cgColor
        }
    }

    /// The layer owns one already-shaped range, never a duplicate whole sentence.
    /// Rasterization is on demand once per actual geometry and display scale.
    /// Animated properties move the retained backing, not the CoreText shaper.
    private final class BaseInkLayer: CALayer {
        let shaped: Shape
        let drawAll: Bool
        let row: Int?
        init(shape: Shape, width: CGFloat, scale: CGFloat, drawAll: Bool, row: Int? = nil) {
            shaped = shape; self.drawAll = drawAll; self.row = row
            super.init()
            contentsScale = scale; isOpaque = false
            drawsAsynchronously = false; needsDisplayOnBoundsChange = true
            frame = CGRect(x: 0, y: 0, width: width, height: shape.height)
        }
        override init(layer: Any) {
            guard let source = layer as? BaseInkLayer else { fatalError("BaseInkLayer copy type") }
            shaped = source.shaped; drawAll = source.drawAll; row = source.row; super.init(layer: layer)
        }
        required init?(coder: NSCoder) { fatalError("Programmatic base ink") }
        override func action(forKey event: String) -> (any CAAction)? { nil }
        override func draw(in ctx: CGContext) {
            ctx.saveGState(); defer { ctx.restoreGState() }
            ctx.translateBy(x: 0, y: bounds.height); ctx.scaleBy(x: 1, y: -1)
            ctx.textMatrix = .identity; ctx.setFillColor(UIColor.white.cgColor)
            if drawAll {
                for (line,origin) in zip(shaped.lines,shaped.origins) {
                    ctx.textPosition=origin;CTLineDraw(line,ctx)
                }
                return
            }
            for part in shaped.still where row == nil || part.row == row {
                ctx.saveGState();ctx.textMatrix = .identity;ctx.textPosition = part.origin
                CTRunDraw(part.run,ctx,part.range);ctx.restoreGState()
            }
        }
    }
    private final class CoverageLayer: CALayer {
        let run: CTRun
        let glyphs: CFRange
        let textPosition: CGPoint
        init(run: CTRun, glyphs: CFRange, textPosition: CGPoint, scale: CGFloat) {
            self.run = run; self.glyphs = glyphs; self.textPosition = textPosition
            super.init()
            contentsScale = scale
            shadowOffset = .zero; shadowColor = UIColor.white.cgColor
            isOpaque = false; drawsAsynchronously = false
            needsDisplayOnBoundsChange = true
        }
        override init(layer: Any) {
            guard let source = layer as? CoverageLayer else { fatalError("CoverageLayer copy type") }
            run = source.run; glyphs = source.glyphs; textPosition = source.textPosition
            super.init(layer: layer)
        }
        required init?(coder: NSCoder) { fatalError("Programmatic lyric coverage") }
        override func action(forKey event: String) -> (any CAAction)? { nil }
        override func draw(in ctx: CGContext) {
            ctx.saveGState(); defer { ctx.restoreGState() }
            ctx.translateBy(x: 0, y: bounds.height); ctx.scaleBy(x: 1, y: -1)
            ctx.textMatrix = .identity; ctx.textPosition = textPosition
            ctx.setFillColor(UIColor.white.cgColor)
            CTRunDraw(run, ctx, glyphs)
        }
    }
    @MainActor private final class RetainedInk {
        struct Item {
            let coverage: CoverageLayer
            let anchor: CGPoint
            let ink: BellLyricFXSurface.Ink
        }
        struct Row {
            let layer: CALayer
            let mask: CAGradientLayer
            let band: BellLyricFXSurface.Band
        }
        let shapeID: UUID
        let scale: CGFloat
        let root = CALayer()
        let height: CGFloat
        var rows: [Row] = []
        var items: [Item] = []
        private let firstChange: TimeInterval
        private let lastChange: TimeInterval
        private struct PaintKey: Equatable {
            let karaoke: Bool; let position: TimeInterval?; let reduced: Bool
        }
        private var lastPaint: PaintKey?
        private var lastLayout: CGRect?
        private var maskExtents: [CGRect] = []
        private var samples: [BellLyricFXSurface.Sample?] = []
        private var sweepCenters: [CGFloat?] = []
        private struct WordIdentity: Hashable { let row: Int; let word: Int }
        private struct SyllableIdentity: Hashable { let word: WordIdentity; let source: NSRange }
        private var wordLayers: [WordIdentity: CALayer] = [:]
        private var syllableLayers: [SyllableIdentity: CALayer] = [:]
        init?(shape: Shape, width: CGFloat, scale: CGFloat) {
            guard width.isFinite, width > 0, shape.height.isFinite, shape.height > 0,
                  scale.isFinite, scale > 0 else { return nil }
            shapeID = shape.id; self.scale = scale; height = shape.height
            firstChange = min(shape.paintInputs.map { min($0.liftStart, $0.effectStart) }.min() ?? 0,
                              shape.rows.compactMap(\.start).min() ?? 0)
            lastChange = max(shape.paintInputs.map { max($0.liftStart+$0.liftDuration, $0.effectStart+$0.effectDuration) }.max() ?? 0,
                             shape.rows.compactMap { $0.sweepEnd ?? $0.start }.max() ?? 0)
            root.bounds = CGRect(x: 0, y: 0, width: width, height: shape.height)
            root.masksToBounds = false
            for (index, band) in shape.rows.enumerated() {
                let row = CALayer(); row.frame = root.bounds; row.masksToBounds = false
                let mask = CAGradientLayer(); mask.frame = row.bounds
                mask.colors = [UIColor.white.cgColor, UIColor.white.withAlphaComponent(0.2).cgColor]
                root.addSublayer(row); rows.append(Row(layer: row, mask: mask, band: band))
                if shape.still.contains(where: { $0.row == index }) {
                    let still = BaseInkLayer(shape:shape,width:width,scale:scale,drawAll:false,row:index)
                    row.addSublayer(still); still.setNeedsDisplay(); still.displayIfNeeded()
                }
                maskExtents.append(.null); sweepCenters.append(nil)
            }
            // Keep real shaped run ranges. The timed partition already groups
            // contiguous glyphs by syllable/cluster and excludes them from the base.
            let wordCounts = Dictionary(grouping: shape.paintInputs) { WordIdentity(row: $0.row, word: $0.wordIndex) }.mapValues(\.count)
            let syllableCounts = Dictionary(grouping: shape.paintInputs) {
                SyllableIdentity(word: WordIdentity(row: $0.row, word: $0.wordIndex), source: $0.sourceRange)
            }.mapValues(\.count)
            for ink in shape.paintInputs {
                guard rows.indices.contains(ink.row) else { return nil }
                // CoreText reports no image bounds for some spacing glyphs; no
                // backing is needed. Nonfinite real geometry falls back intact.
                if ink.bounds.isNull { continue }
                let box: CGRect
                if !ink.bounds.isInfinite, ink.bounds.origin.x.isFinite, ink.bounds.origin.y.isFinite,
                   ink.bounds.width.isFinite, ink.bounds.height.isFinite {
                    if ink.bounds.width <= 0 || ink.bounds.height <= 0 { continue }
                    box = ink.bounds.offsetBy(dx: ink.origin.x, dy: ink.origin.y)
                } else {
                    // Native draw range still owns its ink. When image bounds
                    // are unavailable, retain a whole-line backing for this
                    // range rather than dropping it or redrawing every frame.
                    box = CGRect(x: 0, y: 0, width: width, height: height)
                }
                let minX = floor(box.minX * scale) / scale - 1 / scale
                let maxX = ceil(box.maxX * scale) / scale + 1 / scale
                let minY = floor(box.minY * scale) / scale - 1 / scale
                let maxY = ceil(box.maxY * scale) / scale + 1 / scale
                let frame = CGRect(x: minX, y: height - maxY, width: maxX - minX, height: maxY - minY)
                guard frame.width.isFinite, frame.height.isFinite,
                      frame.width > 0, frame.height > 0 else { return nil }
                let coverage = CoverageLayer(run: ink.run, glyphs: ink.glyphs,
                    textPosition: CGPoint(x: ink.origin.x - minX, y: ink.origin.y - minY), scale: scale)
                // Top-left view coordinates, with the exact Accompanist glyph/word pivot.
                let pivot = CGPoint(x: ink.pivot.x, y: height - ink.pivot.y)
                coverage.bounds = CGRect(origin: .zero, size: frame.size)
                coverage.anchorPoint = CGPoint(x: (pivot.x - frame.minX) / frame.width,
                                               y: (pivot.y - frame.minY) / frame.height)
                coverage.position = pivot
                // Structural word/syllable layers never draw by themselves.
                // A solitary native cluster attaches directly, avoiding a
                // duplicate layer when there is nothing to group.
                let wordKey = WordIdentity(row: ink.row, word: ink.wordIndex)
                let syllableKey = SyllableIdentity(word: wordKey, source: ink.sourceRange)
                var parent = rows[ink.row].layer
                if wordCounts[wordKey, default: 0] > 1 {
                    if let existing = wordLayers[wordKey] { parent = existing }
                    else {
                        let word = CALayer(); word.frame = parent.bounds
                        parent.addSublayer(word); wordLayers[wordKey] = word; parent = word
                    }
                }
                if syllableCounts[syllableKey, default: 0] > 1 {
                    if let existing = syllableLayers[syllableKey] { parent = existing }
                    else {
                        let syllable = CALayer(); syllable.frame = parent.bounds
                        parent.addSublayer(syllable); syllableLayers[syllableKey] = syllable; parent = syllable
                    }
                }
                parent.addSublayer(coverage)
                coverage.setNeedsDisplay()
                coverage.displayIfNeeded()
                items.append(.init(coverage: coverage, anchor: pivot, ink: ink)); samples.append(nil)
                let glow: CGFloat = ink.glows ? 10/max(1,scale) : 0
                let base = BellLyricTextView.inkEnvelope(coverage, position: pivot, scale: 1, glowRadius: glow, displayScale: scale)
                let scaled = BellLyricTextView.inkEnvelope(coverage, position: pivot, scale: 1 + ink.swell, glowRadius: glow, displayScale: scale)
                let envelope = base.union(scaled)
                maskExtents[ink.row] = maskExtents[ink.row].union(envelope).union(envelope.offsetBy(dx: 0, dy: ink.liftHeight))
            }
        }
        func layout(width: CGFloat, hostHeight: CGFloat) {
            let frame = CGRect(x: 0, y: hostHeight - height, width: width, height: height)
            guard lastLayout != frame else { return }
            lastLayout = frame; lastPaint = nil
            root.frame = frame
            for (index, row) in rows.enumerated() {
                row.layer.frame = root.bounds
                row.mask.frame = row.layer.bounds.union(maskExtents[index]); sweepCenters[index] = nil
            }
            for word in wordLayers.values { word.frame = root.bounds }
            for syllable in syllableLayers.values { syllable.frame = root.bounds }
        }
        func paint(karaoke: Bool, position rawPosition: TimeInterval?, reduced: Bool) {
            // Before the first and after the last change every transform and
            // sweep endpoint is constant. Retained viewport rows do no per-frame
            // layer mutation in those intervals. During animation use exact time.
            let position = rawPosition.map { min(lastChange, max(firstChange.nextDown, $0)) }
            let key = PaintKey(karaoke: karaoke, position: position, reduced: reduced)
            guard key != lastPaint else { return }
            let previous = lastPaint
            lastPaint = key
            for (index, item) in items.enumerated() {
                let old = samples[index]
                if old != nil, let previous, previous.karaoke == key.karaoke, previous.reduced == key.reduced,
                   let before = previous.position, let after = key.position {
                    let begin = min(item.ink.liftStart, item.ink.effectStart)
                    let end = max(item.ink.liftStart+item.ink.liftDuration, item.ink.effectStart+item.ink.effectDuration)
                    if max(before, after) <= begin || min(before, after) >= end { continue }
                }
                let sample = BellLyricFXSurface.sample(item.ink, karaoke: karaoke, position: position, reduced: reduced, displayScale: scale)
                if old?.lift != sample.lift {
                    item.coverage.position = CGPoint(x: item.anchor.x, y: item.anchor.y + sample.lift)
                }
                if old?.scale != sample.scale {
                    item.coverage.setAffineTransform(CGAffineTransform(scaleX:sample.scale,y:sample.scale))
                }
                if old?.glowRadius != sample.glowRadius { item.coverage.shadowRadius = sample.glowRadius }
                if old?.glowOpacity != sample.glowOpacity { item.coverage.shadowOpacity = sample.glowOpacity }
                samples[index] = sample
            }
            for (index, row) in rows.enumerated() {
                let phase = row.band.phase(position, animated: karaoke)
                let alpha: Float = phase == .unlit ? 0.2 : 1
                if row.layer.opacity != alpha { row.layer.opacity = alpha }
                guard phase == .sweeping, let position, row.layer.bounds.width > 0 else {
                    if row.layer.mask != nil { row.layer.mask = nil }
                    sweepCenters[index] = nil
                    continue
                }
                let center = row.band.center(position)
                if sweepCenters[index] != center {
                    BellLyricTextView.configureSweep(row.mask, center: center - row.mask.frame.minX,
                        feather: row.band.feather, rtl: row.band.rtl, width: row.mask.frame.width)
                    sweepCenters[index] = center
                }
                if row.layer.mask !== row.mask { row.layer.mask = row.mask }
            }
        }
    }

    @MainActor private final class RetainedMorphInk {
        struct Item {
            let descriptor: Morph.Item
            let coverage: CoverageLayer
            let pivot: CGPoint // original CoreText (bottom-left) coordinates
        }
        struct Row {
            let index: Int
            let layer: CALayer
            let mask: CAGradientLayer
            let items: [Item]
        }
        let root = CALayer()
        private let compactID: UUID, alignedID: UUID, displayScale: CGFloat
        private var rows: [Row] = []
        init?(morph: Morph, width: CGFloat, scale: CGFloat) {
            compactID = morph.compact.id; alignedID = morph.aligned.id; displayScale = scale
            guard width > 0, width.isFinite, scale > 0, scale.isFinite else { return nil }
            let metrics = CGContext(data: nil, width: 1, height: 1, bitsPerComponent: 8,
                bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            for (batch, list) in morph.batches.enumerated() where !list.isEmpty {
                let row = CALayer(), mask = CAGradientLayer()
                mask.colors = [UIColor.white.cgColor, UIColor.white.withAlphaComponent(0.2).cgColor]
                root.addSublayer(row)
                var items: [Item] = []
                for desc in list {
                    let u = desc.glyph
                    metrics?.textMatrix = .identity; metrics?.textPosition = .zero
                    let ink = CTRunGetImageBounds(u.run, metrics, u.range)
                    if ink.isNull { continue }
                    let box: CGRect
                    if !ink.isInfinite, ink.origin.x.isFinite, ink.origin.y.isFinite,
                       ink.width.isFinite, ink.height.isFinite {
                        if ink.width <= 0 || ink.height <= 0 { continue }
                        box = ink.offsetBy(dx: u.origin.x, dy: u.origin.y)
                    } else {
                        let height = batch < morph.compact.rows.count ? morph.compact.height : morph.aligned.height
                        box = CGRect(x: 0, y: 0, width: width, height: height)
                    }
                    let left = floor(box.minX * scale)/scale - 1/scale
                    let right = ceil(box.maxX * scale)/scale + 1/scale
                    let bottom = floor(box.minY * scale)/scale - 1/scale
                    let top = ceil(box.maxY * scale)/scale + 1/scale
                    let size = CGSize(width: right-left, height: top-bottom)
                    guard size.width > 0, size.height > 0, size.width.isFinite, size.height.isFinite else { continue }
                    let coverage = CoverageLayer(run: u.run, glyphs: u.range,
                        textPosition: CGPoint(x: u.origin.x-left, y: u.origin.y-bottom), scale: scale)
                    let pivot = u.fx?.pivot ?? u.point
                    coverage.bounds = CGRect(origin: .zero, size: size)
                    coverage.anchorPoint = CGPoint(x: (pivot.x-left)/size.width, y: (top-pivot.y)/size.height)
                    row.addSublayer(coverage); coverage.setNeedsDisplay(); coverage.displayIfNeeded()
                    items.append(.init(descriptor: desc, coverage: coverage, pivot: pivot))
                }
                rows.append(Row(index: batch, layer: row, mask: mask, items: items))
            }
        }
        func matches(_ morph: Morph, scale: CGFloat) -> Bool {
            compactID == morph.compact.id && alignedID == morph.aligned.id && displayScale == scale
        }
        func paint(morph: Morph, bounds: CGRect, karaoke: Bool, position: TimeInterval?) {
            let progress = max(0, min(1, morph.progress))
            root.frame = bounds
            for batch in rows {
                let compact = batch.index < morph.compact.rows.count
                let shape = compact ? morph.compact : morph.aligned
                let rowIndex = compact ? batch.index : batch.index-morph.compact.rows.count
                let row = batch.layer; row.frame = root.bounds
                var maskFrame = row.bounds
                for item in batch.items {
                    let desc = item.descriptor, u = desc.glyph
                    var dx: CGFloat = 0, dy = morph.height-shape.height
                    if let peer = desc.peer {
                        dx = (peer.point.x-u.point.x)*(1-progress)
                        dy += ((morph.compact.height-peer.point.y)-(morph.aligned.height-u.point.y))*(progress-1)
                    }
                    let sample = u.fx.map { BellLyricFXSurface.sample($0, karaoke: karaoke, position: position, reduced: false, displayScale: displayScale) }
                        ?? BellLyricFXSurface.Sample(lift: 0, scale: 1, glowRadius: 0, glowOpacity: 0)
                    item.coverage.position = CGPoint(x: item.pivot.x+dx,
                        y: bounds.height-item.pivot.y-dy+sample.lift)
                    BellLyricFXSurface.apply(sample, to: item.coverage)
                    maskFrame = maskFrame.union(BellLyricTextView.inkEnvelope(item.coverage,
                        position: item.coverage.position, scale: sample.scale, glowRadius: sample.glowRadius, displayScale: displayScale))
                    item.coverage.opacity = Float(desc.mode == 1 ? 1-progress : desc.mode == 2 ? progress : 1)
                }
                guard shape.rows.indices.contains(rowIndex) else { row.mask = nil; continue }
                let band = shape.rows[rowIndex]
                let phase = band.phase(position, animated: karaoke)
                row.opacity = phase == .unlit ? 0.2 : 1
                guard phase == .sweeping, let position,row.bounds.width > 0 else { row.mask = nil; continue }
                var center = band.center(position)
                if !compact && rowIndex < morph.compact.rows.count {
                    center = morph.compact.rows[rowIndex].center(position)*(1-progress)+center*progress
                }
                batch.mask.frame = maskFrame
                BellLyricTextView.configureSweep(batch.mask, center: center - maskFrame.minX,
                    feather: band.feather, rtl: band.rtl, width: maskFrame.width)
                if row.mask !== batch.mask { row.mask = batch.mask }
            }
        }
    }
    private func discardRetainedInk() {
        retainedInk?.root.removeFromSuperlayer(); retainedInk = nil
        retainedMorph?.root.removeFromSuperlayer(); retainedMorph = nil
        baseInk?.removeFromSuperlayer(); baseInk = nil; baseShapeID = nil
        failedShape = nil; failedMorph = nil
    }


    func apply(line: Lyrics.Line, typography: BellLyricTypography, karaoke: Bool, reading: Bool, position: TimeInterval?, focused: Bool, reduced: Bool, enhancedPaint: Bool, allowProfileEffects: Bool) {
        let changedSentence = self.line != line || self.typography != typography
        let changedLayout = changedSentence || self.reading != reading || self.allowProfileEffects != allowProfileEffects
        let changedPaint = self.karaoke != karaoke || self.enhancedPaint != enhancedPaint || self.position != position || self.isLyricLineFocused != focused || self.reduced != reduced
        let readingSwitch=self.line==line && self.typography==typography && self.reading != reading && !reduced && window != nil
        let oldShape=readingSwitch ? shape(width:bounds.width):nil
        self.line = line
        self.typography = typography
        self.karaoke = karaoke
        self.reading = reading
        self.position = position
        self.isLyricLineFocused = focused
        self.reduced = reduced
        self.enhancedPaint = enhancedPaint
        self.allowProfileEffects = allowProfileEffects
        if changedLayout {
            accessibilityLabel = line.text
            if changedSentence {cachedShapes.removeAll(keepingCapacity: true)}
            discardRetainedInk()
            invalidateIntrinsicContentSize()
        }
        if readingSwitch,let oldShape,let next=shape(width:bounds.width),!line.words.isEmpty,
           !oldShape.captions.isEmpty || !next.captions.isEmpty {
            if let m=morph {m.target=reading ? 1:0;m.stamp=CACurrentMediaTime()}
            else {morph=Morph(compact:reading ? oldShape:next,aligned:reading ? next:oldShape,show:reading)}
            markReflow(true);BellLyricFrameClock.shared.add(self)
        } else if changedLayout {morph=nil;markReflow(false)}
        updateCaptionMasks()
        if changedLayout || changedPaint {publishInkOwner()}
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory ||
            previousTraitCollection?.displayScale != traitCollection.displayScale {
            cachedShapes.removeAll(keepingCapacity: true)
            discardRetainedInk()
            invalidateIntrinsicContentSize()
        }
        updateCaptionMasks();publishInkOwner()
    }

    func heightThatFits(_ width: CGFloat) -> CGFloat { morph?.height ?? shape(width:width)?.height ?? 0 }
    override var intrinsicContentSize:CGSize {CGSize(width:UIView.noIntrinsicMetric,height:heightThatFits(bounds.width))}

    override func layoutSubviews() {
        super.layoutSubviews()
        timedInk.frame=bounds
        updateCaptionMasks();publishInkOwner()
    }

    private func updateCaptionMasks(){
        guard window != nil,reading || morph != nil,let shape=morph?.aligned ?? shape(width:bounds.width),
              !shape.captions.isEmpty else {
            if captionID != nil {captionMasks.forEach{$0.layer.removeFromSuperlayer()};captionMasks.removeAll();captionID=nil;captionBands.removeAll();captionCenters.removeAll()}
            return
        }
        CATransaction.begin();CATransaction.setDisableActions(true);defer {CATransaction.commit()}
        if captionID != shape.id {
            captionMasks.forEach{$0.layer.removeFromSuperlayer()};captionMasks.removeAll();captionID=shape.id
            captionBands=shape.rows;captionCenters.removeAll()
            for caption in shape.captions {
                var asc:CGFloat=0,desc:CGFloat=0,leading:CGFloat=0
                let w=CGFloat(CTLineGetTypographicBounds(caption.text,&asc,&desc,&leading))
                let box=CGRect(x:caption.origin.x-1,y:shape.height-caption.origin.y-asc-1,
                               width:ceil(w)+2,height:ceil(asc+desc)+2)
                guard box.width>1,box.height>1,box.width.isFinite,box.height.isFinite else{continue}
                let fmt=UIGraphicsImageRendererFormat();fmt.opaque=false;fmt.scale=traitCollection.displayScale
                let image=UIGraphicsImageRenderer(size:box.size,format:fmt).image { render in
                    let gc=render.cgContext;gc.translateBy(x:1,y:asc+1);gc.scaleBy(x:1,y:-1)
                    gc.textMatrix = .identity;gc.textPosition = .zero;CTLineDraw(caption.text,gc)
                }
                let l=CALayer();l.frame=box;l.contents=image.cgImage;l.contentsScale=fmt.scale;l.zPosition=2
                let mask=CAGradientLayer();mask.frame=l.bounds
                mask.colors=[UIColor.white.cgColor,UIColor.white.withAlphaComponent(0.2).cgColor]
                l.mask=mask;layer.addSublayer(l);captionMasks.append((caption.row,l,mask))
            }
        }
        paintExistingCaptions()
    }

    private func paintExistingCaptions() {
        let p=min(1,max(0,morph?.progress ?? 1)),scale=0.8+0.2*p
        let transform=CGAffineTransform(scaleX:scale,y:scale)
        let opacity=Float(min(1,p/0.65))
        var nextCenters = captionCenters
        for (row,l,mask) in captionMasks {
            let geometryChanged=l.affineTransform() != transform
            if geometryChanged {l.setAffineTransform(transform)}
            let band = captionBands.indices.contains(row) ? captionBands[row] : nil
            let phase = band?.phase(position,animated:karaoke) ?? .lit
            let alpha: Float = phase == .unlit ? opacity*0.2 : opacity
            if l.opacity != alpha {l.opacity=alpha}
            guard phase == .sweeping,let position,let band else {
                if l.mask != nil {l.mask=nil}
                nextCenters.removeValue(forKey:row)
                continue
            }
            let center=band.center(position)
            if geometryChanged || captionCenters[row] != center || l.mask !== mask {
                Self.configureSweep(mask, center: center-l.frame.minX, feather: band.feather,
                                    rtl: band.rtl, width: l.bounds.width)
            }
            nextCenters[row]=center
            if l.mask !== mask {l.mask=mask}
        }
        captionCenters=nextCenters
    }
    private func shape(width: CGFloat) -> Shape? {
        guard let line, width.isFinite, width > 1 else { return nil }
        let renderingWidth = floor(width)
        let key = ShapeKey(line: line, reading: reading, allowProfileEffects:allowProfileEffects, typography: typography, width: renderingWidth,
                           textSize: traitCollection.preferredContentSizeCategory, displayScale: traitCollection.displayScale)
        if let entry = cachedShapes.first(where: { $0.0 == key }) { return entry.1 }

        let style: UIFont.TextStyle = line.isBackground ? .headline : .title2
        let points = line.isBackground ? max(12, (typography.contentSize * (22 / 34.0)).rounded()) : typography.contentSize
        let baseFont = UIFont.systemFont(ofSize: points, weight: typography.contentUIWeight)
        let font = UIFontMetrics(forTextStyle: style).scaledFont(for: baseFont, compatibleWith: traitCollection)
        let paragraph = NSMutableParagraphStyle()
        paragraph.alignment = line.alignRight ? .right : .natural
        paragraph.baseWritingDirection = .natural
        paragraph.lineBreakMode = .byWordWrapping
        // Apple TextKit path leaves ordinary wrapped-line spacing at its native default.
        paragraph.lineBreakStrategy = .init(rawValue: 3)
        paragraph.lineSpacing = 0

        let text = line.text as NSString
        let timed = Self.wordSpans(line, text: text)
        // Each source word owns one phonetic caption. Caption ink is never attached
        // to the main CTRuns, and supplied separators are preserved verbatim.
        let captionFont=UIFont.systemFont(ofSize:font.pointSize*min(1.1,max(0.25,typography.pronunciationSize/max(1,points))),weight:typography.pronunciationUIWeight)
        var profiles=Self.resolveProfiles(text:text,spans:timed)
        let sourceGroups=Self.sourceGroups(text:text,spans:timed,profiles:&profiles,language:line.language,rightAligned:line.alignRight)
        var groupRanges=[Int:NSRange](),captionsByGroup=[Int:String](),captionLines=[Int:[CTLine]](),captionWidths=[Int:CGFloat]()
        for i in sourceGroups.indices {
            let g=sourceGroups[i]
            if var v=groupRanges[g] {v.length+=1;groupRanges[g]=v} else {groupRanges[g]=NSRange(location:i,length:1)}
        }
        if reading {
            for span in timed {
                guard let caption=span.annotation,!caption.isEmpty else{continue}
                captionsByGroup[sourceGroups[span.textRange.location],default:""]+=caption
            }
        }
        var maxCaptionLines=0
        for (group,caption) in captionsByGroup {
            let attr=NSAttributedString(string:caption,attributes:[.font:captionFont,.foregroundColor:UIColor.white])
            let setter=CTTypesetterCreateWithAttributedString(attr)
            var offset=0,lines=[CTLine](),width:CGFloat=0
            if let balanced=Self.balancedLines(attr, typesetter:setter, width:renderingWidth, language:line.language) {
                lines=balanced
                width=lines.map { ceil(CGFloat(CTLineGetTypographicBounds($0,nil,nil,nil))) }.max() ?? 0
            } else {
                while offset<attr.length {
                    let count=CTTypesetterSuggestLineBreak(setter,offset,Double(renderingWidth))
                    let n=count>0 ? count:(caption as NSString).rangeOfComposedCharacterSequence(at:offset).length
                    let rawLine=CTTypesetterCreateLine(setter,CFRange(location:offset,length:n))
                    let line=Self.trimmedVisualLine(rawLine,typesetter:setter,text:caption as NSString)
                    lines.append(line);width=max(width,ceil(CGFloat(CTLineGetTypographicBounds(line,nil,nil,nil))));offset+=n
                }
            }
            captionLines[group]=lines;captionWidths[group]=min(renderingWidth,width);maxCaptionLines=max(maxCaptionLines,lines.count)
        }
        let captionSpace:CGFloat=maxCaptionLines>0 ? ceil(captionFont.lineHeight)*CGFloat(maxCaptionLines)+4:0
        paragraph.lineSpacing += captionSpace
        let fromContext=NSAttributedString.Key(rawValue:kCTForegroundColorFromContextAttributeName as String)
        let storage=NSMutableAttributedString(string:line.text,attributes:[.font:font,.paragraphStyle:paragraph,fromContext:NSNumber(value:true)])
        if let language=line.language,!language.isEmpty {
            storage.addAttribute(NSAttributedString.Key(rawValue:kCTLanguageAttributeName as String),value:language,range:NSRange(location:0,length:storage.length))
        }
        var textWidths=[Int:CGFloat]()
        for group in captionWidths.keys {
            guard let range=groupRanges[group] else{continue}
            let main=CTLineCreateWithAttributedString(storage.attributedSubstring(from:range))
            textWidths[group]=ceil(CGFloat(CTLineGetTypographicBounds(main,nil,nil,nil)))
        }
        let wordSpace=(" " as NSString).size(withAttributes:[.font:captionFont]).width
        for (group,captionWidth) in captionWidths {
            guard let range=groupRanges[group],range.length>0,let textWidth=textWidths[group] else{continue}
            let slack=max(0,textWidth-captionWidth)
            var gap=max(0,captionWidth-textWidth)
            if let next=captionWidths[group+1],let nextText=textWidths[group+1],gap>0 || next>nextText {
                gap+=max(0,wordSpace-slack)
            }
            if gap>0 {
                let last=text.rangeOfComposedCharacterSequence(at:NSMaxRange(range)-1)
                storage.addAttribute(.kern,value:NSNumber(value:Double(gap)),range:last)
            }
        }
        let typesetter = CTFramesetterCreateWithAttributedString(storage as CFAttributedString)
        let all = CFRange(location: 0, length: storage.length)
        let size = CTFramesetterSuggestFrameSizeWithConstraints(typesetter, all, nil,
            CGSize(width: renderingWidth, height: .greatestFiniteMagnitude), nil)
        var height = max(ceil(size.height) + 2, ceil(font.lineHeight)) + captionSpace
        func frameAtCurrentHeight() -> CTFrame {
            let rect = CGRect(x: 0, y: captionSpace, width: renderingWidth, height: height-captionSpace)
            return CTFramesetterCreateFrame(typesetter, all, CGPath(rect: rect, transform: nil), nil)
        }
        var frame = frameAtCurrentHeight()
        // Check the suggested height for unusual glyph metrics; keep
        // normal wrapping instead of substituting a one-line approximation.
        for _ in 0..<4 where CTFrameGetVisibleStringRange(frame).length < storage.length {
            height += ceil(font.lineHeight)
            frame = frameAtCurrentHeight()
        }
        var ctLines = CTFrameGetLines(frame) as? [CTLine] ?? []
        let feather=max(0.001,("M" as NSString).size(withAttributes:[.font:font]).width)
        var origins=[CGPoint](repeating:.zero,count:ctLines.count)
        if !origins.isEmpty { origins.withUnsafeMutableBufferPointer {CTFrameGetLineOrigins(frame,CFRange(location:0,length:0),$0.baseAddress!)} }
        let originalRanges=ctLines.map {CTLineGetStringRange($0)}
        let setter=CTFramesetterGetTypesetter(typesetter)
        let proposed=Self.balancedLines(storage,typesetter:setter,width:renderingWidth,language:line.language)
            ?? ctLines.map {Self.trimmedVisualLine($0,typesetter:setter,text:text)}
        let proposedRanges=proposed.map {CTLineGetStringRange($0)}
        let same=originalRanges.count==proposedRanges.count && zip(originalRanges,proposedRanges).allSatisfy {
            $0.0.location==$0.1.location && $0.0.length==$0.1.length
        }
        if !proposed.isEmpty,!same {
            let layout=Self.placeBalancedLines(proposed,width:renderingWidth,font:font,
                captionSpace:captionSpace,rightAligned:line.alignRight,language:line.language)
            ctLines=proposed;origins=layout.origins;height=layout.height
        }
        let runs = Self.glyphIntervals(lines:ctLines,origins:origins,text:text,spans:timed)
        var rows:[BellLyricFXSurface.Band]=[],paint:[BellLyricFXSurface.Ink]=[],still:[Still]=[],captions:[Caption]=[]
        for (i,ctLine) in ctLines.enumerated() {
            let parts=runs.filter{$0.row==i}
            let firstRun=(CTLineGetGlyphRuns(ctLine) as? [CTRun])?.first
            let rtl=firstRun.map { CTRunGetStatus($0).contains(.rightToLeft) } ?? false
            var segments:[BellLyricFXSurface.Band.Stop]=[]
            for part in parts {
                let left=origins[i].x+CTLineGetOffsetForStringIndex(ctLine,part.textRange.location,nil)
                let right=origins[i].x+CTLineGetOffsetForStringIndex(ctLine,NSMaxRange(part.textRange),nil)
                segments.append(.init(start:part.interval.start,end:part.interval.end,left:min(left,right),right:max(left,right)))
            }
            let partRuns = Dictionary(grouping:parts){ObjectIdentifier($0.run)}
            for run in CTLineGetGlyphRuns(ctLine) as? [CTRun] ?? [] {
                let covered=Set((partRuns[ObjectIdentifier(run)] ?? []).flatMap {Array($0.glyphs.location..<($0.glyphs.location+$0.glyphs.length))})
                var start:Int?
                for k in 0...CTRunGetGlyphCount(run) {
                    let fixed=k<CTRunGetGlyphCount(run) && !covered.contains(k)
                    if fixed && start == nil { start=k }
                    if !fixed,let from=start {still.append(.init(run:run,range:.init(location:from,length:k-from),origin:origins[i],row:i));start=nil}
                }
            }
            let groupParts=Dictionary(grouping:parts){ sourceGroups[$0.textRange.location] }
            for group in groupParts.values {
                let sorted=group.sorted{$0.textRange.location<$1.textRange.location}
                guard !sorted.isEmpty else {continue}
                let start=sorted.map(\.interval.start).min() ?? 0,end=sorted.map(\.interval.end).max() ?? start
                // Accompanist profile.effects evaluates shaped timing entries,
                // not count of CoreText glyphs (ligatures retain all UTF-16 timings).
                let slots=Set(sorted.flatMap { $0.textRange.location..<NSMaxRange($0.textRange) })
                let kinds=Set(slots.compactMap { profiles.indices.contains($0) ? profiles[$0]:nil })
                let kind=kinds.count==1 ? (kinds.first ?? 10):10
                let cjk=kind==8, latin=kind==9
                let count=sorted.count, timingCount=Int64(slots.count),duration=max(0,end-start)
                let durationMs=max(0,Int64((end*1000).rounded())-Int64((start*1000).rounded()))
                let accompaniment=line.isBackground || !allowProfileEffects
                let scaled = !accompaniment && latin && timingCount>1 && durationMs>=1000 && durationMs/timingCount>200
                let glows = scaled || (!accompaniment && cjk && durationMs>=1000)
                let effectDuration=glows ? max(0.001,duration*0.8) : 0.7
                let union=sorted.reduce(CGRect.null){$0.union($1.ink.offsetBy(dx:$1.origin.x,dy:$1.origin.y))}
                for (j,part) in sorted.enumerated() {
                    let src=Self.intersectingSpans(part.source,timed).first
                    let liftStart = cjk ? part.interval.start : src?.start ?? part.interval.start
                    let effectStart=scaled ? start+(duration-effectDuration)*Double(j)/Double(max(1,count-1)) : start
                    paint.append(.init(run:part.run,glyphs:part.glyphs,bounds:part.ink,origin:part.origin,row:i,
                                       wordIndex:sourceGroups[part.textRange.location],sourceRange:part.source,
                                       liftStart:liftStart,liftDuration:max(1,cjk ? part.interval.end-part.interval.start:(src?.end ?? end)-(src?.start ?? start)),
                                       liftHeight:font.pointSize*0.05,effectStart:effectStart,effectDuration:effectDuration,
                                       glows:glows,swell:scaled ? CGFloat(min(1,max(0,duration-0.2*Double(count))))*0.1 : 0,
                                       pivot:CGPoint(x:union.isNull || !union.midX.isFinite ? 0 : union.midX,y:origins[i].y-font.descender.magnitude)))
                }
            }
            let starts = segments.map(\.start) + paint.filter { $0.row == i }.map(\.liftStart)
            rows.append(.init(stops:segments.sorted{$0.start < $1.start},rtl:rtl,feather:feather,
                start:starts.min() ?? line.start,sweepEnd:segments.map(\.end).max()))
            if reading {
                let ctRange=CTLineGetStringRange(ctLine),range=NSRange(location:ctRange.location,length:ctRange.length)
                for (group,lines) in captionLines {
                    guard let g=groupRanges[group] else{continue}
                    let visible=Self.drawableRange(text,CFRange(location:g.location,length:g.length))
                    guard visible.length>0,NSLocationInRange(visible.location,range) else{continue}
                    let a=CTLineGetOffsetForStringIndex(ctLine,visible.location,nil)
                    let b=CTLineGetOffsetForStringIndex(ctLine,min(visible.location+visible.length,NSMaxRange(range)),nil)
                    for (lineNumber,cap) in lines.enumerated() {
                        let capWidth=CGFloat(CTLineGetTypographicBounds(cap,nil,nil,nil))
                        let x=rtl ? max(a,b)-capWidth:min(a,b)
                        captions.append(.init(text:cap,origin:CGPoint(x:origins[i].x+x,
                            y:origins[i].y+font.descender-4-captionFont.ascender-CGFloat(lineNumber)*ceil(captionFont.lineHeight)),row:i))
                    }
                }
            }
        }
        let shaped=Shape(id:UUID(),lines:ctLines,origins:origins,height:height,timedGlyphs:runs,paintInputs:paint,rows:rows,still:still,captions:captions)
        cachedShapes.removeAll { $0.0.reading == reading }
        cachedShapes.append((key, shaped))
        return shaped
    }

    private static func wordSpans(_ line: Lyrics.Line, text: NSString) -> [TimedSpan] {
        var ranges: [TimedSpan] = []
        for word in line.words {
            let offset = word.textStartUtf16
            let count = word.textLengthUtf16
            guard offset >= 0, count > 0, offset <= text.length, count <= text.length - offset else { continue }
            let raw = NSRange(location: offset, length: count)
            guard text.substring(with: raw) == word.text else { continue }
            let composed = text.rangeOfComposedCharacterSequences(for: raw)
            if let last = ranges.last, composed.location < last.textRange.location { continue }
            if let last = ranges.last, NSIntersectionRange(last.textRange, composed).length > 0 {
                // A tag boundary can intersect one composed grapheme. Keep
                // the entire grapheme and combine known time, not two draws.
                let start = [last.start, word.start].compactMap { $0 }.min()
                let end = [last.end, word.end].compactMap { $0 }.max()
                let annotations = [last.annotation, word.phonetic].compactMap { $0 }.filter { !$0.isEmpty }
                ranges[ranges.count - 1] = TimedSpan(textRange: NSUnionRange(last.textRange, composed),
                    start: start, end: end,
                    annotation: annotations.isEmpty ? nil : annotations.joined())
            } else {
                ranges.append(TimedSpan(textRange: composed, start: word.start, end: word.end, annotation: word.phonetic))
            }
        }
        return ranges
    }

    // Default profile ranks from Accompanist 2.0.2 BuiltinProfileDispatch.kt.
    private static func profileKind(_ v:UInt32)->Int {
        switch v {
        case 0x41...0x5A,0x61...0x7A,0x00C0...0x024F,0x1E00...0x1EFF:return 9
        case 0x0600...0x06FF,0x0750...0x077F,0x0870...0x089F,0x08A0...0x08FF,0xFB50...0xFDFF,0xFE70...0xFEFF:return 0
        case 0x0590...0x05FF,0xFB1D...0xFB4F:return 1
        case 0x0900...0x0DFF,0x1CD0...0x1CFF,0xA8E0...0xA8FF:return 2
        case 0x0E00...0x0EFF,0x1000...0x109F,0x1780...0x17FF,0x19E0...0x19FF,0xA9E0...0xA9FF,0xAA60...0xAA7F:return 3
        case 0x0F00...0x0FFF:return 4
        case 0x1100...0x11FF,0xA960...0xA97F,0xD7B0...0xD7FF:return 5
        case 0x0400...0x052F,0x2DE0...0x2DFF,0xA640...0xA69F:return 6
        case 0x0370...0x03FF,0x1F00...0x1FFF:return 7
        case 0x3000...0x303F,0x3040...0x30FF,0x3130...0x318F,0x3400...0x4DBF,0x4E00...0x9FFF,0xAC00...0xD7AF,0xF900...0xFAFF,0xFF66...0xFF9F,0x20000...0x323AF:return 8
        default:return 10
        }
    }
    private static func neutralProfileScalar(_ value:Unicode.Scalar)->Bool {
        if CharacterSet.whitespacesAndNewlines.contains(value) || value.value==0xFF5E {return true}
        switch value.properties.generalCategory {
        case .connectorPunctuation,.dashPunctuation,.openPunctuation,.closePunctuation,
             .initialPunctuation,.finalPunctuation,.otherPunctuation,.nonspacingMark,
             .spacingMark,.enclosingMark,.format:return true
        default:return false
        }
    }
    private static func resolveProfiles(text:NSString,spans:[TimedSpan])->[Int] {
        struct ScalarRange {let start:Int,end:Int,kind:Int?}
        var scalars:[ScalarRange]=[],offset=0
        for scalar in (text as String).unicodeScalars {
            let end=offset+(scalar.value>0xFFFF ? 2:1)
            scalars.append(.init(start:offset,end:end,kind:neutralProfileScalar(scalar) ? nil:profileKind(scalar.value)))
            offset=end
        }
        var result=Array(repeating:10,count:text.length),index=0,current:Int?
        // A leading neutral prefix inherits the first non-neutral profile of
        // its source syllable; all-neutral syllables inherit preceding profile.
        func resolve(until end:Int) {
            let begin=index
            while index<scalars.count,scalars[index].start<end {index+=1}
            guard index>begin else{return}
            let first=scalars[begin..<index].compactMap(\.kind).first
            var selected=first ?? current
            for scalar in scalars[begin..<index] {
                if let kind=scalar.kind {selected=kind;current=kind}
                for i in scalar.start..<scalar.end {result[i]=selected ?? 10}
            }
            if current==nil {current=selected}
        }
        for span in spans {
            resolve(until:span.textRange.location)
            resolve(until:NSMaxRange(span.textRange))
        }
        resolve(until:text.length)
        if let first=scalars.first(where:{$0.kind != nil}),let kind=first.kind,first.start>0 {
            for i in 0..<first.start {result[i]=kind}
        }
        return result
    }
    private static func sourceGroups(text:NSString,spans:[TimedSpan],profiles:inout [Int],language:String?,rightAligned:Bool)->[Int] {
        let string=text as String
        var starts=Set<Int>()
        if profiles.contains(8) {
            let tokenizer=NLTokenizer(unit:.word);tokenizer.string=string
            if let language,!language.isEmpty {tokenizer.setLanguage(NLLanguage(rawValue:language))}
            tokenizer.enumerateTokens(in:string.startIndex..<string.endIndex) { range,_ in
                starts.insert(NSRange(range,in:string).location);return true
            }
        }
        var spanIndex=0,groups=Array(repeating:0,count:text.length),group=0,offset=0
        var ended=false,previousKind:Int?,previousSpan:Int?,separatorStart:Int?
        for character in string {
            let length=String(character).utf16.count
            while spanIndex<spans.count && NSMaxRange(spans[spanIndex].textRange)<=offset {spanIndex+=1}
            let currentSpan=spanIndex<spans.count && NSLocationInRange(offset,spans[spanIndex].textRange) ? spanIndex:nil
            let kind=profiles[offset]
            let cjkWordStart=kind==8 && starts.contains(offset) &&
                (currentSpan.map { offset==spans[$0].textRange.location || (spans[$0].annotation ?? "").isEmpty } ?? true)
            let wordStart=ended && (kind==9 || kind==8 || currentSpan != previousSpan)
            let changedProfile=previousKind.map{$0 != kind} ?? false
            if offset>0 && (changedProfile || (!character.isWhitespace && (wordStart || cjkWordStart))) {
                group+=1
                // The original resolver assigns separators to the following
                // group for physical right alignment.
                if rightAligned,let separatorStart,separatorStart<offset {
                    for i in separatorStart..<offset {groups[i]=group;profiles[i]=kind}
                }
            }
            for i in offset..<(offset+length) {groups[i]=group}
            if character.isWhitespace {if separatorStart==nil {separatorStart=offset}}
            else {separatorStart=nil}
            ended=character.isWhitespace;previousKind=kind;previousSpan=currentSpan;offset+=length
        }
        return groups
    }
    private static func intersectingSpans(_ textRange: NSRange, _ spans: [TimedSpan]) -> ArraySlice<TimedSpan> {
        var low = 0
        var high = spans.count
        while low < high {
            let mid = low + (high - low) / 2
            if NSMaxRange(spans[mid].textRange) <= textRange.location { low = mid + 1 }
            else { high = mid }
        }
        let start = low
        while low < spans.count, spans[low].textRange.location < NSMaxRange(textRange) { low += 1 }
        return spans[start..<low]
    }

    // A soft visual line has no margin separators. Original UTF16 indices,
    // internal spacing and legal break opportunities remain unchanged.
    private static func wrapSeparator(_ unit:UInt16)->Bool {
        switch unit {
        case 0x00A0,0x2007,0x202F,0x2060:return false
        default:
            guard let scalar=Unicode.Scalar(unit) else{return false}
            return CharacterSet.whitespaces.contains(scalar)
        }
    }
    private static func hardSeparator(_ unit:UInt16)->Bool {
        switch unit {
        case 0x000A,0x000D,0x000B,0x000C,0x0085,0x2028,0x2029:return true
        default:return false
        }
    }
    private static func skipWrapSeparators(_ text:NSString,from:Int,limit:Int)->Int {
        var at=from
        while at<limit,wrapSeparator(text.character(at:at)) {at+=1}
        return at
    }
    fileprivate static func drawableRange(_ text:NSString,_ raw:CFRange)->CFRange {
        guard raw.location>=0,raw.location<=text.length,raw.length>0,
              raw.length<=text.length-raw.location else{return raw}
        let limit=raw.location+raw.length
        let start=skipWrapSeparators(text,from:raw.location,limit:limit)
        var end=limit
        while end>start {
            let unit=text.character(at:end-1)
            guard wrapSeparator(unit) || hardSeparator(unit) else{break}
            end-=1
        }
        return CFRange(location:start,length:end-start)
    }
    fileprivate static func trimmedVisualLine(_ line:CTLine,typesetter:CTTypesetter,text:NSString)->CTLine {
        let raw=CTLineGetStringRange(line)
        let visible=drawableRange(text,raw)
        // In CoreText a zero-length creation range means "to end of source".
        // Keep authored blank rows rather than constructing an empty range.
        guard visible.length>0,visible.location != raw.location || visible.length != raw.length else{return line}
        return CTTypesetterCreateLine(typesetter,visible)
    }

    // Accompanist LineBreakBoundaries.kt: exact slack-squared dynamic
    // programming and 1e9 emergency-break penalty. Legal Unicode edges come
    // from the platform tokenizer; measured widths come from the same native
    // typesetter used for final glyphs. No inserted characters or index shifts.
    fileprivate static func balancedLines(_ storage:NSAttributedString, typesetter:CTTypesetter,
                                      width:CGFloat, language:String?) -> [CTLine]? {
        let text=storage.string as NSString
        guard text.length>0,width.isFinite,width>0 else{return nil}
        let locale: CFLocale = language.flatMap { CFLocaleCreate(nil, CFLocaleIdentifier(rawValue: $0 as CFString)) } ?? CFLocaleCopyCurrent()
        var output:[CTLine]=[], paragraphStart=0
        while paragraphStart<text.length {
            var paragraphEnd=0, contentEnd=0
            text.getLineStart(nil,end:&paragraphEnd,contentsEnd:&contentEnd,
                              for:NSRange(location:paragraphStart,length:0))
            guard paragraphEnd>paragraphStart else{return nil}
            let raw=CFRange(location:paragraphStart,length:paragraphEnd-paragraphStart)
            let visible=drawableRange(text,raw)
            let original=CTTypesetterCreateLine(typesetter,raw)
            if visible.length==0 {output.append(original);paragraphStart=paragraphEnd;continue}
            let fullLine=trimmedVisualLine(original,typesetter:typesetter,text:text)
            func measured(_ line:CTLine)->CGFloat {
                max(0,CGFloat(CTLineGetTypographicBounds(line,nil,nil,nil)))
            }
            if measured(fullLine)<=width {
                output.append(fullLine);paragraphStart=paragraphEnd;continue
            }
            guard contentEnd>paragraphStart else {return nil}
            let paragraph=text.substring(with:NSRange(location:paragraphStart,length:contentEnd-paragraphStart))
            let tokenizer=CFStringTokenizerCreate(nil,paragraph as CFString,CFRange(location:0,length:contentEnd-paragraphStart),
                                                  kCFStringTokenizerUnitLineBreak,locale)
            var legal=Set<Int>()
            if let tokenizer {
                while !CFStringTokenizerAdvanceToNextToken(tokenizer).isEmpty {
                    let range=CFStringTokenizerGetCurrentTokenRange(tokenizer)
                    if range.location>=0,range.length>0 {legal.insert(paragraphStart+range.location+range.length)}
                }
            }
            // Composed-character boundaries intersect real native cluster
            // boundaries, so a break cannot split a UTF16 surrogate, combining
            // cluster, emoji sequence, or shaped ligature.
            var clusterEdges=Set<Int>()
            for run in CTLineGetGlyphRuns(original) as? [CTRun] ?? [] {
                let count=CTRunGetGlyphCount(run)
                guard count>0 else{continue}
                var indices=[CFIndex](repeating:kCFNotFound,count:count)
                indices.withUnsafeMutableBufferPointer { buffer in
                    if let address=buffer.baseAddress {CTRunGetStringIndices(run,CFRange(location:0,length:count),address)}
                }
                clusterEdges.formUnion(indices)
            }
            var offsets=[paragraphStart], penalties=[0.0]
            var cursor=paragraphStart
            while cursor<contentEnd {
                let range=text.rangeOfComposedCharacterSequence(at:cursor)
                cursor=NSMaxRange(range)
                if cursor<contentEnd,clusterEdges.contains(cursor) {
                    offsets.append(cursor);penalties.append(legal.contains(cursor) ? 0:1_000_000_000)
                }
            }
            offsets.append(paragraphEnd);penalties.append(0)
            var costs=Array(repeating:Double.infinity,count:offsets.count)
            var previous=Array(repeating:-1,count:offsets.count)
            costs[0]=0
            for end in 1..<offsets.count {
                for start in stride(from:end-1,through:0,by:-1) {
                    guard costs[start].isFinite else{continue}
                    let raw=CFRange(location:offsets[start],length:offsets[end]-offsets[start])
                    let visible=drawableRange(text,raw)
                    guard visible.length>0 else{continue}
                    let candidate=CTTypesetterCreateLine(typesetter,visible)
                    let measuredWidth=measured(candidate)
                    if measuredWidth>width {
                        if start != end-1 {break}
                        continue
                    }
                    let slack=Double(max(0,width-measuredWidth))
                    let cost=costs[start]+slack*slack+penalties[end]
                    if cost<costs[end] {costs[end]=cost;previous[end]=start}
                }
            }
            guard costs.last?.isFinite == true else{return nil}
            var selected:[CTLine]=[], end=offsets.count-1
            while end>0 {
                let start=previous[end]
                guard start>=0 else{return nil}
                let visible=drawableRange(text,CFRange(location:offsets[start],length:offsets[end]-offsets[start]))
                guard visible.length>0 else{return nil}
                selected.append(CTTypesetterCreateLine(typesetter,visible))
                end=start
            }
            output.append(contentsOf:selected.reversed())
            paragraphStart=paragraphEnd
        }
        return output
    }

    private static func placeBalancedLines(_ lines:[CTLine],width:CGFloat,font:UIFont,
                                           captionSpace:CGFloat,rightAligned:Bool,language:String?) -> (origins:[CGPoint],height:CGFloat) {
        let metrics=lines.map {line -> (ascent:CGFloat,descent:CGFloat) in
            var ascent:CGFloat=0,descent:CGFloat=0
            _=CTLineGetTypographicBounds(line,&ascent,&descent,nil)
            if ascent+descent<=0 {return (font.ascender,-font.descender)}
            return (ascent,descent)
        }
        // Apple TextKit usesFontLeading=false (24B156 0x100e56ed8);
        // ordinary baseline extent is native ascent + descent. Caption space
        // and the existing single-pixel raster guards remain separate.
        let height=ceil(metrics.reduce(0){$0+$1.ascent+$1.descent+captionSpace})+2
        var y=height-1,origins:[CGPoint]=[]
        let direction=language.map {Locale.Language(identifier:$0).characterDirection}
        for (line,m) in zip(lines,metrics) {
            let runRTL=(CTLineGetGlyphRuns(line) as? [CTRun])?.first.map {CTRunGetStatus($0).contains(.rightToLeft)} ?? false
            let right=rightAligned || (direction.map{$0 == .rightToLeft} ?? runRTL)
            let x=CGFloat(CTLineGetPenOffsetForFlush(line,right ? 1:0,Double(width)))
            y-=m.ascent
            origins.append(CGPoint(x:x,y:y))
            y-=m.descent+captionSpace
        }
        return (origins,height)
    }

    private static func glyphIntervals(lines:[CTLine], origins:[CGPoint], text: NSString, spans: [TimedSpan]) -> [GlyphInterval] {
        guard spans.contains(where: { $0.start != nil }), !lines.isEmpty, origins.count==lines.count else { return [] }
        var result: [GlyphInterval] = []
        for (index, line) in lines.enumerated() {
            let lineRange = CTLineGetStringRange(line)
            let lineEnd = min(text.length, lineRange.location + lineRange.length)
            guard let runs = CTLineGetGlyphRuns(line) as? [CTRun] else { continue }
            var runIndices: [(CTRun, [CFIndex])] = []
            var boundaries: Set<CFIndex> = [lineEnd]
            for run in runs {
                let count = CTRunGetGlyphCount(run)
                guard count > 0 else { continue }
                var indices = [CFIndex](repeating: kCFNotFound, count: count)
                indices.withUnsafeMutableBufferPointer { ptr in
                    if let first = ptr.baseAddress { CTRunGetStringIndices(run, CFRange(location: 0, length: count), first) }
                }
                boundaries.formUnion(indices.filter { $0 >= lineRange.location && $0 < lineEnd })
                runIndices.append((run, indices))
            }
            let ordered = boundaries.sorted()
            guard ordered.count >= 2 else { continue }
            let upper = Dictionary(uniqueKeysWithValues: zip(ordered, ordered.dropFirst()))
            for (run, indices) in runIndices {
                let runStartIndex = result.count
                for (glyphIndex, stringIndex) in indices.enumerated() {
                    guard stringIndex >= 0, let endIndex = upper[stringIndex], endIndex > stringIndex else { continue }
                    // Sort source boundaries (not visual offsets) so the same
                    // mapping works for right-to-left and mixed bidi runs.
                    let graphemeRange = text.rangeOfComposedCharacterSequences(for:
                        NSRange(location: stringIndex, length: endIndex - stringIndex))
                    let intersections = Self.intersectingSpans(graphemeRange, spans)
                    guard let start = intersections.compactMap(\.start).min() else { continue }
                    let end = intersections.compactMap(\.end).max() ?? start
                    guard let first=intersections.first,let last=intersections.last else { continue }
                    let source=NSUnionRange(first.textRange,last.textRange)
                    let startIndex=max(0,graphemeRange.location-source.location)
                    let count=max(1,source.length)
                    let f=Double(startIndex)/Double(count), g=min(1,Double(startIndex+graphemeRange.length)/Double(count))
                    let interval=Interval(start:start+(end-start)*f,end:start+(end-start)*g)
                    if result.count>runStartIndex,let prev=result.last, prev.textRange==graphemeRange,
                       prev.glyphs.location+prev.glyphs.length==glyphIndex {
                        result[result.count-1].glyphs.length += 1
                    } else {
                        result.append(GlyphInterval(textRange:graphemeRange,source:source,row:index,run:run,origin:origins[index],
                            glyphs:CFRange(location:glyphIndex,length:1),rightToLeft:CTRunGetStatus(run).contains(.rightToLeft),interval:interval))
                    }
                }
            }
        }
        // Knew shape's glyph advances and paths once, in CoreText's own
        // coordinate system. Never ask for bounds as the time changes.
        let metrics = CGContext(data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                space: CGColorSpaceCreateDeviceRGB(),
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        for i in result.indices {
            metrics?.textMatrix = .identity
            metrics?.textPosition = .zero
            result[i].ink = CTRunGetImageBounds(result[i].run, metrics, result[i].glyphs)
        }
        return result
    }
}


