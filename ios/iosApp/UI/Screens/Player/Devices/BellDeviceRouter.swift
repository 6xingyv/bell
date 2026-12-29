// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVFAudio
import AVKit
import MediaPlayer
import Combine
import SwiftUI
import UIKit

/// One actual output control occupies the center of the player. If Bell server
/// destinations exist, the compact server popup owns its route list and the
/// real AVRoutePickerView is inside that popup. Otherwise the center is AVKit.
@MainActor
final class BellPlayerRouteAccessory: UIView, AVRoutePickerViewDelegate {
    private let picker = AVRoutePickerView(frame: .zero)
    private let serverButton = UIButton(type: .system)
    private var openServer: (() -> Void)?
    private var systemPresentation: ((Bool) -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        picker.prioritizesVideoDevices = false
        picker.tintColor = .white
        picker.activeTintColor = .systemBlue
        picker.delegate = self
        addSubview(picker)
        serverButton.setImage(UIImage(systemName: "airplay.audio"), for: .normal)
        // Bell server-routing button uses a native body-sized symbol.
        // Apple MPRouteButton itself remains OS-owned.
        serverButton.setPreferredSymbolConfiguration(.init(font:UIFont.preferredFont(forTextStyle:.body),scale:.large), forImageIn:.normal)
        serverButton.accessibilityLabel = String(localized:"Audio output")
        serverButton.isHidden = true
        serverButton.addAction(UIAction { [weak self] _ in self?.openServer?() }, for: .touchUpInside)
        addSubview(serverButton)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) is unsupported") }

    func configure(showsServerDevices: Bool, serverSelected: Bool, serverName: String?, locale: Locale,
                   onServerDevices: @escaping () -> Void, onSystemPresentation: @escaping (Bool) -> Void) {
        openServer = onServerDevices
        systemPresentation = onSystemPresentation
        let hidden = !showsServerDevices
        if serverButton.isHidden != hidden {
            serverButton.isHidden = hidden
            picker.isHidden = !hidden
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
        serverButton.tintColor = serverSelected ? .systemBlue : .white
        serverButton.isSelected = serverSelected
        serverButton.accessibilityLabel = String(localized:"Audio output",locale:locale)
        serverButton.accessibilityValue = serverSelected ? serverName : nil
    }

    private func fitted(_ view: UIView, proposal: CGSize) -> CGSize {
        let size = view.sizeThatFits(proposal)
        let intrinsic = view.intrinsicContentSize
        func dimension(_ fitting: CGFloat, _ natural: CGFloat) -> CGFloat {
            let value = fitting.isFinite && fitting > 0 ? fitting : natural
            return value.isFinite ? max(44, value) : 44
        }
        return CGSize(width: dimension(size.width, intrinsic.width), height: dimension(size.height, intrinsic.height))
    }
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        // These are icon controls; measure them at their natural size rather
        // than handing a UIView that fills its proposal the entire footer.
        let natural = CGSize(width: 44, height: 44)
        return fitted(serverButton.isHidden ? picker : serverButton, proposal: natural)
    }
    override var intrinsicContentSize: CGSize { sizeThatFits(.zero) }
    override func layoutSubviews() {
        super.layoutSubviews()
        picker.frame = bounds
        serverButton.frame = bounds
    }
    func routePickerViewWillBeginPresentingRoutes(_ routePickerView: AVRoutePickerView) { systemPresentation?(true) }
    func routePickerViewDidEndPresentingRoutes(_ routePickerView: AVRoutePickerView) { systemPresentation?(false) }
}

/// Listening Together is a signed-in Jellyfin account capability. Its
/// entrance must exist while the socket and discovery are still reconnecting.
@MainActor
enum BellDeviceRouteCapabilities {
    static func supportsListening(_ model: BellModel) -> Bool {
        guard case .signedIn(let account) = model.phase else { return false }
        return account.service.caseInsensitiveCompare("Jellyfin") == .orderedSame
    }
}

