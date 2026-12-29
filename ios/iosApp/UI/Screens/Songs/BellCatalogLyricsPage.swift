// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

/// AlbumLyricsShare keeps the selected track and one presentation while its excerpt loads.
@MainActor struct BellCatalogLyricsPage:View {
    let model:BellModel
    let item:Item
    let ownerEpoch:Int
    @Environment(\.dismiss) private var dismiss
    @State private var lines:[Lyrics.Line]=[]
    @State private var artwork:UIImage?
    @State private var loading=true
    @State private var emptyMessage:String?
    var body:some View {
        BellLyricShareView(item:item,artwork:artwork,lines:lines,initialID:lines.first?.id ?? "",
                           pending:loading,emptyMessage:emptyMessage)
            .task(id:"\(ownerEpoch)/\(item.id)") {
                guard ownerEpoch==model.accountEpoch else{dismiss();return}
                loading=true;lines=[];emptyMessage=nil
                do {
                    let doc=try await model.catalogLyrics(for:item)
                    guard ownerEpoch==model.accountEpoch && !Task.isCancelled else{return}
                    lines=doc?.lines.filter{!$0.isBackground && !$0.text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty} ?? []
                    if lines.isEmpty { emptyMessage=String(localized:"No lyrics available",table:"BellCatalog") }
                } catch is CancellationError {return} catch {
                    guard ownerEpoch==model.accountEpoch && !Task.isCancelled else{return}
                    emptyMessage=String(localized:"Connection or playback failed. Check the server, network, and audio format.",table:"BellCatalog")
                }
                loading=false
            }
            .task(id:"art/\(ownerEpoch)/\(item.id)") {
                let result=await model.image(for:item,pixels:128)
                if ownerEpoch==model.accountEpoch && !Task.isCancelled {artwork=result}
            }
            .onChange(of:model.accountEpoch){_,epoch in if epoch != ownerEpoch {dismiss()} }
    }
}
