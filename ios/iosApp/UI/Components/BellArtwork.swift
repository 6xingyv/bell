// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import ImageIO

struct BellArtwork: View {
    let model: BellModel
    let item: Item
    let size: CGFloat
    var round = false
    var radius: CGFloat = 9
    var border = true
    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var density
    @State private var displayed: Artwork?

    private struct Key: Equatable {
        let epoch: Int
        let id: String
        let artwork: String?
    }
    private struct Request: Equatable { let key: Key; let pixels: Int }
    private struct Artwork { let key: Key; let image: UIImage }
    private var side: CGFloat { max(0, size.isFinite ? size : 0) }
    private var request: Request {
        let pixels = min(1000, ceil(side * max(1, density)))
        let buckets = [64, 96, 128, 192, 256, 384, 512, 768, 1000]
        return Request(key: Key(epoch: model.accountEpoch, id: item.id, artwork: item.artworkKey),
                       pixels: buckets.first(where: { CGFloat($0) >= pixels }) ?? 1000)
    }

    var body: some View {
        let now = request
        return Group {
            if let displayed, displayed.key == now.key {
                Image(uiImage: displayed.image).resizable().scaledToFill()
            } else {
                ZStack {
                    scheme == .dark ? Color.white.opacity(0.12) : Color(red: 238/255, green: 238/255, blue: 239/255)
                    Image(systemName: item.kind == .artist ? "music.mic" : "music.note")
                        .font(.system(size: max(1, side * 0.38), weight: .medium)).foregroundStyle(scheme == .dark ? Color.white.opacity(0.55) : Color(red: 182/255, green: 182/255, blue: 186/255))
                }
            }
        }
        .frame(width: side, height: side)
        .clipShape(RoundedRectangle(cornerRadius: round ? side / 2 : radius, style: .continuous))
        .overlay { if border { RoundedRectangle(cornerRadius: round ? side / 2 : radius, style: .continuous).strokeBorder(scheme == .dark ? Color.white.opacity(0.12) : Color.black.opacity(0.05), lineWidth: 0.5) } }
        .accessibilityHidden(true)
        .task(id: now) {
            guard side > 0 else { return }
            let loaded = await model.image(for: item, pixels: now.pixels)
            guard !Task.isCancelled, model.accountEpoch == now.key.epoch, let loaded else { return }
            displayed = Artwork(key: now.key, image: loaded)
        }
    }
}