/// Compact Glasmio OutputPopup metrics, in iOS logical points. The content
/// metrics mirror MusicOutputMenu.kt and the cascading menu's safe viewport.
@MainActor
struct BellDevicePopupGeometry {
    let frame: CGRect
    let opensAbove: Bool
    let rowHeight: CGFloat
    let headerHeight: CGFloat
    let statusHeight: CGFloat
    let groupHeight: CGFloat

    init(model: BellModel, anchor: CGRect, viewport: CGRect, centerHorizontally: Bool, direction: LayoutDirection, locale: Locale) {
        headerHeight = model.displayItem == nil ? 0 : 80
        let n = (model.remote.canDiscover ? max(1,model.remote.outputs.count) : 0) + 2
        rowHeight = min(280, CGFloat(n * 56 - 8))
        statusHeight = model.remote.transferBusy || model.remote.hasConnectionIssue || model.listening.group != nil ? 24 : 0
        groupHeight = BellDeviceRouteCapabilities.supportsListening(model) ? 68 : 0
        let naturalHeight = 20 + headerHeight + rowHeight + statusHeight + groupHeight
        let groupTitle = String(localized:"Listen together",locale:locale) as NSString
        let textWidth = groupTitle.size(withAttributes: [.font: UIFont.systemFont(ofSize: 17)]).width
        let desiredWidth = max(250,BellDeviceRouteCapabilities.supportsListening(model) ? ceil(textWidth) + 104 : 250)
        let width = max(1,min(320,desiredWidth,max(1,viewport.width - 24)))
        let height = max(1,min(480,naturalHeight,viewport.height))
        let availableBelow = viewport.maxY - anchor.maxY
        let availableAbove = anchor.minY - viewport.minY
        opensAbove = availableBelow < height && availableAbove > availableBelow
        let requestedTop = opensAbove ? anchor.maxY - height : anchor.minY
        let top = min(max(viewport.minY, requestedTop), max(viewport.minY, viewport.maxY-height))
        let requestedLeft = centerHorizontally ? viewport.midX-width/2 :
            (direction == .rightToLeft ? anchor.minX : anchor.maxX-width)
        let minLeft=viewport.minX + min(12,max(0,(viewport.width-width)/2))
        let maxLeft=max(minLeft,viewport.maxX-width-min(12,max(0,(viewport.width-width)/2)))
        frame = CGRect(x:min(max(minLeft,requestedLeft),maxLeft), y:top, width:width, height:height)
    }
}

@MainActor
struct BellDevicePopup: View {
    let model: BellModel
    let anchor: CGRect
    let viewport: CGRect
    let centerHorizontally: Bool
    let dismiss: () -> Void
    let onSystemPresentation: (Bool) -> Void
    let onOpenGroups: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.layoutDirection) private var direction
    @Environment(\.locale) private var locale

    var body: some View {
        let layout = BellDevicePopupGeometry(model:model,anchor:anchor,viewport:viewport,
                                             centerHorizontally:centerHorizontally,direction:direction,locale:locale)
        let origin = UnitPoint(x:min(1,max(0,(anchor.midX-layout.frame.minX)/max(1,layout.frame.width))),
                               y:layout.opensAbove ? 1:0)
        ZStack(alignment: .topLeading) {
            Color.clear.contentShape(Rectangle()).onTapGesture(perform:dismiss)
                .accessibilityHidden(true)
            BellDeviceRouter(model:model,onSystemPresentation:onSystemPresentation,onOpenGroups:onOpenGroups)
                .frame(width:layout.frame.width,height:layout.frame.height)
                .bellGlass(RoundedRectangle(cornerRadius:34,style:.continuous))
                .accessibilityElement(children:.contain)
                .accessibilityAction(.escape) { dismiss() }
                .transition(reduced ? .opacity : .scale(scale:0.2,anchor:origin).combined(with:.opacity))
                .position(x:layout.frame.midX,y:layout.frame.midY)
        }
        .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
    }
}

@MainActor
struct BellDeviceRouter: View {
    let model: BellModel
    var onSystemPresentation: (Bool) -> Void = { _ in }
    var onOpenGroups:()->Void = {}
    @Environment(\.locale) private var locale
    @State private var localVolume: CGFloat = 0
    @State private var localPortName = ""
    private func updateLocalPort() {
        localPortName = AVAudioSession.sharedInstance().currentRoute.outputs
            .map(\.portName).filter { !$0.isEmpty }.joined(separator: ", ")
    }
    @State private var editingVolume: Double?
    @State private var refreshing = true

