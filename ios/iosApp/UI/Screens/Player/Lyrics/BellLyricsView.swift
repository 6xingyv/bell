// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import Observation
import QuartzCore
import UIKit

/// Mirrors LyricsTypography.kt: base 34/18/18pt, accompaniment 22/34 of the base.
/// Font metrics and shaping belong to Core Text; this does not create a Text for each syllable.
struct BellLyricTypography: Equatable {
    let contentSize: CGFloat, translationSize: CGFloat, pronunciationSize: CGFloat
    private let contentWeight: String, translationWeight: String, pronunciationWeight: String
    init(_ values: [String:String]) {
        func size(_ layer:String,_ fallback:Int) -> CGFloat {
            CGFloat(min(48,max(12,Int(values["lyrics."+layer+".size"] ?? "") ?? fallback)))
        }
        contentSize=size("content",34); translationSize=size("translation",18); pronunciationSize=size("pronunciation",18)
        contentWeight=values["lyrics.content.weight"] ?? "bold"
        translationWeight=values["lyrics.translation.weight"] ?? "bold"
        pronunciationWeight=values["lyrics.pronunciation.weight"] ?? "semibold"
    }
    private func weight(_ name:String) -> UIFont.Weight {
        switch name { case "regular": .regular; case "medium": .medium; case "semibold": .semibold; case "heavy": .heavy; default: .bold }
    }
    var contentUIWeight: UIFont.Weight { weight(contentWeight) }
    var pronunciationUIWeight: UIFont.Weight { weight(pronunciationWeight) }
    func annotationUIFont(_ reading:Bool) -> UIFont {
        let points=UIFontMetrics(forTextStyle:.subheadline).scaledValue(for:reading ? pronunciationSize:translationSize)
        return .systemFont(ofSize:points,weight:weight(reading ? pronunciationWeight:translationWeight))
    }
    func annotation(_ reading:Bool) -> Font {
        let points = UIFontMetrics(forTextStyle: .subheadline).scaledValue(for: reading ? pronunciationSize : translationSize)
        let name = reading ? pronunciationWeight : translationWeight
        let w: Font.Weight = switch name {
        case "regular": .regular
        case "medium": .medium
        case "semibold": .semibold
        case "heavy": .heavy
        default: .bold
        }
        return .system(size: points, weight: w)
    }
}

