// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVKit
import MediaPlayer
import SwiftUI
import UIKit

func bellTime(_ seconds: TimeInterval) -> String {
    guard seconds.isFinite, seconds >= 0 else { return "–:––" }
    let whole = Int(min(seconds, 864000))
    if whole >= 3600 { return String(format: "%d:%02d:%02d", whole / 3600, whole / 60 % 60, whole % 60) }
    return String(format: "%d:%02d", whole / 60, whole % 60)
}

@MainActor
struct BellPlaybackIcon: View {
    let systemName: String
    let label: LocalizedStringKey
    var pointSize: CGFloat = 20
    var active = false
    var panelStyle = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Group {
                if panelStyle && active {
                    ZStack {
                        Circle().fill(.white.opacity(0.5)).frame(width:40,height:40)
                        Image(systemName:systemName).font(.system(size:pointSize,weight:.semibold))
                            .blendMode(.destinationOut)
                    }.compositingGroup()
                } else if panelStyle {
                    BellVibrantInk(mark:.symbol(systemName),size:pointSize,strength:0.8).frame(width:40,height:40)
                } else {
                    Image(systemName:systemName).font(.system(size:pointSize,weight:.semibold))
                        .foregroundStyle(active ? Color.accentColor : Color.white)
                }
            }
                .frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle())
        }.buttonStyle(.plain).foregroundStyle(active ? Color.accentColor : Color.primary)
            .accessibilityLabel(label).accessibilityAddTraits(active ? [.isSelected] : [])
    }
}

@MainActor
struct BellTrackArtwork: View {
    let model: BellModel
    let item: Item
    let side: CGFloat
    let radius: CGFloat
    var overlap = true
    var animateArtwork = false
    var body: some View {
        ZStack {
            Rectangle().fill(.white.opacity(0.12))
            Image(systemName: "music.note").font(.system(size: max(12, side * 0.26), weight: .medium))
                .foregroundStyle(.secondary)
            // Model loads one display cover per selection. Layout/animation never requests another size.
            // The image value itself (rather than a whole observation-backed view) is
            // the outgoing transition content. Nil/loading never reuses another song's cover.
            ZStack {
                if model.displayArtworkResolved, let cover = model.currentArtworkImage {
                    Image(uiImage:cover).resizable().scaledToFill()
                        .id(ObjectIdentifier(cover)).transition(.opacity)
                }
            }.animation(animateArtwork ? .easeOut(duration:0.10) : nil,
                        value:model.displayArtworkResolved ? model.currentArtworkImage.map { ObjectIdentifier($0) } : nil)
            if overlap, let p = model.displayOverlapProgress, p.isFinite,
               let next = model.displayOverlapItem, next.id != item.id, let image = model.displayOverlapArtwork {
                Image(uiImage: image).resizable().scaledToFill().opacity(Double(min(1, max(0, p))))
            }
        }
        .frame(width: max(1, side), height: max(1, side))
        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous)).accessibilityHidden(true)
    }
}


// Draw accessory and volume glyphs directly. The full player owns its separate UIKit vibrancy plane.
@MainActor
struct BellVibrantInk: View {
    enum Mark: Equatable { case symbol(String), text(String), grip }
    let mark:Mark
    var size:CGFloat=20
    var strength:CGFloat=1
    var body:some View {
        Group {
            switch mark {
            case .grip: Capsule().fill(.white)
            case .symbol(let name): Image(systemName:name).font(.system(size:size,weight:.semibold))
            case .text(let value): Text(verbatim:value).font(.system(size:size)).lineLimit(1)
            }
        }.foregroundStyle(.white.opacity(strength))
    }
}