    @State private var volumeStart:Double?
    @State private var volumeOwnerID: String?
    @State private var volumeOwnerEpoch: Int?

    var body: some View {
        playerList
            .environment(\.colorScheme,.dark)
            .onAppear { updateLocalPort() }
            .onReceive(AVAudioSession.sharedInstance().publisher(for:\.outputVolume,options:[.initial,.new]).receive(on:RunLoop.main)) { value in
                if value.isFinite { localVolume=CGFloat(min(1,max(0,value))) }
            }
            .onReceive(NotificationCenter.default.publisher(for:AVAudioSession.routeChangeNotification)) { _ in updateLocalPort() }
            .refreshable { await reload() }
            .task(id: model.accountEpoch) {
                model.setRemoteBrowserVisible(true)
                await reload()
            }
            .onDisappear {
                model.setRemoteBrowserVisible(false)
                onSystemPresentation(false)
            }
            .onChange(of: model.remoteTargetID) { _, _ in clearVolume() }
            .onChange(of: model.accountEpoch) { _, _ in
                clearVolume()
            }

    }

    // Apple owns the physical destination chooser. This compact popup owns
    // the server/listening controls, with one bounded route-list scroll view.
    private var playerList: some View {
        let epoch = model.accountEpoch
        let sourceID = model.remoteTargetID
        let local = sourceID == nil
        let host = UIDevice.current.name.isEmpty
            ? String(localized:"This device",locale:locale)
            : UIDevice.current.name
        let n = (model.remote.canDiscover ? max(1,model.remote.outputs.count) : 0) + 2
        let headerHeight: CGFloat = model.displayItem == nil ? 0 : 80
        let statusHeight: CGFloat = playerStatus == nil ? 0 : 24
        let groupHeight: CGFloat = BellDeviceRouteCapabilities.supportsListening(model) ? 68 : 0
        return GeometryReader { g in
            let available = max(0,g.size.height-20-headerHeight-statusHeight-groupHeight)
            if available < 48 {
                // Very short landscape or an accessibility viewport: one
                // scroll area for the whole content, never two nested ones.
                ScrollView {
                    VStack(spacing:0) {
                        playerTrackHeader
                        playerRoutes(epoch:epoch,sourceID:sourceID,local:local,host:host)
                        playerStatusRow
                        playerGroupRow(epoch:epoch)
                    }.padding(10)
                }.scrollBounceBehavior(.basedOnSize)
            } else {
                VStack(spacing:0) {
                    playerTrackHeader
                    ScrollView {
                        playerRoutes(epoch:epoch,sourceID:sourceID,local:local,host:host)
                    }.scrollBounceBehavior(.basedOnSize).scrollIndicators(.hidden)
                        .frame(height:min(280,CGFloat(n*56-8),available))
                    playerStatusRow
                    playerGroupRow(epoch:epoch)
                }.padding(10).frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
            }
        }.foregroundStyle(.white)
    }

    @ViewBuilder private var playerTrackHeader: some View {
        if let item = model.displayItem {
            HStack(spacing:12) {
                BellTrackArtwork(model:model,item:item,side:60,radius:8)
                VStack(alignment:.leading,spacing:2) {
                    Text(verbatim:item.title).font(.system(size:17,weight:.semibold)).lineLimit(2)
                    if !item.subtitle.isEmpty {
                        Text(verbatim:item.subtitle).font(.system(size:15)).foregroundStyle(.white.opacity(0.65)).lineLimit(1)
                    }
                }
                Spacer(minLength:0)
            }.padding(.horizontal,8).frame(height:80)
        }
    }

