// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI

extension BellRichDetail {
    @ViewBuilder func playlistSections(_ value: CatalogDetail) -> some View {
        BellPlaylistHeaderDivider()
        songRows(full:value.tracks,numbered:false)
        albumFooter(value)
    }
}


struct BellPlaylistHeaderDivider: View {
    var body: some View {
        Rectangle().fill(.white.opacity(0.15)).frame(height: 0.5)
            .padding(.horizontal, 20)
            .accessibilityHidden(true).allowsHitTesting(false)
    }
}
