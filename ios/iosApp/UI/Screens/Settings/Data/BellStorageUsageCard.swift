// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellStorageUsageCard: View {
    let usage: StorageUsage
    private struct Entry: Identifiable { let id: String; let bytes: Int64; let color: Color }
    private var entries: [Entry] {
        [.init(id: bs("Downloaded Music"), bytes: max(0, usage.audio), color: .init(red: 1, green: 59/255, blue: 48/255)),
         .init(id: bs("Cached Streaming Music"), bytes: max(0, usage.streaming), color: .init(red: 1, green: 143/255, blue: 31/255)),
         .init(id: bs("Cached Artwork"), bytes: max(0, usage.artwork), color: .init(red: 1, green: 204/255, blue: 0)),
         .init(id: bs("Other"), bytes: max(0, usage.incomplete), color: .init(red: 52/255, green: 199/255, blue: 89/255))]
    }
    var body: some View {
        let total = entries.reduce(0.0) { $0 + Double($1.bytes) }
        let totalBytes = entries.reduce(Int64(0)) { sum, entry in
            let next = sum.addingReportingOverflow(entry.bytes)
            return next.overflow ? Int64.max : next.partialValue
        }
        VStack(alignment: .leading, spacing: 0) {
            LabeledContent(bs("Bell"),value:String(format:bs("%@ used"),ByteCountFormatter.string(fromByteCount:totalBytes,countStyle:.file)))
            Spacer().frame(height:16)
            GeometryReader { geometry in
                let active = entries.filter { $0.bytes > 0 }
                let width = max(0, geometry.size.width-CGFloat(max(0,active.count-1)))
                HStack(spacing:1) {
                    ForEach(active) { entry in
                        entry.color.frame(width: total > 0 ? width*CGFloat(Double(entry.bytes)/total) : 0)
                    }
                }.frame(maxWidth:.infinity,alignment:.leading)
                 .background(Color(uiColor:.systemGray5))
            }.frame(height:22).clipShape(.rect(cornerRadius:4)).accessibilityHidden(true)
            Spacer().frame(height:10)
            BellStorageLegendLayout {
                ForEach(entries) { entry in
                    HStack(spacing:4) {
                        Circle().fill(entry.color).frame(width:8,height:8)
                        Text(verbatim:entry.id).font(.system(size:13)).foregroundStyle(.primary)
                    }.accessibilityElement(children:.combine)
                     .accessibilityValue(ByteCountFormatter.string(fromByteCount:entry.bytes,countStyle:.file))
                }
            }
        }.padding(16)
    }
}


// Android FlowRow: natural single-line legend items, ordered left to right,
// wrap only at the actual available width, 8 horizontal / 7 vertical.
private struct BellStorageLegendLayout:Layout {
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) -> CGSize {
        positions(width:proposal.width ?? .greatestFiniteMagnitude,subviews:subviews).size
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()) {
        let layout=positions(width:bounds.width,subviews:subviews)
        for (view,frame) in zip(subviews,layout.frames) {
            view.place(at:CGPoint(x:bounds.minX+frame.minX,y:bounds.minY+frame.minY),anchor:.topLeading,
                       proposal:.init(width:frame.width,height:frame.height))
        }
    }
    private func positions(width:CGFloat,subviews:Subviews)->(size:CGSize,frames:[CGRect]) {
        var frames:[CGRect]=[], x:CGFloat=0, y:CGFloat=0, line:CGFloat=0, maxX:CGFloat=0
        for view in subviews {
            let natural=view.sizeThatFits(.unspecified)
            let size=view.sizeThatFits(.init(width:min(width,natural.width),height:nil))
            if x>0 && x+size.width>width { x=0;y+=line+7;line=0 }
            frames.append(CGRect(x:x,y:y,width:size.width,height:size.height));maxX=max(maxX,x+size.width)
            x+=size.width+8;line=max(line,size.height)
        }
        return (CGSize(width:maxX,height:y+line),frames)
    }
}
