// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import ImageIO

// Only the pixel decode crosses to a utility executor. Request sharing, cancellation
// and the session fence remain with the BellModel that owns the artwork cache.
enum BellArtworkDecoder {
    struct Payload: @unchecked Sendable { let image: CGImage }

    nonisolated static func decode(_ data: Data, limit: Int) -> Payload? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: limit,
                kCGImageSourceShouldCacheImmediately: true
              ] as CFDictionary) else { return nil }
        return Payload(image: image)
    }
}
