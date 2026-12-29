// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import ImageIO
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import UIKit

@MainActor
struct BellLibraryEditor: View {
    let model: BellModel
    var startsWithPins = false
    var offlineSections = false
    var finishEditing: (() -> Void)? = nil
    var pinMetrics:BellCatalogPageMetrics?=nil
    @State private var allSections: [CollectionKind] = []
    @State private var enteredAt=Date()
    @State private var leavingAt:Date?
    @State private var finishTask:Task<Void,Never>?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.layoutDirection) private var direction
    @Environment(\.dismiss) private var dismiss
    @State private var chosen: [CollectionKind] = []
    @State private var initialSections: [CollectionKind] = []
    @State private var pinDraft: [Item] = []
    @State private var initialPins: [String] = []
    @State private var account: Int?
    @State private var saving = false
    @State private var pinSaveFailed = false

    var body: some View {
        Group {
            if startsWithPins,let metrics=pinMetrics {
                VStack(spacing:6) {
                    let capacity=metrics.pinCapacity(accessible:typeSize.isAccessibilitySize)
                    let tileWidth=metrics.pinWidth(capacity:capacity)
                    BellPinGrid(items:pinDraft,metrics:metrics) { index,item in
                            BellPinWiggle(id:item.id,enteredAt:enteredAt,leavingAt:leavingAt,
                                          running:!reduceMotion && scenePhase == .active) {
                                pinCard(item)
                            }
                            // Drag preview is the real unrotated tile, while
                            // the system tracks the finger and owns cancellation.
                            .draggable(item.id) { pinCard(item).frame(width:tileWidth) }
                            .overlay(alignment:.topLeading) {
                                BellPinRemovalBadge(visible:leavingAt == nil,reduceMotion:reduceMotion) {
                                    withAnimation(reduceMotion ? nil : .default) {
                                        pinDraft.removeAll { $0.id == item.id }
                                    }
                                }.offset(x:direction == .rightToLeft ? 9 : -9,y:-9)
                            }
                            .dropDestination(for:String.self) { ids,_ in
                                guard leavingAt == nil,!saving,ids.count == 1, let id=ids.first,
                                      let from=pinDraft.firstIndex(where:{$0.id == id}),
                                      let to=pinDraft.firstIndex(where:{$0.id == item.id}), from != to else {return false}
                                withAnimation(reduceMotion ? nil : .default) {
                                    var draft=pinDraft
                                    let moved=draft.remove(at:from)
                                    draft.insert(moved,at:to)
                                    pinDraft=draft
                                }
                                return true
                            }
                            .accessibilityActions {
                                if index>0 { Button(String(localized:"Move pin earlier",table:"BellCatalog")) {reorder(item.id,by:-1)} }
                                if index+1<pinDraft.count { Button(String(localized:"Move pin later",table:"BellCatalog")) {reorder(item.id,by:1)} }
                            }
                    }
                    if pinSaveFailed { Button(String(localized:"Reload Pinned Items",table:"BellCatalog")) {
                        let owner = account
                        Task { await model.load(.recentlyAdded,refresh:true); if owner == model.accountEpoch { rebasePins() } }
                    } }
                }
            } else {
                List {
                    ForEach(allSections) { item in
                        Button {
                            if chosen.contains(item) { chosen.removeAll { $0 == item } }
                            else { chosen.append(item) }
                        } label: {
                            HStack(spacing:16) {
                                Image(systemName:chosen.contains(item) ? "checkmark.circle.fill":"circle")
                                    .foregroundStyle(chosen.contains(item) ? Color.accentColor : Color.secondary)
                                Image(systemName:item.symbol).foregroundStyle(.tint).frame(width:25)
                                Text(item.title,tableName:"BellCatalog"); Spacer()
                            }.frame(maxWidth:.infinity,minHeight:52,alignment:.leading).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                    }.onMove { offsets,target in
                        allSections.move(fromOffsets:offsets,toOffset:target)
                    }.listRowInsets(EdgeInsets(top:0,leading:20,bottom:0,trailing:20))
                }.listStyle(.plain).environment(\.editMode,.constant(.active))
            }
        }
        .disabled(saving || leavingAt != nil).navigationTitle(Text(offlineSections ? "Downloaded" : "Library",tableName:"BellCatalog"))
        .toolbar {
            ToolbarItem(id: "bell.bar.cancel", placement: .cancellationAction, showsByDefault: true) { Button(String(localized:"Cancel",table:"BellCatalog")) { finish() }.tint(.primary).disabled(saving) }
            ToolbarItem(id: "bell.bar.done", placement: .confirmationAction, showsByDefault: true) { Button(String(localized:"Done",table:"BellCatalog")) { Task { await save() } }.tint(.primary)
                .disabled(saving || account != model.accountEpoch) }
        }
        .bellNavigationToolbarForeground()
        .task(id: model.accountEpoch) {
            account = model.accountEpoch
            if offlineSections {
                chosen = model.shownOfflineLibraryShelves.filter { $0 != .recentlyAdded }
                allSections = model.offlineLibrarySectionOrder.filter { $0 != .recentlyAdded }
            } else {
                chosen = model.shownLibraryShelves.filter { $0 != .recentlyAdded }
                allSections = model.librarySectionOrder.filter { $0 != .recentlyAdded }
                rebasePins()
            }
            initialSections = chosen
        }
        .onChange(of: model.pins) { _, _ in
            if !offlineSections, !saving, pinDraft.map(\.id) == initialPins { rebasePins() }
        }
        .onDisappear {finishTask?.cancel();finishTask=nil}
    }

    private func reorder(_ id:String,by delta:Int) {
        guard !saving,leavingAt==nil,let n=pinDraft.firstIndex(where:{$0.id==id}),
              pinDraft.indices.contains(n+delta) else{return}
        withAnimation(reduceMotion ? nil:.default) {
            var draft=pinDraft
            draft.swapAt(n,n+delta)
            pinDraft=draft
        }
    }

    private func pinCard(_ item:Item)->some View {
        VStack(alignment:.leading,spacing:5) {
            Color.clear.aspectRatio(1,contentMode:.fit).overlay {
                GeometryReader { g in
                    BellArtwork(model:model,item:item,size:g.size.width,round:item.kind == .artist)
                        .shadow(color:.black.opacity(0.15),radius:5,y:1)
                }
            }
            BellCatalogCaption(title:item.title,subtitle:"",compact:true)
        }.contentShape(Rectangle())
    }

    private func finish() {
        guard leavingAt == nil else{return}
        guard startsWithPins && !reduceMotion else {finishImmediately();return}
        leavingAt=Date()
        finishTask=Task { @MainActor in
            do {try await Task.sleep(for:.milliseconds(120))} catch {return}
            guard !Task.isCancelled else{return}
            finishImmediately()
        }
    }
    private func finishImmediately() {
        if let finishEditing {finishEditing()} else {dismiss()}
    }
    private func rebasePins() {
        var seen = Set<String>()
        pinDraft = model.pins.filter { seen.insert($0.id).inserted }
        initialPins = pinDraft.map(\.id)
        pinSaveFailed = false
    }

    private func save() async {
        guard let account, account == model.accountEpoch, !saving else { return }
        saving = true
        defer { saving = false }
        if offlineSections {
            let visible = allSections.filter { chosen.contains($0) }
            guard await model.setOfflineLibrarySections(visible,order:allSections) else { return }
            if account == model.accountEpoch { finish() }
            return
        }
        let order = pinDraft.map(\.id)
        if order != initialPins {
            guard await model.editPins(order: order, removing: Set(initialPins).subtracting(order), expectedOrder: initialPins) else {
                if account == model.accountEpoch { pinSaveFailed = true }
                return
            }
            guard account == model.accountEpoch else { return }
            rebasePins()
        }
        let displayed = allSections.filter { chosen.contains($0) }
        if displayed != initialSections || allSections != model.librarySectionOrder.filter({ $0 != .recentlyAdded }) {
            let whole = model.librarySectionOrder
            let position = min(whole.firstIndex(of:.recentlyAdded) ?? 0,allSections.count)
            var merged=allSections
            merged.insert(.recentlyAdded,at:position)
            let visible = displayed + (model.shownLibraryShelves.contains(.recentlyAdded) ? [.recentlyAdded] : [])
            guard await model.setLibrarySections(visible,order:merged) else { return }
        }
        if account == model.accountEpoch { finish() }
    }
}


