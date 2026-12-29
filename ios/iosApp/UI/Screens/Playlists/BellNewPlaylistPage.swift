// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import PhotosUI
import SwiftUI

@MainActor struct BellNewPlaylistPage: View {
    let model: BellModel
    let owner: Int
    let seed: Item?
    var additional:[Item]=[]
    let completed: () -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @FocusState private var naming:Bool
    @State private var name = ""
    @State private var canUpload = false
    @State private var photo: PhotosPickerItem?
    @State private var jpeg: Data?
    @State private var preview: UIImage?
    @State private var working = false
    @State private var decoding = false
    @State private var created: Item?
    @State private var problem: String?
    private var clean: String { name.trimmingCharacters(in:.whitespacesAndNewlines) }
    private var ready: Bool { owner == model.accountEpoch && !working && !decoding && !clean.isEmpty && clean.utf16.count <= 256 }
    var body: some View {
        ZStack(alignment:.top) {
            ScrollView {
                VStack(spacing:0) {
                    ZStack {
                        RoundedRectangle(cornerRadius:8).fill(Color(white:scheme == .dark ? 0.15:0.95))
                        if let preview { Image(uiImage:preview).resizable().scaledToFill() }
                        
                        if canUpload {
                            PhotosPicker(selection:$photo,matching:.images) {
                                Image(systemName:"photo").font(.system(size:26)).foregroundStyle(.white)
                                    .frame(width:64,height:64).background(.tint,in:Circle()).shadow(radius:14)
                            }.accessibilityLabel(String(localized:"Choose Playlist Cover",table:"BellCatalog")).disabled(working)
                        } else { Image(systemName:"photo").font(.system(size:26)).foregroundStyle(.white).frame(width:64,height:64).background(.secondary,in:Circle()).accessibilityHidden(true) }
                    }.frame(width:180,height:180).clipShape(RoundedRectangle(cornerRadius:8))
                        .overlay { RoundedRectangle(cornerRadius:8).strokeBorder(.secondary.opacity(0.3),lineWidth:0.5) }
                    TextField(String(localized:"Playlist Title",table:"BellCatalog"),text:$name).focused($naming).font(.system(size:20,weight:.semibold))
                        .multilineTextAlignment(.center).frame(minHeight:40).padding(.top,60)
                        .disabled(working || created != nil).submitLabel(.done).onSubmit { Task { await save() } }
                    Rectangle().fill(.secondary.opacity(0.32)).frame(height:0.5).padding(.top,4)
                    if let problem { Text(problem).font(.footnote).foregroundStyle(.secondary).padding(.top,10) }
                    if created != nil && !working { Button(String(localized:"Keep Playlist Without Cover",table:"BellCatalog")) { completed() }.padding(.top,12) }
                }.padding(.horizontal,16).padding(.top,90).padding(.bottom,24)
            }
            ZStack {
                Text("New Playlist",tableName:"BellCatalog").font(.system(size:17,weight:.semibold)).lineLimit(1).padding(.horizontal,68)
                HStack {
                    Button { if created != nil {completed()} else {dismiss()} } label:{
                        Image(systemName:"xmark").font(.system(size:23)).foregroundStyle(.primary).frame(width:44,height:44)
                    }.buttonStyle(.plain).glassEffect(.regular.interactive(),in:.circle).accessibilityLabel(String(localized:"Close",table:"BellCatalog")).disabled(working)
                    Spacer()
                    Button { Task {await save()} } label:{
                        Image(systemName:"checkmark").font(.system(size:23)).foregroundStyle(.white).frame(width:44,height:44)
                    }.buttonStyle(.plain).glassEffect(.regular.tint(.accentColor).interactive(),in:.circle).accessibilityLabel(String(localized:"Create",table:"BellCatalog")).disabled(!ready)
                }.padding(.horizontal,16)
            }.padding(.top,4)
        }.bellModal(.large, dismissDisabled: working).task(id:owner) {
            naming=true
            let profile = try? await model.accountProfile()
            if !Task.isCancelled, owner == model.accountEpoch { canUpload = profile?.isAdministrator == true }
        }.task(id:photo) {
            guard let photo else { return }
            decoding=true
            defer { if self.photo == photo { decoding=false } }
            guard let data=try? await photo.loadTransferable(type:Data.self), !Task.isCancelled,
                  let converted=await BellPickedCover.encode(data), let image=UIImage(data:converted) else {
                if !Task.isCancelled { problem=String(localized:"Couldn’t Read Playlist Cover",table:"BellCatalog") }; return
            }
            if !Task.isCancelled, owner == model.accountEpoch { jpeg=converted; preview=image; problem=nil }
        }.onChange(of:model.accountEpoch) { _,new in if new != owner { dismiss() } }
         .interactiveDismissDisabled(working)
    }
    private func save() async {
        guard ready else { return }
        working=true; problem=nil
        defer { working=false }
        do {
            let saved: Item
            if let created { saved=created }
            else { saved=try await model.createPlaylist(clean,item:seed,additional:additional); guard owner == model.accountEpoch else { return }; created=saved }
            if canUpload, let jpeg { try await model.setPlaylistCover(saved,jpeg:jpeg) }
            guard owner == model.accountEpoch else { return }
            completed()
        } catch is CancellationError {} catch { if owner == model.accountEpoch { problem=model.message(error) } }
    }
}