@MainActor
struct BellLyricsView: View {
    let model: BellModel
    let item: Item
    var widePanel = false
    var tabletControls=false
    var hideControls=false
    var selectionSource:BellMeshSelectionSource? = nil
    var onSharePresentation: (Bool) -> Void = { _ in }
    var onLyricsAvailable: (Bool) -> Void = { _ in }
    var onInteraction: () -> Void = {}
    var onBrowsingChanged: (Bool) -> Void = { _ in }
    @Environment(\.bellLyricMargins) private var horizontalMargins
    @Environment(\.layoutDirection) private var lyricDirection
    var toggleChrome: () -> Void = {}
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.locale) private var locale
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @State private var document: Lyrics?
    @State private var lyricWidthFraction: CGFloat = 1
    @State private var loading = true
    @State private var loadError: String?
    @State private var language: LanguageChoice = .preference
    @State private var readingOverride: Bool?
    @State private var revision = 0
    @State private var jump = BellLyricJump()
    @State private var owner: String?
    @State private var rowAnchors=BellLyricAnchors()
    @State private var share: ShareRequest?
    @State private var retry = 0
    private enum LanguageChoice: Hashable { case preference, original, explicit(String) }
    private struct ShareRequest: Identifiable { let id: String; let flight:BellLyricFlight? }
    private struct RequestKey: Equatable {
        let id: String
        let epoch: Int
        let preference: String
        let locale: String
        let choice: LanguageChoice
        let retry: Int
    }
    private var defaultLanguage: String { model.appliedSettings["lyrics.translationLanguage"] ?? "system" }
    private var showPronunciation: Bool {
        if let readingOverride { return readingOverride }; if model.appliedSettings["lyrics.showPronunciation"] == "false" { return false }
        switch model.appliedSettings["lyrics.phonetics"] {
        case "off": return false
        case "always": return true
        default:
            guard let language=document?.language, let own=locale.language.languageCode?.identifier else { return true }
            return language.split(whereSeparator:{$0=="-" || $0=="_"}).first?.lowercased() != own.lowercased()
        }
    }
    private var karaoke: Bool { model.appliedSettings["lyrics.karaokeWhenAvailable"] != "false" }
    private var showTranslation: Bool {
        guard model.appliedSettings["lyrics.showTranslation"] != "false", language != .original, let document, let actual=document.translationLanguage else { return false }
        let wanted: String
        switch language {
        case .original: return false
        case .explicit(let tag): wanted=tag
        case .preference: wanted=defaultLanguage == "system" ? locale.identifier : defaultLanguage
        }
        return Self.match(wanted,document.translationLanguages) == actual
    }

    var body: some View {
        ZStack(alignment:.topTrailing) {
            Group {
                if let loadError { BellLoadError(detail:loadError,retry:{retry &+= 1}) }
                else if let document, !document.entries.isEmpty { scrolling(document) }
                else if loading { Color.clear.accessibilityLabel("Loading Lyrics") }
                else { Text("No lyrics available").font(.system(size:20)).foregroundStyle(.white.opacity(0.55)) }
            }.frame(maxWidth:.infinity,maxHeight:.infinity)
            if !hideControls {
                let hasOptions=document.map { !$0.translationLanguages.isEmpty || ($0.hasPronunciation && model.appliedSettings["lyrics.phonetics"] != "off") } ?? false
                // Android retains the local Sing entrance independently of
                // temporary native eligibility. Only a verified owner may act.
                let showSing=model.remoteTargetID == nil && model.listening.group == nil && !model.remote.transferBusy && !model.listening.busy
                if widePanel {
                    let rtl=lyricDirection == .rightToLeft
                    // Native split tools are anchored to physical right; use the pane's inherited right margin.
                    VStack(alignment:rtl ? .leading : .trailing,spacing:12) {
                        if showSing {
                            if let owner=model.singingOwner {
                                BellInlineSinging(model:model,owner:owner,fromTop:true,reveal:onInteraction).id(owner)
                            } else { BellUnavailableSinging() }
                        }
                        if let document,hasOptions { options(document) }
                    }
                    .padding(.top,18)
                    .padding(rtl ? .leading : .trailing,rtl ? horizontalMargins.leading : horizontalMargins.trailing)
                    .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:rtl ? .topLeading : .topTrailing)
                } else {
                    let rtl=lyricDirection == .rightToLeft
                    let bottom:CGFloat=tabletControls ? 32 : 34
                    if let document,hasOptions {
                        options(document)
                            .padding(rtl && tabletControls ? .trailing : .leading,tabletControls ? (rtl ? horizontalMargins.trailing : horizontalMargins.leading) : 32)
                            .padding(.bottom,bottom)
                            .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:rtl && tabletControls ? .bottomTrailing : .bottomLeading)
                    }
                    if showSing {
                        Group {
                            if let owner=model.singingOwner {
                                BellInlineSinging(model:model,owner:owner,fromTop:false,reveal:onInteraction).id(owner)
                            } else { BellUnavailableSinging() }
                        }
                        .padding(rtl && tabletControls ? .leading : .trailing,tabletControls ? (rtl ? horizontalMargins.leading : horizontalMargins.trailing) : 32)
                        .padding(.bottom,bottom)
                        .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:rtl && tabletControls ? .bottomLeading : .bottomTrailing)
                    }
                }
            }
        }
        .task(id:RequestKey(id:item.id,epoch:model.accountEpoch,preference:defaultLanguage,locale:locale.identifier,choice:language,retry:retry)) {
            await refresh()
        }
        .onChange(of:share != nil) { _, visible in onSharePresentation(visible); onInteraction() }
        .onDisappear { onSharePresentation(false); onLyricsAvailable(false) }
        .bellSheet(item:$share) { request in
            if let document {
                BellLyricShareView(item:item,artwork:model.displayArtworkResolved ? model.currentArtworkImage : nil,
                                   lines:document.lines.filter { !$0.isBackground && !$0.text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty },
                                   initialID:request.id,flight:request.flight,selectionSource:selectionSource,meshIdentity:"\(model.accountEpoch):\((model.meshItem ?? item).id):\((model.meshItem ?? item).artworkKey ?? "")")
            }
        }
    }

    private func options(_ document:Lyrics) -> some View {
        let active = showTranslation || (document.hasPronunciation && showPronunciation)
        return Menu {
            if model.appliedSettings["lyrics.phonetics"] != "off" {
                Button {
                    let newValue = !showPronunciation
                    readingOverride=newValue
                    model.setNativeSetting("lyrics.showPronunciation",value:newValue ? "true" : "false")
                } label: {
                    Label(showPronunciation && document.hasPronunciation ? LocalizedStringKey("Hide pronunciation") : LocalizedStringKey("Show pronunciation"),systemImage:"character.bubble")
                }.disabled(!document.hasPronunciation)
            }
            Button {
                let newValue = !showTranslation
                if newValue, let tag=document.translationLanguage ?? document.translationLanguages.first { language = .explicit(tag) }
                else { language = .original }
                model.setNativeSetting("lyrics.showTranslation",value:newValue ? "true" : "false")
            } label: {
                Label(showTranslation ? LocalizedStringKey("Hide translation") : LocalizedStringKey("Show translation"),systemImage:"translate")
            }.disabled(document.translationLanguages.isEmpty)
            if document.translationLanguages.count > 1 {
                Divider()
                ForEach(document.translationLanguages,id:\.self) { tag in
                    Button {
                        language = .explicit(tag)
                        model.setNativeSetting("lyrics.showTranslation",value:"true")
                        model.setNativeSetting("lyrics.translationLanguage",value:tag)
                    } label: {
                        Label(title: {
                            Text(verbatim:Locale(identifier:tag).localizedString(forIdentifier:tag) ?? tag)
                        }, icon: {
                            Image(systemName:tag == document.translationLanguage ? "checkmark" : "translate")
                        })
                    }
                }
            }
        } label: {
            ZStack {
                Circle().fill(.white.opacity(active ? 0.688 : 0.22))
                Image(systemName:"translate").font(.system(size:UIFont.preferredFont(forTextStyle:.body,compatibleWith:UITraitCollection(preferredContentSizeCategory:.large)).pointSize,weight:.medium))
                    .foregroundStyle(.white).blendMode(active ? .destinationOut : .normal)
            }.compositingGroup().frame(width:38,height:38).contentShape(Circle())
        }.buttonStyle(.plain).accessibilityLabel("Translation & pronunciation")
         .accessibilityAddTraits(active ? [.isSelected] : [])
    }

    // Capture the view's stable presentation inputs at the viewport boundary.
    // Mounted row hosting roots observe their own TimeFeed only, not BellModel
    // playback changes via indirect computed-property reads during rendering.
    private struct RowPresentation {
        let typography:BellLyricTypography
        let translationLanguage:String?
        let visible:Bool, reduced:Bool, canSeek:Bool
        let reading:Bool, translation:Bool, karaoke:Bool, untimed:Bool, isKaraokeDocument:Bool
        let widthFraction:CGFloat
        let direction:LayoutDirection
    }

    private func scrolling(_ document:Lyrics) -> some View {
        let timing = model.displayPlayback
        let presentation = RowPresentation(
            typography:BellLyricTypography(model.appliedSettings),translationLanguage:document.translationLanguage,
            visible:model.sceneActive && share == nil,
            reduced:reduceMotion || voiceOver,
            canSeek:model.displayCanSeek,
            reading:showPronunciation,translation:showTranslation,karaoke:karaoke,
            untimed:document.kind == .unsynced,isKaraokeDocument:document.kind == .karaoke,widthFraction:lyricWidthFraction,direction:lyricDirection)
        let anchors = rowAnchors
        return BellLyricViewport(revision:revision,jump:jump,document:document,timing:timing,wide:widePanel,
            active:presentation.visible,motion:!presentation.reduced,
            follow:!voiceOver && share == nil && document.isTimed,clearEdges:reduceTransparency || voiceOver,
            blur:model.appliedSettings["lyrics.blurEffect"] != "false" && !reduceTransparency && !voiceOver,
            typography:presentation.typography,reading:presentation.reading,
            translation:presentation.translation,karaoke:presentation.karaoke,canSeek:presentation.canSeek,
            horizontalMargins:horizontalMargins,interaction:onInteraction,
            browsingChanged:onBrowsingChanged,backgroundTap:toggleChrome) { index,focus,time in
                guard document.entries.indices.contains(index),
                      case let .line(line,background) = document.entries[index] else { return AnyView(EmptyView()) }
                let active = !document.isTimed || focus.active.contains(index)
                return AnyView(VStack(alignment:.leading,spacing:0) {
                    if focus.interlude == index,let gap=document.gaps[index] {
                        BellLyricBreathingDots(timing:time,interval:gap,right:line.alignRight,
                            lineHeight:UIFontMetrics(forTextStyle:.title2).scaledValue(for:presentation.typography.contentSize*1.18),
                            foreground:presentation.visible,reduced:presentation.reduced)
                    }
                    lyricRow(line,background:background,timing:time,active:active,isTimed:document.isTimed,
                             index:index,presentation:presentation,anchors:anchors)
                        .padding(.bottom,line.isBackground ? 0 : 16)
                })
            }
    }

    private func lyricRow(_ line:Lyrics.Line,background:[Lyrics.Line],timing:PlaybackSnapshot,active:Bool,
                          isTimed:Bool,index:Int,presentation:RowPresentation,anchors:BellLyricAnchors) -> some View {
        let seekable=line.start != nil && presentation.canSeek
        func seek() {
            if seekable,let start=line.start {
                onInteraction()
                jump=BellLyricJump(index:index,revision:jump.revision &+ 1)
                model.seek(start)
            }
        }
        func startSharing() {
            onInteraction()
            let flight=presentation.reduced ? nil : anchors.capture(id:line.id,text:line.text,
                points:UIFontMetrics(forTextStyle:.title1).scaledValue(for:presentation.typography.contentSize),
                alignedRight:line.alignRight)
            share = .init(id:line.id,flight:flight)
        }
        let hold=LongPressGesture(minimumDuration:0.46,maximumDistance:12)
        func response(_ backing:Lyrics.Line) -> some View {
            let lower=min(backing.start ?? 0,line.start ?? 0)
            let upper=max(backing.end ?? .infinity,line.end ?? .infinity)
            let position=timing.displayClockPosition
            let showing = !isTimed || (position.map {$0 >= lower && $0 < upper} ?? false)
            let edge:UnitPoint = (backing.start ?? 0) < (line.start ?? 0) ?
                (backing.alignRight ? .bottomTrailing : .bottomLeading) : (backing.alignRight ? .topTrailing : .topLeading)
            return BellLyricReveal(visible:showing,anchor:edge,reduced:presentation.reduced) {
                BellLyricSentenceWidth(fraction:presentation.widthFraction,right:backing.alignRight) {
                    sentence(backing,timing:timing,focused:active,presentation:presentation)
                        .opacity(0.6).padding(.vertical,8)
                        .environment(\.layoutDirection,presentation.direction)
                }.environment(\.layoutDirection,.leftToRight)
            }
        }
        // Accompanist orders nested vocals by the first sung syllable.
        func textStart(_ lyric: Lyrics.Line) -> TimeInterval {
            lyric.words.compactMap(\.start).min() ?? lyric.start ?? 0
        }
        let start=textStart(line)
        let ordered=background.enumerated().sorted {
            let left=textStart($0.element), right=textStart($1.element)
            return left == right ? $0.offset < $1.offset : left < right
        }.map { $0.element }
        return VStack(alignment:line.alignRight ? .trailing : .leading,spacing:0) {
            if line.isBackground {
                response(line)
            } else {
                ForEach(ordered.filter { textStart($0)<start }) { response($0) }
                BellLyricSentenceWidth(fraction:presentation.widthFraction,right:line.alignRight) {
                    sentence(line,timing:timing,focused:active,presentation:presentation)
                        .background(BellLyricSourceView(store:anchors,key:line.id).allowsHitTesting(false))
                        .environment(\.layoutDirection,presentation.direction)
                }.environment(\.layoutDirection,.leftToRight)
                ForEach(ordered.filter { textStart($0)>=start }) { response($0) }
            }
        }.frame(maxWidth:.infinity,alignment:line.alignRight ? .trailing : .leading)
            .scaleEffect(active || presentation.reduced ? 1 : 0.98,anchor:line.alignRight ? .bottomTrailing : .bottomLeading)
            .animation(presentation.reduced ? nil : active ? .timingCurve(0,0,0.2,1,duration:0.6) : .timingCurve(0.42,0,0.58,1,duration:0.3),value:active)
            .opacity(active ? 1 : 0.4)
            .contentShape(Rectangle())
            .gesture(hold.exclusively(before:TapGesture()).onEnded { value in
                switch value {
                case .first(true): startSharing()
                case .second(_): if seekable { seek() } else { toggleChrome() }
                default: break
                }
            })
            .accessibilityElement(children:.combine)
            .accessibilityAddTraits(seekable ? [.isButton] : [])
            .accessibilityAction { seek() }
            .accessibilityAction(named:Text("Share lyrics")) { startSharing() }
    }

    private func sentence(_ line:Lyrics.Line,timing:PlaybackSnapshot,focused:Bool,presentation:RowPresentation) -> some View {
        let animated = presentation.visible && presentation.karaoke && !presentation.reduced &&
                       timing.elapsedKnown && timing.isVisualClockAdvancing
        let typography=presentation.typography
        let phonetic=line.romanization.flatMap { $0.isEmpty ? nil : $0 }
        let reading=presentation.reading && phonetic != nil && !line.words.contains { $0.phonetic?.isEmpty == false }
        let trailing=line.alignRight != (presentation.direction == .rightToLeft)
        return VStack(alignment:trailing ? .trailing : .leading,spacing:0) {
            BellShapedLyricLine(line:line,typography:typography,karaoke:presentation.karaoke,reading:presentation.reading,
                position:timing.displayClockPosition,focused:focused,reduced:presentation.reduced,enhancedPaint:animated,
                clock:animated ? timing : nil,allowProfileEffects:presentation.isKaraokeDocument)
            if let phonetic,presentation.untimed {
                BellLyricReveal(visible:reading,anchor:.topLeading,reduced:presentation.reduced) {
                    BellBalancedLyricCaption(text:phonetic,font:typography.annotationUIFont(true),
                        rightAligned:line.alignRight,language:nil,translation:line.translation,
                        translationFont:typography.annotationUIFont(false),translationLanguage:presentation.translationLanguage)
                        .opacity(0.7).padding(.top,6)
                }
            }
            if let text=line.translation,!text.isEmpty {
                BellLyricReveal(visible:presentation.translation,anchor:.topLeading,reduced:presentation.reduced) {
                    BellBalancedLyricCaption(text:text,font:typography.annotationUIFont(false),
                        rightAligned:line.alignRight,language:presentation.translationLanguage)
                        .opacity(presentation.untimed ? 0.6:0.2).padding(.top,8)
                }
            }
            if let phonetic,!presentation.untimed {
                BellLyricReveal(visible:reading,anchor:.topLeading,reduced:presentation.reduced) {
                    BellBalancedLyricCaption(text:phonetic,font:typography.annotationUIFont(true),
                        rightAligned:line.alignRight,language:nil,translation:line.translation,
                        translationFont:typography.annotationUIFont(false),translationLanguage:presentation.translationLanguage)
                        .padding(.top,presentation.translation && line.translation?.isEmpty == false ? 0 : 8)
                }
            }
        }.frame(maxWidth:.infinity,alignment:trailing ? .trailing : .leading)
            .multilineTextAlignment(trailing ? .trailing : .leading)
    }

    private static func match(_ desired:String,_ supported:[String]) -> String? {
        func normalize(_ s:String)->String {s.replacingOccurrences(of:"_",with:"-").lowercased()}
        let want=normalize(desired),base=want.split(separator:"-").first
        return supported.first{normalize($0)==want} ?? supported.first{normalize($0).split(separator:"-").first==base}
    }
    private func refresh() async {
        let identity="\(model.accountEpoch):\(item.id)"
        if owner != identity {owner=identity;document=nil;share=nil;readingOverride=nil;lyricWidthFraction=1}
        loading=true; loadError=nil
        do {
            // A nil request can reuse KMP's current+next prefetch. Switch only to an advertised translation.
            let original=try await model.lyrics(for:item,translation:nil)
            try Task.checkCancellation()
            let wanted:String?
            switch language {
            case .original: wanted=nil
            case .explicit(let tag): wanted=tag
            case .preference: wanted=defaultLanguage == "system" ? locale.identifier : defaultLanguage
            }
            var result=original
            if let original, let wanted, let tag=Self.match(wanted,original.translationLanguages),tag != original.translationLanguage {
                result=try await model.lyrics(for:item,translation:tag)
            }
            try Task.checkCancellation()
            if result != document {
                revision &+= 1
                let sides = result?.entries.map { e -> Bool in
                    switch e {case .line(let line,_): return line.alignRight}
                } ?? []
                lyricWidthFraction = result?.kind != .unsynced && sides.contains(true) && sides.contains(false) ? 0.8 : 1
            }
            document=result; loading=false; onLyricsAvailable(result?.entries.isEmpty == false)
        } catch is CancellationError {} catch {
            guard !Task.isCancelled else { return }
            loadError=model.message(error); loading=false; onLyricsAvailable(false)
        }
    }
}
/// Accompanist duet documents reserve 20% of the physical row on the
/// opposite side of each utterance; the viewport keeps its full width.
private struct BellLyricSentenceWidth: Layout {
    let fraction:CGFloat
    let right:Bool
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize {
        guard let child=subviews.first else{return .zero}
        guard let width=proposal.width,width.isFinite,width>0 else{return child.sizeThatFits(proposal)}
        let measured=child.sizeThatFits(ProposedViewSize(width:width*fraction,height:proposal.height))
        return CGSize(width:width,height:measured.height)
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        guard let child=subviews.first else{return}
        let width=bounds.width*fraction
        child.place(at:CGPoint(x:right ? bounds.maxX-width:bounds.minX,y:bounds.minY),anchor:.topLeading,
                    proposal:ProposedViewSize(width:width,height:bounds.height))
    }
}
private struct LyricSelectionBounds: PreferenceKey {
    static var defaultValue: [Int:Anchor<CGRect>] { [:] }
    static func reduce(value: inout [Int:Anchor<CGRect>], nextValue:()->[Int:Anchor<CGRect>]) {
        value.merge(nextValue()) { _, latest in latest }
    }
}