// LibraryPinEditor.kt:103–133,225–257. One timestamp per editor; late
// asynchronous draft rows compute the current phase rather than depending
// on an animation transaction that ran before they existed.
private struct BellPinWiggle<Content:View>:View {
    let id:String
    let enteredAt:Date
    let leavingAt:Date?
    let running:Bool
    @ViewBuilder let content:()->Content

    private var offset:Double {
        // Kotlin/Java String.hashCode is a signed 32-bit polynomial over UTF-16.
        let hash=id.utf16.reduce(UInt32(0)) { ($0 &* 31) &+ UInt32($1) }
        return Double(hash & 255)/256
    }
    var body:some View {
        TimelineView(.animation(paused:!running)) { tick in
            let elapsed=max(0,tick.date.timeIntervalSince(enteredAt))
            let stopped=leavingAt.map {max(0,tick.date.timeIntervalSince($0))}
            let amplitudeElapsed=leavingAt.map {max(0,$0.timeIntervalSince(enteredAt))} ?? elapsed
            let startAmount=Self.ease(min(1,amplitudeElapsed/0.12))
            let amount=stopped.map { startAmount*(1-Self.ease(min(1,$0/0.12))) } ?? startAmount
            let rotation=running ? 0.8*amount*sin(2*Double.pi*(elapsed/0.28+offset)):0
            content().rotationEffect(.degrees(rotation),anchor:.center)
                .transaction { $0.animation=nil }
        }
    }

    // FastOutSlowInEasing = cubic Bézier (0.4,0,0.2,1); solve X for T.
    private static func ease(_ x:Double)->Double {
        if x<=0 {return 0}
        if x>=1 {return 1}
        var lower=0.0,upper=1.0
        for _ in 0..<12 {
            let t=(lower+upper)/2, u=1-t
            let bx=3*u*u*t*0.4+3*u*t*t*0.2+t*t*t
            if bx<x {lower=t} else {upper=t}
        }
        let t=(lower+upper)/2,u=1-t
        return 3*u*t*t+t*t*t
    }
}

private struct BellPinRemovalBadge:View {
    let visible:Bool
    let reduceMotion:Bool
    let action:()->Void
    @State private var appeared=false
    var body:some View {
        Button(action:action) {
            Image(systemName:"minus").font(.system(size:16))
                .foregroundStyle(.white)
                .frame(width:28,height:28)
                .background(Color(red:134.0/255,green:134.0/255,blue:139.0/255,opacity:204.0/255),in:Circle())
                .contentShape(Circle())
        }.buttonStyle(.plain)
            .accessibilityLabel(String(localized:"Unpin",table:"BellCatalog"))
            .opacity(appeared && visible ? 1 : 0)
            .allowsHitTesting(visible)
            .accessibilityHidden(!visible)
            .onAppear { withAnimation(reduceMotion ? nil : .timingCurve(0.4,0,0.2,1,duration:0.14)) {appeared=true} }
            .animation(reduceMotion ? nil : .timingCurve(0.4,0,0.2,1,duration:0.11),value:visible)
    }
}