    private func playerRoutes(epoch:Int,sourceID:String?,local:Bool,host:String) -> some View {
        VStack(spacing:8) {
            Button { selectLocal(epoch:epoch,sourceID:sourceID) } label: {
                HStack(spacing:10) {
                    Image(systemName:UIDevice.current.userInterfaceIdiom == .pad ? "ipad":"iphone")
                        .font(.system(size:23)).frame(width:23,height:23)
                        .accessibilityHidden(true)
                    Text(verbatim:host).font(.system(size:17,weight:.medium)).lineLimit(1)
                    Spacer(minLength:0)
                    if local { Image(systemName:"checkmark.circle.fill").font(.system(size:20)) }
                }.padding(.horizontal,16).frame(height:48)
                    .foregroundStyle(local ? Color.black:Color.white)
                    .background {
                        GeometryReader { row in
                            ZStack(alignment:.leading) {
                                Color.white.opacity(local ? 0.4:0.12)
                                if local { Color.white.frame(width:row.size.width*localVolume) }
                            }.clipShape(Capsule())
                        }
                    }
            }.buttonStyle(.plain)
                .disabled(model.listening.group != nil || model.remote.transferBusy)
                .accessibilityAddTraits(local ? [.isSelected]:[])
                .overlay {
                    if local { BellLocalRouteVolume().frame(height:48).accessibilityLabel(Text("Volume")) }
                }
            // Native route picker remains an actual independent touch control.
            // The system manages its available AirPlay/headphone destinations.
            HStack(spacing:10) {
                Image(systemName:"airplay.audio").font(.system(size:23)).frame(width:23,height:23)
                    .accessibilityHidden(true)
                VStack(alignment:.leading,spacing:1) {
                    Text("AirPlay and Other Outputs",tableName:"BellSettings").font(.system(size:14)).lineLimit(2)
                    if !localPortName.isEmpty { Text(verbatim:localPortName).font(.caption2).foregroundStyle(.secondary).lineLimit(1) }
                }
                Spacer(minLength:0)
                BellRouteButton(onPresentation:onSystemPresentation).frame(width:44,height:44)
                    .accessibilityLabel(Text("Choose System Audio Output",tableName:"BellSettings"))
            }.padding(.leading,16).padding(.trailing,6).frame(height:48)
                .background(.white.opacity(0.12),in:Capsule())
            if model.remote.canDiscover {
                if model.remote.outputs.isEmpty {
                    if !refreshing { Text("No Other Devices Available",tableName:"BellSettings").font(.footnote).foregroundStyle(.secondary).frame(height:48) }
                }
                ForEach(model.remote.outputs) { device in
                    outputControl(device)
                }
            }
        }
    }

    private var playerStatus: String? {
        if model.remote.transferBusy { return String(localized:"Moving Playback",table:"BellSettings",locale:locale) }
        if model.remote.hasConnectionIssue { return String(localized:"Some server devices couldn’t be updated. Pull down to refresh.",table:"BellSettings",locale:locale) }
        if model.listening.group != nil { return String(localized:"Leave the listening group before switching devices.",table:"BellSettings",locale:locale) }
        return nil
    }
    @ViewBuilder private var playerStatusRow: some View {
        if let playerStatus {
            Text(verbatim:playerStatus).font(.system(size:12)).foregroundStyle(.white.opacity(0.6))
                .lineLimit(2).frame(maxWidth:.infinity,alignment:.leading).frame(height:24)
        }
    }

    @ViewBuilder private func playerGroupRow(epoch:Int) -> some View {
        if BellDeviceRouteCapabilities.supportsListening(model) {
            Rectangle().fill(.white.opacity(0.16)).frame(height:0.5)
                .padding(.horizontal,16).frame(height:20)
                .accessibilityHidden(true).allowsHitTesting(false)
            Button {
                guard model.accountEpoch==epoch,BellDeviceRouteCapabilities.supportsListening(model) else {return}
                onOpenGroups()
            } label: {
                HStack(spacing:10) {
                    Image(systemName:"shareplay").font(.system(size:23)).frame(width:23,height:23)
                        .accessibilityHidden(true)
                    Text("Listen together").font(.system(size:17))
                    Spacer(minLength:0)
                }.padding(.horizontal,16).frame(height:48).contentShape(Rectangle())
            }.buttonStyle(.plain)
        }
    }