@MainActor
/// Shared by the player and a catalog action with a real, already-resolved document.
struct BellLyricShareView: View {
    let item: Item
    let artwork: UIImage?
    let lines: [Lyrics.Line]
    @ScaledMetric(relativeTo:.body) private var lyricSize:CGFloat = 18
    let selectionSource:BellMeshSelectionSource?
    let meshIdentity:String?
    @State private var selectionFrame:(image:UIImage,frame:CGRect)?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let flight:BellLyricFlight?
    let pending:Bool, emptyMessage:String?
    let retry:(()->Void)?
    @State private var moving=false
    let initial: Int
    @Environment(\.dismiss) private var dismiss
    @State private var selection: ClosedRange<Int>
    init(item:Item, artwork:UIImage?, lines:[Lyrics.Line], initialID:String, pending:Bool=false, emptyMessage:String?=nil, retry:(()->Void)?=nil, flight:BellLyricFlight?=nil, selectionSource:BellMeshSelectionSource?=nil,meshIdentity:String?=nil) {
        self.pending=pending;self.emptyMessage=emptyMessage;self.retry=retry
        self.flight=flight; self.selectionSource=selectionSource; self.meshIdentity=meshIdentity
        self.item=item; self.artwork=artwork; self.lines=lines
        let index=lines.firstIndex{$0.id==initialID} ?? 0
        initial=index; _selection=State(initialValue:index...index)
    }
    private func measured(_ range:ClosedRange<Int>)->Int {
        range.reduce(0){$0+(lines.indices.contains($1) ? lines[$1].text.trimmingCharacters(in:.whitespacesAndNewlines).utf16.count : 0)}
    }
    private var selectionText:String {
        let excerpt=selection.compactMap{lines.indices.contains($0) ? lines[$0].text.trimmingCharacters(in:.whitespacesAndNewlines) : nil}
                             .joined(separator:"\n")
        let credit=[item.title,item.subtitle].filter{!$0.isEmpty}.joined(separator:" · ")
        return credit.isEmpty ? excerpt : excerpt+"\n\n"+credit
    }
    private func choose(_ index:Int) {
        var next=selection
        if index<selection.lowerBound {next=index...selection.upperBound}
        else if index>selection.upperBound {next=selection.lowerBound...index}
        else if selection.lowerBound<selection.upperBound {
            if index==selection.upperBound {next=selection.lowerBound...(index-1)}
            else {next=(index+1)...selection.upperBound}
        }
        if measured(next)<=149 {selection=next}
        else if !selection.contains(index) && measured(selection)>149 {selection=index...index}
    }
    var body:some View {
        VStack(spacing:0) {
            BellLyricShareHeader(item:item,artwork:artwork,count:lines.isEmpty ? nil : selection.count,characters:measured(selection),close:{dismiss()})
            if pending || lines.isEmpty {
                VStack(spacing:12) {
                    if pending {ProgressView().tint(Color.accentColor).frame(width:24,height:24)}
                    else if let message=emptyMessage {Text(verbatim:message).font(.system(size:16)).multilineTextAlignment(.center)}
                    else {Text("No lyrics available").font(.system(size:16))}
                    if !pending,let retry {Button("Try Again",action:retry)}
                }.padding(20).frame(maxWidth:.infinity,maxHeight:.infinity)
            } else {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment:.leading,spacing:3) {
                        ForEach(Array(lines.enumerated()),id:\.element.id) { pair in
                            let picked=selection.contains(pair.offset)
                            Button { withAnimation(reduceMotion ? nil : .spring(response:0.3,dampingFraction:0.88)) { choose(pair.offset) } } label: {
                                Text(verbatim:pair.element.text).font(.system(size:lyricSize,weight:.medium))
                                    .opacity(pair.offset==initial && moving ? 0 : 1)
                                    .background {
                                        if pair.offset==initial, let flight {
                                            BellLyricFlightTarget(flight:flight,endSize:lyricSize,changed:{moving=$0})
                                                .allowsHitTesting(false)
                                        }
                                    }
                                    .frame(maxWidth:.infinity,alignment:.leading)
                                    .foregroundStyle(picked ? Color.white : Color.primary)
                                    .padding(.horizontal,12).padding(.vertical,10)
                                    .contentShape(Rectangle())
                                    .anchorPreference(key:LyricSelectionBounds.self,value:.bounds) { picked ? [pair.offset:$0] : [:] }
                            }.buttonStyle(.plain).id(pair.offset)
                                .accessibilityAddTraits(picked ? [.isSelected]:[])
                        }
                    }.padding(.horizontal,20).padding(.vertical,8)
                }.backgroundPreferenceValue(LyricSelectionBounds.self) { selected in
                    GeometryReader { viewport in
                        ZStack {
                            Color(red:52/255,green:54/255,blue:60/255)
                            if let sample=selectionFrame {
                                let origin=viewport.frame(in:.global).origin
                                Image(uiImage:sample.image).resizable()
                                    .frame(width:sample.frame.width,height:sample.frame.height)
                                    .position(x:sample.frame.midX-origin.x,y:sample.frame.midY-origin.y)
                                Color.black.opacity(0.24)
                            }
                        }.frame(width:viewport.size.width,height:viewport.size.height)
                         .mask {
                            ZStack(alignment:.topLeading) {
                                Rectangle().fill(.clear)
                                ForEach(selected.keys.sorted(),id:\.self) { index in
                                    if let anchor=selected[index] {
                                        let rect=viewport[anchor]
                                        let top:CGFloat=index == selection.lowerBound ? 12 : 3
                                        let bottom:CGFloat=index == selection.upperBound ? 12 : 3
                                        UnevenRoundedRectangle(topLeadingRadius:top,bottomLeadingRadius:bottom,
                                            bottomTrailingRadius:bottom,topTrailingRadius:top)
                                            .frame(width:rect.width,height:rect.height)
                                            .position(x:rect.midX,y:rect.midY)
                                    }
                                }
                            }
                        }.allowsHitTesting(false)
                    }.clipped()
                }.onAppear { proxy.scrollTo(initial,anchor:.top) }
            }
            Divider().overlay(Color.primary.opacity(0.12)).padding(.horizontal,20)
            HStack(spacing:12) {
                ShareLink(item:selectionText) {Image(systemName:"square.and.arrow.up").font(.system(size:20)).frame(width:44,height:44)}
                    .foregroundStyle(.primary).accessibilityLabel("Share")
                Spacer()
            }.padding(.horizontal,16).padding(.vertical,8)
            }
        }.onChange(of:initial) { _,index in selection=index...index }
         .bellModal(.large)
         .task(id:meshIdentity) {
             selectionFrame=nil
             if let meshIdentity,let selectionSource { selectionFrame=await selectionSource.capture(identity:meshIdentity) }
         }
    }
}

