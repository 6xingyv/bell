// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

enum QueueSection: Hashable, Sendable { case history, playing, controls, queue, upNext, autoPlay }
enum BellPlayerQueueCellID: Hashable, Sendable {
    case historyTitle, history(String), playing, modes, queueTitle, song(String), add, continuationTitle
    case remoteTitle, empty, remote(displayID:String,occurrence:String?)
}
struct BellPlayerQueuePresentation: Equatable {
    let queue: Queue
    let owner: BellPlaybackContactOwner.Scope
    let groupEpoch: Int64
    let busy: Bool, confirmed: Bool, expanded: Bool, shuffle: Bool
    let repeatMode: Queue.Repeat
    let transition: TransitionMode
    let available: Bool
    let tablet: Bool
    struct Remote:Equatable {
        let entries:[RemoteQueueItem]
        let playingID:String?
    }
    var remote:Remote? = nil
}

@MainActor
struct BellQueueView: View {
    let model: BellModel
    let tablet: Bool
    let onSheet: (Bool) -> Void
    @Environment(\.bellQueueHeaderPlacement) private var playingHeader
    @State private var showHistory = true
    @State private var adding = false
    @State private var purge: PurgeSource?
    private enum Purge: Equatable { case history, upcoming }
    private struct PurgeSource: Equatable {
        let kind: Purge
        let epoch: Int
        let group: String?
        let groupEpoch: Int64
        let queue: Queue.Stamp?
        let occurrence: String?
    }

    var body: some View {
        let visible = BellPlayerQueuePresentation(queue:model.queue, owner:BellPlaybackContactOwner(model).scope,
            groupEpoch:model.listening.confirmationEpoch, busy:model.listening.busy,
            confirmed:model.listening.hasConfirmedQueue, expanded:showHistory, shuffle:model.queueShuffle,
            repeatMode:model.queueRepeat, transition:model.transitionMode.mode,
            available:model.transitionMode.available, tablet:tablet)
        BellQueueCollection(model:model, state:visible, placement:playingHeader) { id,entry in
            AnyView(content(id,entry:entry,state:visible))
        }
        .bellSheet(isPresented:$adding) { BellQueueSearch(model:model) }
        .alert(purge?.kind == .history ? LocalizedStringKey("Clear your listening history?") : LocalizedStringKey("Clear the queue?"),
               isPresented:Binding(get:{purge != nil},set:{if !$0 {purge=nil}}), presenting:purge) { selected in
            Button("Clear",role:.destructive) {
                guard model.remoteTargetID == nil, selected == purgeSource(selected.kind),
                      let stamp=selected.queue else {return}
                model.clearConfirmedQueue(history:selected.kind == .history,stamp:stamp,group:selected.group,
                                          groupEpoch:selected.groupEpoch,occurrence:selected.occurrence)
            }
            Button("Cancel",role:.cancel) {}
        }
        .onChange(of:visible.owner) { _,_ in adding=false; purge=nil }
        .onChange(of:adding) { _,yes in onSheet(yes) }
        .onDisappear { purge=nil; onSheet(false) }
    }