    // Resolve each action against the same account and current session snapshot.
    // A row retained while discovery or account changes must not select or move
    // playback to a device which is no longer reachable in that account.
    private func canChangeOutput(epoch: Int, sourceID: String?) -> Bool {
        model.accountEpoch == epoch && model.remoteTargetID == sourceID &&
            model.listening.group == nil && !model.remote.transferBusy
    }

    private func selectLocal(epoch: Int, sourceID: String?) {
        guard sourceID != nil, canChangeOutput(epoch: epoch, sourceID: sourceID) else { return }
        model.selectRemoteDevice(nil)
    }

    private func resolveRemote(id: String, epoch: Int, sourceID: String?) -> RemoteDevice? {
        guard canChangeOutput(epoch: epoch, sourceID: sourceID), model.remote.canDiscover else { return nil }
        return model.remote.outputs.first { $0.id == id }
    }

    private func selectRemote(id: String, epoch: Int, sourceID: String?) {
        guard let current = resolveRemote(id:id,epoch:epoch,sourceID:sourceID),
              id != sourceID || model.canMovePlayback(to:current) else { return }
        model.selectRemoteDevice(current)
    }

    private func volumeDevice(id: String, epoch: Int) -> RemoteDevice? {
        guard resolveRemote(id: id, epoch: epoch, sourceID: id) != nil,
              let current = model.outputDevice, current.id == id, current.canSetVolume,
              current.volume != nil else { return nil }
        return current
    }

    private func outputControl(_ device:RemoteDevice) -> some View {
        let epoch = model.accountEpoch
        let sourceID = model.remoteTargetID
        let active=model.remoteTargetID == device.id
        let writable=active && device.canSetVolume && device.volume != nil &&
            model.listening.group == nil && !model.remote.transferBusy
        let percent=(volumeOwnerID==device.id ? editingVolume : nil) ?? Double(device.volume ?? 0)
        return GeometryReader { geo in
            let width=max(1,geo.size.width)
            ZStack(alignment:.leading) {
                Capsule().fill(Color.white.opacity(active ? (writable ? 0.4 : 1) : 0.12))
                if writable { Rectangle().fill(.white).frame(width:width*min(1,max(0,percent/100))) }
                HStack(spacing:10) {
                    BellRemoteDeviceGlyph(device:device)
                    Text(verbatim:device.name).font(.system(size:17,weight:.medium)).lineLimit(1)
                    Spacer()
                    if active {Image(systemName:"checkmark.circle.fill").font(.system(size:20))}
                }.padding(.horizontal,16).foregroundStyle(active ? Color.black : Color.white)
            }.clipShape(Capsule()).contentShape(Capsule())
             .onTapGesture {
                 selectRemote(id: device.id, epoch: epoch, sourceID: sourceID)
             }
             .simultaneousGesture(DragGesture(minimumDistance:8,coordinateSpace:.global).onChanged { drag in
                 guard writable, abs(drag.translation.width)>abs(drag.translation.height),
                       let current = volumeDevice(id: device.id, epoch: epoch),
                       let startVolume = current.volume else {return}
                 if volumeOwnerID == nil {
                     volumeStart=Double(startVolume);volumeOwnerID=device.id;volumeOwnerEpoch=epoch
                 }
                 guard volumeOwnerID==device.id,volumeOwnerEpoch==epoch else {return}
                 let next=min(100,max(0,(volumeStart ?? 0)+Double(drag.translation.width/width)*100))
                 editingVolume=next
                 model.setRemoteVolume(current,Int(next.rounded()))
             }.onEnded { _ in
                 guard volumeOwnerID==device.id,volumeOwnerEpoch==epoch else {return}
                 defer {clearVolume()}
                 guard writable,let current = volumeDevice(id: device.id, epoch: epoch),let value=editingVolume else {return}
                 model.setRemoteVolume(current,Int(value.rounded()))
             })
             .accessibilityElement(children:.ignore).accessibilityLabel(Text(verbatim:device.name))
             .accessibilityValue(Text(verbatim:writable ? (percent/100).formatted(.percent) : device.client))
             .accessibilityAddTraits(active ? [.isSelected,.isButton] : [.isButton])
             .accessibilityAction { selectRemote(id: device.id, epoch: epoch, sourceID: sourceID) }
             .accessibilityAdjustableAction { direction in
                 guard writable,let selected = volumeDevice(id: device.id, epoch: epoch),
                       let current=selected.volume else {return}
                 switch direction {
                 case .increment:model.setRemoteVolume(selected,min(100,current+5))
                 case .decrement:model.setRemoteVolume(selected,max(0,current-5))
                 @unknown default:break
                 }
             }
        }.frame(height:48)
    }

