// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI
import ImageIO
import UIKit

struct BellChangeAvatar: View {
    let model: BellModel
    let owner: Int
    @Binding var avatar: UIImage?
    @State private var newAvatar: PhotosPickerItem?
    @State private var errorText: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List {
            BellSettingsSection {
                PhotosPicker(selection: $newAvatar, matching: .images) { Text(bs("Choose Photo")) }.disabled(newAvatar != nil)
                if let errorText { Text(verbatim: errorText).foregroundStyle(.red) }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Change Avatar"))
            .task(id: newAvatar) {
                guard let choice = newAvatar, model.accountEpoch == owner else { return }
                errorText = nil
                do {
                    guard let bytes = try await choice.loadTransferable(type: Data.self), bytes.count <= 24*1024*1024 else {
                        throw BellScreenError.badResponse
                    }
                    let encoded = await Task.detached(priority: .userInitiated) { Self.jpeg(bytes) }.value
                    try Task.checkCancellation()
                    guard model.accountEpoch == owner, let encoded else {
                        if model.accountEpoch == owner { throw BellScreenError.badResponse }
                        return
                    }
                    try await model.updateAccountAvatar(encoded)
                    guard !Task.isCancelled, model.accountEpoch == owner else { return }
                    avatar = UIImage(data: encoded); dismiss()
                } catch is CancellationError {} catch { if owner == model.accountEpoch { errorText = error.localizedDescription } }
                if choice == newAvatar { newAvatar = nil }
            }
    }

    nonisolated private static func jpeg(_ bytes: Data) -> Data? {
        guard let source = CGImageSourceCreateWithData(bytes as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                  kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
                  kCGImageSourceThumbnailMaxPixelSize: 512, kCGImageSourceShouldCacheImmediately: true
              ] as CFDictionary) else { return nil }
        let out = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(out as CFMutableData, "public.jpeg" as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(dest, image, [kCGImageDestinationLossyCompressionQuality: 0.88] as CFDictionary)
        return CGImageDestinationFinalize(dest) ? (out as Data) : nil
    }
}