    @ViewBuilder private func content(_ id:BellPlayerQueueCellID,entry:Queue.Entry?,state:BellPlayerQueuePresentation) -> some View {
        switch id {
        case .historyTitle:
            HStack {
                Button { showHistory.toggle() } label:{
                    HStack(spacing:8) {
                        Text("Listening history").font(.headline)
                        Image(systemName:"chevron.forward").font(.system(size:14)).rotationEffect(.degrees(showHistory ? 90:0))
                    }
                }.accessibilityAddTraits(showHistory ? [.isSelected]:[])
                Spacer()
                clearButton(.history)
            }.buttonStyle(.plain).foregroundStyle(.white.opacity(0.65)).frame(minHeight:40)
        case .history:
            if let entry {
                row(entry) {
                    guard active(state),model.queue.history.contains(where:{$0.id==entry.id}) else {return}
                    model.playHistory(entry.id)
                }
            }
        case .modes:
            HStack(spacing:13) {
                mode("shuffle","Shuffle",state.shuffle) { if active(state) {model.toggleShuffle()} }
                mode(state.repeatMode == .one ? "repeat.1":"repeat",state.repeatMode == .one ? "Repeat one":"Repeat all",state.repeatMode != .none) {
                    if active(state) {model.cycleRepeat()}
                }
                mode("infinity","Autoplay",state.queue.autoPlay) {
                    if active(state),model.listening.group == nil {model.setAutoPlay(!model.queue.autoPlay)}
                }.disabled(state.owner.group != nil)
                mode("automix","AutoMix",state.transition == .autoMix) {
                    guard active(state),model.listening.group == nil,model.transitionMode.available else {return}
                    model.setTransition(model.transitionMode.mode == .autoMix ? .gapless:.autoMix,seconds:model.transitionMode.seconds)
                }.disabled(!state.available || state.owner.group != nil)
            }.padding(.bottom,8)
        case .queueTitle:
            HStack {
                Text("Queue").font(.headline); Spacer()
                if state.queue.manualUpcomingCount>0 {clearButton(.upcoming).buttonStyle(.plain)}
            }.frame(minHeight:40).foregroundStyle(.white)
        case .add:
            Button { if active(state) {adding=true} } label:{
                HStack(spacing:12) {
                    Image(systemName:"plus").font(.system(size:24)).foregroundStyle(.white.opacity(0.6)).frame(width:48,height:48)
                        .background(.white.opacity(0.09),in:RoundedRectangle(cornerRadius:4))
                    Text("Add songs to queue").font(.system(size:17)).foregroundStyle(.white.opacity(0.65))
                    Spacer()
                }.frame(minHeight:56).contentShape(Rectangle())
            }.buttonStyle(.plain)
        case .continuationTitle:
            VStack(alignment:.leading,spacing:2) {
                Text(state.queue.station != nil ? LocalizedStringKey("Continue playing") :
                        LocalizedStringKey("Playing Next"))
                    .font(.headline).foregroundStyle(.white)
                if let title=state.queue.station?.title,!title.isEmpty {
                    Text("From \(title)").font(.footnote).foregroundStyle(.white.opacity(0.45))
                }
            }.frame(maxWidth:.infinity,alignment:.leading).padding(.vertical,6)
        case .empty:
            Text("No Upcoming Songs").font(.body).foregroundStyle(.white.opacity(0.45))
                .multilineTextAlignment(.center).frame(maxWidth:.infinity).padding(.vertical,20)
        case .playing, .remoteTitle, .remote:
            EmptyView() // Rendered by the remote route owner.
        case .song:
            if let entry {
                row(entry) {
                    guard active(state), upcoming(entry.id) != nil else {return}
                    model.choose(entryID:entry.id)
                }
                .accessibilityAction(named:Text("Move up")) { if canMove(state) {move(entry.id,by:-1,state:state)} }
                .accessibilityAction(named:Text("Move down")) { if canMove(state) {move(entry.id,by:1,state:state)} }
            }
        }
    }
    private func active(_ state:BellPlayerQueuePresentation)->Bool {
        model.remoteTargetID == nil && state.owner == BellPlaybackContactOwner(model).scope &&
            state.groupEpoch == model.listening.confirmationEpoch
    }
    private func upcoming(_ id:String)->Int? {
        guard let n=model.queue.entries.firstIndex(where:{$0.id==id}),n>=model.upcomingStart else {return nil};return n
    }
    private func canMove(_ state:BellPlayerQueuePresentation)->Bool {
        state.owner.route==nil && (!state.busy && (state.owner.group==nil || state.confirmed)) &&
        state.queue.entries.count-model.upcomingStart >= 2
    }
    private func move(_ id:String,by step:Int,state:BellPlayerQueuePresentation) {
        Task { @MainActor in
            guard active(state),state.queue.stamp==model.queue.stamp,canMove(state),let n=upcoming(id),
                  (model.upcomingStart..<model.queue.entries.count).contains(n+step) else {return}
            await model.move(entryID:id,to:n+step)
        }
    }
    private func purgeSource(_ kind:Purge)->PurgeSource {
        .init(kind:kind,epoch:model.accountEpoch,group:model.listening.group?.id,
              groupEpoch:model.listening.confirmationEpoch,queue:model.queue.stamp,occurrence:model.queue.currentID)
    }
    private func clearButton(_ kind:Purge)->some View {
        Button("Clear") {purge=purgeSource(kind)}
            .disabled(model.remoteTargetID != nil || (model.listening.group != nil && !model.listening.hasConfirmedQueue))
    }
    private func mode(_ symbol:String,_ label:LocalizedStringKey,_ selected:Bool,_ action:@escaping ()->Void) -> some View {
        Button(action:action) {
            ZStack {
                Capsule().fill(Color.white.opacity(selected ? 0.45 : 0.10))
                Group {
                    if symbol == "automix" { Image(_internalSystemName:"automix").renderingMode(.template).font(.callout.weight(.semibold)) }
                    else { Image(systemName:symbol).font(.callout.weight(.semibold)) }
                }.foregroundStyle(.white.opacity(selected ? 1 : 0.65))
                    .blendMode(selected ? .destinationOut : .normal)
            }.compositingGroup().frame(maxWidth:.infinity).frame(height:38)
        }.buttonStyle(.plain).accessibilityLabel(label).accessibilityAddTraits(selected ? [.isSelected] : [])
    }
    private func row(_ entry:Queue.Entry, _ choose:@escaping ()->Void) -> some View {
        Button(action:choose) {
            HStack(spacing:12) {
                BellArtwork(model:model,item:entry.item,size:48,radius:4,border:false)
                VStack(alignment:.leading,spacing:2) {
                    Text(verbatim:entry.item.title).foregroundStyle(.white.opacity(0.85)).font(.body).lineLimit(1)
                    if !entry.item.subtitle.isEmpty { Text(verbatim:entry.item.subtitle).font(.footnote).foregroundStyle(.white.opacity(0.45)).lineLimit(1) }
                }
                Spacer(minLength:4)
            }.padding(.vertical,4).frame(minHeight:56).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
}

/// The player owns the actual metadata/artwork chrome. The collection reserves its
/// playing-header position between the real history and controls. The player moves
/// those views by the signed offset from the history boundary. A track is
/// identified by its queue occurrence, never by album/song ID or row index.
@MainActor
struct BellQueueCollection: UIViewRepresentable {
    @Environment(\.locale) private var locale
    @Environment(\.bellLyricMargins) private var paneMargins
    let model:BellModel
    let state:BellPlayerQueuePresentation
    let placement:BellQueueHeaderPlacement
    let content:(BellPlayerQueueCellID, Queue.Entry?)->AnyView

    func makeCoordinator()->Coordinator { Coordinator(self) }
    func makeUIView(context:Context)->UICollectionView {context.coordinator.install()}
    func updateUIView(_ view:UICollectionView,context:Context) {context.coordinator.update(self,in:view)}

    @MainActor
    private final class AnchorCollection:UICollectionView {
        var didLayout:((UICollectionView)->Void)?
        override func layoutSubviews() {
            super.layoutSubviews()
            didLayout?(self)
        }
    }

    // Native list cells retain swipe/reorder accessories. Their heights must
    // be deterministic for a given width and content-size category: asking
    // UIHostingConfiguration to self-size during the parent's animated bounds
    // change can repeatedly invalidate the compositional layout.
    @MainActor
    private final class StableListCell:UICollectionViewListCell {
        var measureHeight:((CGFloat,UITraitCollection)->CGFloat)?
        override func preferredLayoutAttributesFitting(_ layoutAttributes:UICollectionViewLayoutAttributes)
            -> UICollectionViewLayoutAttributes {
            guard let measureHeight else {return layoutAttributes}
            let attributes=layoutAttributes.copy() as! UICollectionViewLayoutAttributes
            let height=measureHeight(attributes.size.width,traitCollection)
            let scale=max(1,traitCollection.displayScale)
            attributes.size.height=max(1,ceil(height*scale)/scale)
            return attributes
        }
    }

    @MainActor
    final class Coordinator:NSObject, UICollectionViewDelegate {
        typealias Source=UICollectionViewDiffableDataSource<QueueSection,BellPlayerQueueCellID>
        typealias Snapshot=NSDiffableDataSourceSnapshot<QueueSection,BellPlayerQueueCellID>
        private var parent:BellQueueCollection
        private var previous:BellPlayerQueuePresentation?
        private var entries:[BellPlayerQueueCellID:Queue.Entry]=[:]
        private var source:Source?
        private var positionOwner:BellPlaybackContactOwner.Scope?
        private var sectionOrder:[QueueSection]=[]
        private var anchorY:CGFloat?
        private var pendingRelative:CGFloat?
        private var lastOffset:CGFloat?
        private var applying=false
        private var reconciling=false
        private var generation=0
        private var pendingUpdate:BellQueueCollection?
        private var updateScheduled=false
        private var anchorScheduled=false
        private var headerHeight:CGFloat = -1
        private var footerBase:CGFloat = -1
        // Music 24B156 uses the queue controller view's inherited margins
        // (0x1006c9a8c/9b58, 0x100301a90–abc, 0x10030975c–788).
        // The native root disables safe-area and system-minimum expansion
        // (0x1002f2a64/2a84), leaving the view's own UIKit base margins.
        private lazy var baseMargins=UIView().directionalLayoutMargins
        private var contentLeading:CGFloat=0,contentTrailing:CGFloat=0
        private static let historyFooterKind="BellQueueHistoryFooter"

        private final class Receipt {
            let scope:BellPlaybackContactOwner.Scope, groupEpoch:Int64, stamp:Queue.Stamp, id:String
            init(_ state:BellPlayerQueuePresentation,_ stamp:Queue.Stamp,_ id:String) {
                scope=state.owner;groupEpoch=state.groupEpoch;self.stamp=stamp;self.id=id
            }
        }

        init(_ parent:BellQueueCollection) { self.parent=parent }
        func install()->UICollectionView {
            // Music 24B156 uses separators for regular layouts and increased contrast,
            // with a zero-inset list section. Use the public list configuration.
            let layout=UICollectionViewCompositionalLayout { [weak self] index,environment in
                guard let self,self.sectionOrder.indices.contains(index) else {return nil}
                let kind=self.sectionOrder[index]
                if kind == .playing {
                    // The actual metadata stays in parent chrome. Reserve only its measured
                    // height, not a duplicate artwork/title row or list-cell minimum height.
                    let size=NSCollectionLayoutSize(widthDimension:.fractionalWidth(1),
                        heightDimension:.absolute(max(1,self.headerHeight)))
                    let item=NSCollectionLayoutItem(layoutSize:size)
                    let group=NSCollectionLayoutGroup.vertical(layoutSize:size,subitems:[item])
                    return NSCollectionLayoutSection(group:group)
                }
                var config=UICollectionLayoutListConfiguration(appearance:.plain)
                config.showsSeparators=self.parent.state.tablet ||
                    environment.traitCollection.horizontalSizeClass == .regular ||
                    environment.traitCollection.accessibilityContrast == .high
                config.backgroundColor = .clear
                config.headerTopPadding=0
                config.trailingSwipeActionsConfigurationProvider = { [weak self] path in self?.swipe(path) }
                config.itemSeparatorHandler = { [weak self] path,initial in
                    var result=initial
                    result.color = .white.withAlphaComponent(0.1)
                    result.topSeparatorVisibility = .hidden
                    guard let self,let id=self.source?.itemIdentifier(for:path) else {
                        result.bottomSeparatorVisibility = .hidden;return result
                    }
                    switch id {
                    case .history,.song,.remote: break
                    default: result.bottomSeparatorVisibility = .hidden
                    }
                    return result
                }
                let section=NSCollectionLayoutSection.list(using:config,layoutEnvironment:environment)
                section.contentInsets = .zero
                if kind == .history {
                    // Music 24B156 0x1002ef4ac, 0x1002fdcb8–0x1002fdd10:
                    // footer is base10 (20 except regularExtended) plus one device pixel.
                    let height=self.footerBase+1/max(1,environment.traitCollection.displayScale)
                    let size=NSCollectionLayoutSize(widthDimension:.fractionalWidth(1),
                        heightDimension:.absolute(height))
                    section.boundarySupplementaryItems=[NSCollectionLayoutBoundarySupplementaryItem(
                        layoutSize:size,elementKind:Self.historyFooterKind,alignment:.bottom)]
                }
                return section
            }
            let collection:AnchorCollection=AnchorCollection(frame:CGRect.zero,collectionViewLayout:layout)
            collection.backgroundColor = UIColor.clear
            collection.contentInsetAdjustmentBehavior = UIScrollView.ContentInsetAdjustmentBehavior.never
            collection.showsVerticalScrollIndicator=false
            collection.allowsSelection=false
            collection.delegate=self
            collection.selfSizingInvalidation = .disabled
            collection.didLayout={ [weak self] view in self?.scheduleAnchor(in:view) }

            collection.dragInteractionEnabled=true
            let registration=UICollectionView.CellRegistration<StableListCell,BellPlayerQueueCellID> { [weak self] cell,_,id in
                guard let self else {return}
                cell.backgroundConfiguration = .clear()
                cell.insetsLayoutMarginsFromSafeArea=false
                cell.preservesSuperviewLayoutMargins=false
                cell.directionalLayoutMargins=NSDirectionalEdgeInsets(top:0,leading:self.contentLeading,
                    bottom:0,trailing:self.contentTrailing)
                cell.isUserInteractionEnabled=id != .playing
                cell.accessibilityElementsHidden=id == .playing
                let entry=self.entries[id], state=self.parent.state, locale=self.parent.locale
                let leading=self.contentLeading, trailing=self.contentTrailing, header=self.headerHeight
                cell.measureHeight=id == .playing ? nil:{ width,traits in
                    Self.rowHeight(id,entry:entry,state:state,locale:locale,width:width,
                                   leading:leading,trailing:trailing,header:header,traits:traits)
                }
                if id == .playing {
                    cell.contentConfiguration=nil
                } else {
                    let view=self.parent.content(id,self.entries[id])
                    cell.contentConfiguration=UIHostingConfiguration {view}
                        .margins(.vertical,0)
                        .margins(.leading,self.contentLeading).margins(.trailing,self.contentTrailing)
                }
                if case .song=id,self.canReorder(id) {
                    cell.accessories = [.reorder(displayed:.always,options:.init(
                        isHidden:nil,reservedLayoutWidth:.custom(28),tintColor:nil,showsVerticalSeparator:nil))]
                } else {cell.accessories=[]}
            }
            source=Source(collectionView:collection) { collection,path,id in
                collection.dequeueConfiguredReusableCell(using:registration,for:path,item:id)
            }
            let footerRegistration=UICollectionView.SupplementaryRegistration<UICollectionReusableView>(
                elementKind:Self.historyFooterKind) { view,_,_ in
                    view.backgroundColor = .clear
                    view.isAccessibilityElement=false
                }
            source?.supplementaryViewProvider = { collection,kind,path in
                guard kind==Self.historyFooterKind else {return nil}
                return collection.dequeueConfiguredReusableSupplementary(using:footerRegistration,for:path)
            }
            source?.reorderingHandlers.canReorderItem = { [weak self] id in self?.canReorder(id) == true }
            source?.reorderingHandlers.didReorder = { [weak self,weak collection] transaction in
                guard let self,let collection else {return}
                self.reorder(from:transaction.initialSnapshot,to:transaction.finalSnapshot,in:collection)
            }
            return collection
        }

        private static func rowHeight(_ id:BellPlayerQueueCellID,entry:Queue.Entry?,
                                      state:BellPlayerQueuePresentation,locale:Locale,width:CGFloat,
                                      leading:CGFloat,trailing:CGFloat,header:CGFloat,
                                      traits:UITraitCollection)->CGFloat {
            let available=max(1,(width.isFinite ? width:0)-leading-trailing)
            let body=UIFont.preferredFont(forTextStyle:.body,compatibleWith:traits)
            let footnote=UIFont.preferredFont(forTextStyle:.footnote,compatibleWith:traits)
            let headline=UIFont.preferredFont(forTextStyle:.headline,compatibleWith:traits)
            func textHeight(_ text:String,_ font:UIFont,_ space:CGFloat)->CGFloat {
                guard !text.isEmpty else{return 0}
                return ceil((text as NSString).boundingRect(
                    with:CGSize(width:max(1,space),height:.greatestFiniteMagnitude),
                    options:[.usesLineFragmentOrigin,.usesFontLeading],
                    attributes:[.font:font],context:nil).height)
            }
            switch id {
            case .playing:return max(1,header)
            case .history,.song,.remote:
                let subtitle=entry?.item.subtitle.isEmpty == false ? footnote.lineHeight+2:0
                return max(56,body.lineHeight+subtitle+8)
            case .modes:return 46
            case .add:return 56
            case .historyTitle,.queueTitle:
                let history=id == .historyTitle
                let label=history ? String(localized:"Listening history",locale:locale):String(localized:"Queue",locale:locale)
                let clearWidth=(String(localized:"Clear",locale:locale) as NSString).size(withAttributes:[.font:body]).width
                return max(40,body.lineHeight,textHeight(label,headline,available-clearWidth-(history ? 38:16)))
            case .remoteTitle:
                return max(40,textHeight(String(localized:"Playing Next",locale:locale),headline,available))
            case .continuationTitle:
                let label=state.queue.station != nil ? String(localized:"Continue playing",locale:locale):String(localized:"Playing Next",locale:locale)
                let detail=state.queue.station?.title ?? ""
                let subtitle=detail.isEmpty ? 0:textHeight(String(localized:"From \(detail)",locale:locale),footnote,available)+2
                return textHeight(label,headline,available)+subtitle+12
            case .empty:
                return textHeight(String(localized:"No Upcoming Songs",locale:locale),body,available)+40
            }
        }

        // SwiftUI may supply a new representable value while UIKit is in
        // layoutSubviews (notably PlayerSceneController's property animator).
        // Coalesce to the latest value and mutate the snapshot outside that pass.
        func update(_ next:BellQueueCollection,in collection:UICollectionView) {
            pendingUpdate=next
            scheduleUpdate(in:collection)
        }
        private func scheduleUpdate(in collection:UICollectionView) {
            guard !updateScheduled,!applying,pendingUpdate != nil else{return}
            updateScheduled=true
            DispatchQueue.main.async { [weak self,weak collection] in
                guard let self,let collection else{return}
                self.updateScheduled=false
                guard !self.applying,let next=self.pendingUpdate else{return}
                self.pendingUpdate=nil
                self.applyUpdate(next,in:collection)
            }
        }
        private func applyUpdate(_ next:BellQueueCollection,in collection:UICollectionView) {
            parent=next
            let state=next.state
            let nextHeight=next.placement.height.isFinite ? max(0,next.placement.height):0
            let nextFooter=next.placement.historyFooterBase.isFinite ? max(0,next.placement.historyFooterBase):20
            let leading=max(baseMargins.leading,next.paneMargins.leading.isFinite ? next.paneMargins.leading:0)
            let trailing=max(baseMargins.trailing,next.paneMargins.trailing.isFinite ? next.paneMargins.trailing:0)
            let geometryChanged=nextHeight != headerHeight || nextFooter != footerBase ||
                leading != contentLeading || trailing != contentTrailing
            guard let source,state != previous || geometryChanged else {
                scheduleAnchor(in:collection);return
            }
            let old=previous
            let changedOwner=positionOwner != state.owner
            if changedOwner {
                positionOwner=state.owner;anchorY=nil;pendingRelative=0;lastOffset=nil
            } else if !applying,let anchorY {
                pendingRelative=collection.contentOffset.y-anchorY
            }
            headerHeight=nextHeight;footerBase=nextFooter
            contentLeading=leading;contentTrailing=trailing
            previous=state;applying=true;generation &+= 1
            let updateGeneration=generation
            let q=state.queue
            let start=(q.entries.firstIndex(where:{$0.id==q.currentID}) ?? -1)+1
            let manualEnd=start+min(max(0,q.manualUpcomingCount),q.entries.count-start)
            var snap=Snapshot(), lookup:[BellPlayerQueueCellID:Queue.Entry]=[:]
            func tracks(_ rows:ArraySlice<Queue.Entry>,section:QueueSection,historical:Bool) {
                var ids:[BellPlayerQueueCellID]=[]
                for entry in rows {
                    let id:BellPlayerQueueCellID=historical ? .history(entry.id):.song(entry.id)
                    guard lookup[id]==nil else {continue}
                    lookup[id]=entry;ids.append(id)
                }
                snap.appendItems(ids,toSection:section)
            }
            func playingHeader() {
                if headerHeight>0 {snap.appendSections([.playing]);snap.appendItems([.playing],toSection:.playing)}
            }
            if let remote=state.remote,state.owner.route != nil {
                playingHeader()
                let from=remote.playingID.flatMap { id in remote.entries.firstIndex(where:{$0.entryID==id}) }.map{$0+1} ?? 0
                var ids:[BellPlayerQueueCellID]=[]
                for entry in remote.entries.dropFirst(from) {
                    guard let item=entry.item else {continue}
                    let id=BellPlayerQueueCellID.remote(displayID:entry.id,occurrence:entry.entryID)
                    guard lookup[id]==nil else {continue}
                    lookup[id]=Queue.Entry(id:entry.id,item:item);ids.append(id)
                }
                snap.appendSections([.upNext]);snap.appendItems([.remoteTitle],toSection:.upNext)
                snap.appendItems(ids.isEmpty ? [.empty]:ids,toSection:.upNext)
            } else if state.owner.route == nil {
                if !q.history.isEmpty {
                    snap.appendSections([.history]);snap.appendItems([.historyTitle],toSection:.history)
                    if state.expanded {tracks(q.history[...],section:.history,historical:true)}
                }
                playingHeader()
                snap.appendSections([.controls]);snap.appendItems([.modes],toSection:.controls)
                if start<manualEnd || start==q.entries.count {
                    snap.appendSections([.queue]);snap.appendItems([.queueTitle],toSection:.queue)
                    tracks(q.entries[start..<manualEnd],section:.queue,historical:false)
                    snap.appendItems([.add],toSection:.queue)
                }
                if manualEnd<q.entries.count || q.autoPlay || q.station != nil {
                    // Bell exposes an explicit queue plus one continuation,
                    // not Music's private MPC response/remaining-range model.
                    let target:QueueSection=q.autoPlay && q.station==nil && start<manualEnd ? .autoPlay:.upNext
                    snap.appendSections([target]);snap.appendItems([.continuationTitle],toSection:target)
                    tracks(q.entries[manualEnd...],section:target,historical:false)
                    if start==manualEnd && start<q.entries.count {snap.appendItems([.add],toSection:target)}
                } else if start==q.entries.count && state.repeatMode == .none {
                    snap.appendSections([.upNext]);snap.appendItems([.empty],toSection:.upNext)
                }
            }
            entries=lookup
            if old != nil {
                let existing=Set(source.snapshot().itemIdentifiers)
                snap.reconfigureItems(snap.itemIdentifiers.filter {existing.contains($0)})
            }
            let sameSections=sectionOrder==snap.sectionIdentifiers
            sectionOrder=snap.sectionIdentifiers
            if geometryChanged && sameSections {collection.collectionViewLayout.invalidateLayout()}
            source.apply(snap,animatingDifferences:false) { [weak self, weak collection] in
                guard let self,let collection,self.generation==updateGeneration,
                      self.parent.state.owner==state.owner else {return}
                self.applying=false
                collection.setNeedsLayout()
                self.scheduleUpdate(in:collection)
                self.scheduleAnchor(in:collection)
            }
        }

        // Native Music chooses history footer.frame.maxY as the playing/Up Next
        // anchor (0x1002f85dc–0x1002f86cc). Its initial contentOffset equals that
        // anchor (0x1002f88a0–0x1002f88ec), with a bottom inset to make even a
        // short queue reachable (0x1002f82a0–0x1002f8314).
        // Never change the scroll view's insets/offset or notify the parent
        // inside the visible-cells/layout callback. One deferred reconciliation
        // observes the final measured footer and the latest viewport.
        private func scheduleAnchor(in collection:UICollectionView) {
            guard !anchorScheduled,!applying else{return}
            anchorScheduled=true
            DispatchQueue.main.async { [weak self,weak collection] in
                guard let self,let collection else{return}
                self.anchorScheduled=false
                guard self.pendingUpdate == nil,!self.applying else{return}
                self.reconcileAnchor(in:collection)
            }
        }
        private func reconcileAnchor(in collection:UICollectionView) {
            guard !applying,!reconciling,positionOwner==parent.state.owner,
                  collection.bounds.height>0 else {return}
            let boundary:CGFloat
            if let section=sectionOrder.firstIndex(of:.history) {
                guard let attributes=collection.collectionViewLayout.layoutAttributesForSupplementaryView(
                    ofKind:Self.historyFooterKind,at:IndexPath(item:0,section:section)) else {return}
                boundary=attributes.frame.maxY
            } else {boundary=0}
            let fullHeight=collection.collectionViewLayout.collectionViewContentSize.height
            guard boundary.isFinite,fullHeight.isFinite else {return}
            reconciling=true
            defer {reconciling=false}
            let prior=anchorY
            let relative=pendingRelative ?? prior.map {collection.contentOffset.y-$0}
            anchorY=boundary
            let inset=max(0,collection.bounds.height-(fullHeight-boundary))
            if abs(collection.contentInset.bottom-inset)>0.25 {
                collection.contentInset=UIEdgeInsets(top:0,left:0,bottom:inset,right:0)
            }
            let reanchored = !collection.isDragging && !collection.isDecelerating &&
                (prior == nil || pendingRelative != nil || abs((prior ?? boundary)-boundary)>0.25)
            if reanchored {
                // Pin the default boundary, or keep the user's signed distance from it
                // if new history arrives or measured row sizes change.
                let highest=max(0,fullHeight+inset-collection.bounds.height)
                let target=min(highest,max(0,boundary+(relative ?? 0)))
                if abs(collection.contentOffset.y-target)>0.25 {
                    collection.setContentOffset(CGPoint(x:0,y:target),animated:false)
                }
                pendingRelative=nil
            } else if collection.isDragging || collection.isDecelerating {
                pendingRelative=nil
            }
            publishOffset(collection)
            if reanchored {parent.placement.onSettled()}
        }

        func scrollViewDidScroll(_ scrollView:UIScrollView) {
            guard let collection=scrollView as? UICollectionView,!applying,!reconciling else {return}
            publishOffset(collection)
        }

        func scrollViewDidEndDragging(_ scrollView:UIScrollView,willDecelerate decelerate:Bool) {
            if !decelerate {parent.placement.onSettled()}
        }
        func scrollViewDidEndDecelerating(_ scrollView:UIScrollView) {parent.placement.onSettled()}
        func scrollViewDidEndScrollingAnimation(_ scrollView:UIScrollView) {parent.placement.onSettled()}

        private func publishOffset(_ collection:UICollectionView) {
            guard let anchorY,positionOwner==parent.state.owner else {return}
            // Music 24B156 0x1002f023c–0x1002f024c forwards this exact signed delta
            // to its parent controls layout. Positive reveals history above metadata;
            // negative moves metadata up with the rest of the queue.
            let offset=headerHeight>0 ? anchorY-collection.contentOffset.y:0
            guard offset.isFinite,lastOffset != offset else {return}
            lastOffset=offset
            parent.placement.onOffset(offset)
        }

        private func editable(_ receipt:Receipt)->Bool {
            let m=parent.model
            return receipt.scope==BellPlaybackContactOwner(m).scope && m.remoteTargetID==nil &&
                receipt.stamp==m.queue.stamp && receipt.groupEpoch==m.listening.confirmationEpoch &&
                (m.listening.group==nil || (m.listening.hasConfirmedQueue && !m.listening.busy))
        }
        private func upcomingIndex(_ id:String)->Int? {
            let m=parent.model
            guard let n=m.queue.entries.firstIndex(where:{$0.id==id}),n>=m.upcomingStart else {return nil};return n
        }
        private func receipt(_ path:IndexPath)->Receipt? {
            guard case let .song(id)?=source?.itemIdentifier(for:path),let stamp=parent.state.queue.stamp else {return nil}
            let r=Receipt(parent.state,stamp,id)
            guard editable(r),upcomingIndex(id) != nil else {return nil};return r
        }
        private func swipe(_ path:IndexPath)->UISwipeActionsConfiguration? {
            guard let r=receipt(path) else {return nil}
            let action=UIContextualAction(style:.destructive,title:String(localized:"Remove",locale:parent.locale)) { [weak self] _,_,done in
                guard let self,self.editable(r),let n=self.upcomingIndex(r.id) else {done(false);return}
                let entry=self.parent.model.queue.entries[n]
                done(true)
                Task { @MainActor [weak self] in
                    guard let self,self.editable(r),self.upcomingIndex(r.id) != nil else {return}
                    await self.parent.model.remove(entry)
                }
            }
            action.image=UIImage(systemName:"trash")
            return UISwipeActionsConfiguration(actions:[action])
        }
        private func canReorder(_ cell:BellPlayerQueueCellID)->Bool {
            guard case let .song(id)=cell,let stamp=parent.state.queue.stamp else {return false}
            return !parent.state.busy && editable(Receipt(parent.state,stamp,id)) && upcomingIndex(id) != nil &&
                parent.model.queue.entries.count-parent.model.upcomingStart>=2
        }

        private func reorder(from before:Snapshot,to after:Snapshot,in collection:UICollectionView) {
            // UIKit already moved its snapshot. Commit only a single true occurrence move
            // in the current owner/generation, then reconcile against authoritative queue.
            func restore() {previous=nil;update(pendingUpdate ?? parent,in:collection)}
            func songs(_ snapshot:Snapshot)->[String] {
                snapshot.itemIdentifiers.compactMap {if case let .song(id)=$0 {return id};return nil}
            }
            let old=songs(before),new=songs(after),m=parent.model
            let actual=Array(m.queue.entries.dropFirst(m.upcomingStart)).map(\.id)
            guard old==actual,old.count==new.count,Set(old)==Set(new),
                  before.sectionIdentifiers==after.sectionIdentifiers,
                  let stamp=parent.state.queue.stamp else {restore();return}
            let difference=new.difference(from:old).inferringMoves()
            guard difference.count==2,
                  let change=difference.first(where:{ if case .remove=$0 {return true};return false }),
                  case let .remove(_,id,destination?)=change,
                  canReorder(.song(id)) else {restore();return}
            let receipt=Receipt(parent.state,stamp,id)
            let index=m.upcomingStart+destination
            // Rebuild the section headers as well; UIKit may have moved a track across
            // the manual/continuation boundary. The model alone decides that boundary.
            Task { @MainActor [weak self,weak collection] in
                guard let self,let collection else {return}
                if self.editable(receipt),self.upcomingIndex(id) != nil,
                   (self.parent.model.upcomingStart..<self.parent.model.queue.entries.count).contains(index) {
                    await self.parent.model.move(entryID:id,to:index)
                }
                self.previous=nil;self.update(self.pendingUpdate ?? self.parent,in:collection)
            }
        }
    }
}

@MainActor
private struct BellQueueSearch: View {
    let model: BellModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var selected=Set<String>()
    @State private var writing:Task<Void,Never>?
    @State private var failed:String?
    private var songs:[Item] {
        if case .loaded(let list)=model.shelf[.songs] {return list.filter { $0.kind == .track }}
        return []
    }
    var body:some View {
        VStack(alignment:.leading,spacing:0) {
            Text("Add songs to queue").font(.system(size:22,weight:.bold)).padding(.bottom,20)
            TextField("Search library",text:$query).textFieldStyle(.roundedBorder)
            ScrollView {
                LazyVStack(alignment:.leading,spacing:0) {
                switch model.shelf[.songs] ?? .idle {
                case .idle,.loading:EmptyView()
                case .failed(let error):BellLoadError(detail:error) {await model.load(.songs,refresh:true)}
                case .loaded:
                    let needle=query.trimmingCharacters(in:.whitespacesAndNewlines)
                    let rows=songs.filter {needle.isEmpty || $0.title.localizedCaseInsensitiveContains(needle) || $0.subtitle.localizedCaseInsensitiveContains(needle)}
                    ForEach(rows) { item in
                        Button { if selected.contains(item.id) {selected.remove(item.id)} else {selected.insert(item.id)} } label:{
                            HStack(spacing:12) {
                                BellArtwork(model:model,item:item,size:44,radius:5)
                                VStack(alignment:.leading,spacing:1) {
                                    Text(verbatim:item.title).font(.system(size:17)).lineLimit(1)
                                    Text(verbatim:item.subtitle).font(.system(size:13)).foregroundStyle(.secondary).lineLimit(1)
                                }
                                Spacer();Image(systemName:selected.contains(item.id) ? "checkmark" : "plus")
                                    .font(.system(size:20)).foregroundStyle(Color.accentColor)
                            }.frame(minHeight:56).contentShape(Rectangle())
                        }.buttonStyle(.plain).disabled(writing != nil || !model.canQueue(item))
                         .accessibilityAddTraits(selected.contains(item.id) ? [.isSelected] : [])
                    }
                }
                }
            }.frame(maxHeight:400)
            if let failed {Text(verbatim:failed).font(.footnote).foregroundStyle(.secondary)}
            Button {submit()} label:{
                Text("Add \(selected.count) songs").frame(maxWidth:.infinity)
            }.buttonStyle(.glassProminent).disabled(selected.isEmpty || writing != nil).padding(.top,16)
            Spacer(minLength:0)
        }.padding(.horizontal,20).padding(.bottom,24).padding(.top,12).bellModal(.large)
         .task(id:model.accountEpoch) {await model.load(.songs)}
         .onChange(of:model.accountEpoch) { _,_ in writing?.cancel();dismiss() }
         .onDisappear {writing?.cancel()}
    }
    private func submit() {
        let scope=BellPlaybackContactOwner(model).scope, batch=songs.filter{selected.contains($0.id)}
        guard writing==nil,!batch.isEmpty else {return}
        failed=nil
        writing=Task { @MainActor in
            defer {writing=nil}
            do {
                for item in batch {
                    try Task.checkCancellation()
                    guard scope==BellPlaybackContactOwner(model).scope else {throw CancellationError()}
                    try await model.enqueueChecked(item,next:false)
                    guard !Task.isCancelled,scope==BellPlaybackContactOwner(model).scope else {throw CancellationError()}
                    selected.remove(item.id)
                }
                dismiss()
            } catch is CancellationError {} catch {
                if !Task.isCancelled && scope==BellPlaybackContactOwner(model).scope {failed=model.message(error)}
            }
        }
    }
}


