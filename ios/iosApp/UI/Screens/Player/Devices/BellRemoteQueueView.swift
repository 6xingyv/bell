// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

@MainActor
struct BellRemoteQueueView: View {
    let model:BellModel
    let device:RemoteDevice
    let tablet:Bool
    @Environment(\.bellQueueHeaderPlacement) private var playingHeader

    var body:some View {
        let owner=BellPlaybackContactOwner(model).scope
        if let current=model.outputDevice,current.id==device.id,owner.route==current.id {
            // A receiver supplies its own ordered display rows and may omit
            // occurrence IDs. Never substitute the local player's queue.
            let state=BellPlayerQueuePresentation(queue:.empty,owner:owner,groupEpoch:model.listening.confirmationEpoch,
                busy:model.listening.busy,confirmed:false,expanded:false,shuffle:false,repeatMode:.none,
                transition:.gapless,available:false,tablet:tablet,
                remote:.init(entries:current.queue,playingID:current.playingEntryID))
            BellQueueCollection(model:model,state:state,placement:playingHeader) { id,entry in
                if id == .remoteTitle {
                    return AnyView(Text("Playing Next").font(.headline).foregroundStyle(.white)
                        .frame(maxWidth:.infinity,alignment:.leading).frame(minHeight:40))
                }
                if id == .empty {
                    return AnyView(Text("No Upcoming Songs").font(.body).foregroundStyle(.white.opacity(0.45))
                        .multilineTextAlignment(.center).frame(maxWidth:.infinity).padding(.vertical,20))
                }
                guard case let .remote(rowID,occurrence)=id,let item=entry?.item else {return AnyView(EmptyView())}
                return AnyView(Button {
                    guard owner==BellPlaybackContactOwner(model).scope,owner.group==nil,
                          owner.route==current.id,let occurrence,let live=model.outputDevice,live.id==current.id,
                          live.queue.contains(where:{$0.id==rowID && $0.entryID==occurrence && $0.item?.id==item.id}) else {return}
                    model.choose(entryID:occurrence)
                } label:{
                    HStack(spacing:12) {
                        BellArtwork(model:model,item:item,size:48,radius:4,border:false)
                        VStack(alignment:.leading,spacing:2) {
                            Text(verbatim:item.title).font(.body).foregroundStyle(.white.opacity(0.85)).lineLimit(1)
                            if !item.subtitle.isEmpty {
                                Text(verbatim:item.subtitle).font(.footnote).foregroundStyle(.white.opacity(0.45)).lineLimit(1)
                            }
                        }
                        Spacer(minLength:0)
                    }.padding(.vertical,4).frame(minHeight:56).contentShape(Rectangle())
                }.buttonStyle(.plain).disabled(occurrence==nil || owner.group != nil))
            }
        }
    }
}