    private func clearVolume() {
        volumeStart=nil; editingVolume = nil; volumeOwnerID = nil; volumeOwnerEpoch = nil
    }

    private func reload() async {
        refreshing = true
        defer { refreshing = false }
        if model.remote.canDiscover { await model.refreshRemoteDevices() }
        if BellDeviceRouteCapabilities.supportsListening(model) { await model.refreshListening() }
    }
}

struct BellRemoteDeviceGlyph: View {
    let device: RemoteDevice
    var body: some View {
        let known = UIImage(systemName: device.symbol) != nil
        Image(systemName: known ? device.symbol : "laptopcomputer.and.iphone")
            .font(.system(size:23))
            .rotationEffect(.degrees(known ? Double(device.rotation) : 0))
            .frame(width:23,height:23).accessibilityHidden(true)
    }
}

/// System-owned slider. The capsule renders the value observed from AVAudioSession;
/// UIKit retains drag, volume HUD, Bluetooth/AirPlay policy and VoiceOver adjustment.
private struct BellLocalRouteVolume: UIViewRepresentable {
    func makeUIView(context:Context) -> MPVolumeView {
        let view=MPVolumeView(frame:.zero)
        view.showsRouteButton=false
        let transparent=UIGraphicsImageRenderer(size:CGSize(width:1,height:1)).image { _ in }
        view.setMinimumVolumeSliderImage(transparent,for:.normal)
        view.setMaximumVolumeSliderImage(transparent,for:.normal)
        view.setVolumeThumbImage(transparent,for:.normal)
        return view
    }
    func updateUIView(_ view:MPVolumeView,context:Context) {}
}