@MainActor struct BellLyricShareHeader:View {
    let item:Item
    let artwork:UIImage?
    let count:Int?
    let characters:Int
    let close:()->Void
    var body:some View {
        HStack(spacing:10) {
            Group {
                if let artwork {Image(uiImage:artwork).resizable().scaledToFill()}
                else {Image(systemName:"music.note").frame(maxWidth:.infinity,maxHeight:.infinity).background(.quaternary)}
            }.frame(width:44,height:44).clipShape(RoundedRectangle(cornerRadius:6)).accessibilityHidden(true)
            VStack(alignment:.leading,spacing:2) {
                if let count {
                    Text("\(count) lines selected").font(.system(size:16,weight:.semibold))
                    Text("\(characters) of \(149) characters").font(.system(size:13)).foregroundStyle(.secondary)
                } else {Text(verbatim:item.title).font(.system(size:16,weight:.semibold)).lineLimit(1)}
            }.frame(maxWidth:176,alignment:.leading)
            Spacer(minLength:8)
            Button(action:close) {Image(systemName:"xmark").font(.system(size:20)).frame(width:44,height:44)}
                .buttonStyle(.plain).glassEffect(.regular.interactive(),in:Circle()).accessibilityLabel("Close")
        }.padding(.horizontal,16).frame(height:54).offset(y:-5)
    }
}