@MainActor struct BellListeningSheet:View {
    let model:BellModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.locale) private var locale
    @State private var name=""
    @State private var owner:Int?
    @State private var requestedEntry=false
    @State private var requestedLeave:String?
    @FocusState private var editing:Bool
    var body:some View {
        VStack(spacing:0) {
            ZStack(alignment:.trailing) {
                Text("Listen together").font(.headline).padding(.horizontal,44).frame(maxWidth:.infinity)
                Button {dismiss()} label:{Image(systemName:"xmark").font(.system(size:20)).frame(width:44,height:44)}
                    .buttonStyle(.plain).glassEffect(.regular.interactive(),in:Circle()).accessibilityLabel("Close")
            }.padding(.horizontal,16).frame(height:54).offset(y:-5)
            ScrollView {
                VStack(alignment:.leading,spacing:0) {
                    if let active=model.listening.group {
                        heading(active.name)
                        VStack(spacing:0) {
                            ForEach(Array(active.participants.enumerated()),id:\.offset) {index,person in
                                if index>0 {Divider().padding(.leading,60)}
                                HStack(spacing:12) {
                                    Text(verbatim:String(person.prefix(1)).uppercased()).font(.system(size:14,weight:.semibold)).foregroundStyle(.white)
                                        .frame(width:28,height:28).background(Color(red:0.4,green:0.39,blue:0.47),in:Circle())
                                    Text(verbatim:person);Spacer()
                                }.padding(.horizontal,16).frame(minHeight:48)
                            }
                        }.background(Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:16))
                        let groupEpoch=model.listening.confirmationEpoch
                        Button {
                            guard owner==model.accountEpoch,active.id==model.listening.group?.id,groupEpoch != 0,
                                  groupEpoch==model.listening.confirmationEpoch,!model.listening.busy,!model.isEnteringListening else{return}
                            requestedLeave=active.id
                            model.leaveListening(group:active.id,epoch:model.accountEpoch,groupEpoch:groupEpoch)
                        } label:{ row(icon:"rectangle.portrait.and.arrow.right",label:Text("Leave group")) }
                            .buttonStyle(.plain).disabled(model.listening.busy || groupEpoch==0 || model.isEnteringListening)
                            .background(Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:16)).padding(.top,24)
                    } else {
                        VStack(spacing:0) {
                            TextField("Group name",text:$name).focused($editing).padding(.horizontal,16).frame(minHeight:48)
                            Divider().padding(.leading,16)
                            Button {
                                let text=name.trimmingCharacters(in:.whitespacesAndNewlines)
                                guard owner==model.accountEpoch,!text.isEmpty,text.utf16.count<=100,model.canEnterListening else{return}
                                requestedEntry=true
                                editing=false
                                model.createListening(text)
                            } label:{row(icon:"plus",label:Text("Create group"))}.buttonStyle(.plain)
                                .disabled(name.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty ||
                                          name.trimmingCharacters(in:.whitespacesAndNewlines).utf16.count>100 || !model.canEnterListening)
                        }.background(Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:16))
                        Text("Join group").font(.system(size:13)).foregroundStyle(.secondary)
                            .padding(.leading,20).padding(.top,24).padding(.bottom,8)
                        VStack(spacing:0) {
                            if model.listening.groups.isEmpty {
                                Text("No groups available to join").frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,16).frame(minHeight:48)
                            }
                            ForEach(Array(model.listening.groups.enumerated()),id:\.element.id){ index,group in
                                if index>0 {Divider().padding(.leading,60)}
                                Button {
                                    guard owner==model.accountEpoch,model.canEnterListening,
                                          model.listening.groups.contains(where:{$0.id==group.id}) else{return}
                                    requestedEntry=true
                                    editing=false
                                    model.joinListening(group.id)
                                } label:{row(icon:"shareplay",label:Text(verbatim:group.name),subtitle:group.participants.joined(separator:"、"))}
                                    .buttonStyle(.plain).disabled(!model.canEnterListening)
                            }
                        }.background(Color(uiColor:.secondarySystemGroupedBackground),in:RoundedRectangle(cornerRadius:16))
                    }
                    if let notice=model.notice {
                        Text(verbatim:notice).font(.footnote).foregroundStyle(Color.accentColor)
                            .frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,20).padding(.top,12)
                    }
                }.padding(.horizontal,16).padding(.top,8).padding(.bottom,24)
            }.scrollEdgeEffectStyle(.soft,for:.top)
        }.task {
            owner=model.accountEpoch
            if case .signedIn(let account)=model.phase {name=String(localized:"\(account.name)’s group",locale:locale)}
            await model.refreshListening()
        }.onChange(of:model.accountEpoch){_,_ in dismiss()}
        .onChange(of:model.listening.group?.id) { old,new in
            if requestedEntry && old == nil && new != nil { completeEntryIfReady() }
            if let requestedLeave,old==requestedLeave,new==nil { dismiss() }
        }
        .onChange(of:model.isEnteringListening) { _,entering in
            if !entering { completeEntryIfReady() }
        }
        .onChange(of:model.canEnterListening) { _,canEnter in
            if canEnter && model.listening.group==nil { requestedEntry=false }
        }
    }
    private func completeEntryIfReady() {
        guard requestedEntry, !model.isEnteringListening,
              model.listening.group != nil, model.notice == nil else { return }
        requestedEntry=false
        dismiss()
    }
    private func heading(_ text:String)->some View {
        Text(verbatim:text).font(.system(size:13)).foregroundStyle(.secondary).padding(.leading,20).padding(.bottom,8)
    }
    private func row(icon:String,label:Text,subtitle:String="")->some View {
        HStack(spacing:12) {
            Image(systemName:icon).font(.system(size:24)).foregroundStyle(Color.accentColor).frame(width:28)
            VStack(alignment:.leading,spacing:2) {
                label
                if !subtitle.isEmpty {Text(verbatim:subtitle).font(.footnote).foregroundStyle(.secondary)}
            }
            Spacer()
        }.frame(maxWidth:.infinity,minHeight:48,alignment:.leading).padding(.horizontal,16).contentShape(Rectangle())
    }
}