// Only a long press has a source row. Menu / credits entries use ordinary sheet presentation.
@MainActor final class BellLyricFlight {
    weak var window:UIWindow?
    let origin:CGRect, text:String, points:CGFloat, alignedRight:Bool
    var started=false
    init(_ window:UIWindow,_ origin:CGRect,_ text:String,_ points:CGFloat,_ right:Bool) {
        self.window=window;self.origin=origin;self.text=text;self.points=points;alignedRight=right
    }
}
@MainActor private final class BellLyricAnchors {
    let views=NSMapTable<NSString,UIView>.strongToWeakObjects()
    func capture(id:String,text:String,points:CGFloat,alignedRight:Bool)->BellLyricFlight? {
        guard let view=views.object(forKey:id as NSString),let window=view.window,view.bounds.width>0 else{return nil}
        return BellLyricFlight(window,view.convert(view.bounds,to:window),text,points,alignedRight)
    }
}
private struct BellLyricSourceView:UIViewRepresentable {
    let store:BellLyricAnchors,key:String
    final class Anchor:UIView {weak var owner:BellLyricAnchors?;var key:String=""}
    func makeUIView(context:Context)->Anchor {Anchor()}
    func updateUIView(_ view:Anchor,context:Context) {
        if view.key != key,view.owner?.views.object(forKey:view.key as NSString) === view {view.owner?.views.removeObject(forKey:view.key as NSString)}
        view.owner=store;view.key=key;store.views.setObject(view,forKey:key as NSString)
    }
    static func dismantleUIView(_ view:Anchor,coordinator:()) {
        if view.owner?.views.object(forKey:view.key as NSString) === view {view.owner?.views.removeObject(forKey:view.key as NSString)}
    }
}
private struct BellLyricFlightTarget:UIViewRepresentable {
    let flight:BellLyricFlight,endSize:CGFloat,changed:(Bool)->Void
    func makeUIView(context:Context)->Target {Target()}
    func updateUIView(_ target:Target,context:Context) {
        target.flight=flight;target.size=endSize;target.changed=changed
        target.setNeedsLayout()
    }
    static func dismantleUIView(_ view:Target,coordinator:()) {view.stop()}
    final class Target:UIView,BellLyricFrameClient {
        weak var flight:BellLyricFlight?
        var size:CGFloat=18
        var changed:((Bool)->Void)?
        private var label:UILabel?,began:CFTimeInterval=0
        override func layoutSubviews() {
            super.layoutSubviews()
            guard let f=flight,!f.started,bounds.width>0,bounds.height>0,
                  let win=window,win===f.window,!UIAccessibility.isReduceMotionEnabled else{return}
            f.started=true
            let overlay=UILabel()
            overlay.text=f.text;overlay.numberOfLines=0;overlay.textColor = .white
            overlay.font = .systemFont(ofSize:size,weight:.medium);overlay.bounds=CGRect(origin:.zero,size:bounds.size)
            overlay.textAlignment=f.alignedRight ? .right : .left;overlay.isUserInteractionEnabled=false
            overlay.isAccessibilityElement=false;overlay.accessibilityElementsHidden=true
            label=overlay;win.addSubview(overlay);began=CACurrentMediaTime()
            Task { @MainActor [weak self] in if let self,self.label != nil {self.changed?(true)} }
            BellLyricFrameClock.shared.add(self)
            _ = advanceLyricFrame(began)
        }
        func advanceLyricFrame(_ now:CFTimeInterval)->Bool {
            guard let f=flight,let window,window===f.window,window.windowScene?.activationState == .foregroundActive,let label else{stop();return false}
            let t=min(1,max(0,(now-began)/0.360)),v=bellLyricEase(CGFloat(t))
            // Track the actual moving sheet, including the keyboard and rotation.
            let dest=(layer.presentation() ?? layer).convert(bounds,to:window.layer.presentation() ?? window.layer)
            func mix(_ x:CGFloat,_ y:CGFloat)->CGFloat {x+(y-x)*v}
            // Shape once at the destination font and width. Move and scale the backing
            // layer while the sheet moves; the aligned edge stays on the source path.
            let scale=mix(f.points/max(1,size),1)
            label.transform=CGAffineTransform(scaleX:scale,y:scale)
            let edge=f.alignedRight ? mix(f.origin.maxX,dest.maxX):mix(f.origin.minX,dest.minX)
            let half=label.bounds.width*scale/2
            label.center=CGPoint(x:edge+(f.alignedRight ? -half:half),y:mix(f.origin.midY,dest.midY))
            if t>=1 {stop();return false};return true
        }
        func stop() {BellLyricFrameClock.shared.remove(self);if label != nil {label?.removeFromSuperview();label=nil;changed?(false)}}
        override func didMoveToWindow() {super.didMoveToWindow();if window==nil {stop()} }
    }
}

