// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import CoreImage

struct BrowseInlineFailure: View {
    let detail: String; let retry: () async -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Label {Text(verbatim:detail)} icon:{Image(systemName:"exclamationmark.circle")}.foregroundStyle(.secondary).font(.subheadline)
            Button(String(localized:"Try Again",table:"BellCatalog")) { Task { await retry() } }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct BellLoadError: View {
    let detail: String
    let retry: @MainActor () async -> Void

    var body: some View {
        ContentUnavailableView(
            label: { Label {Text(verbatim:detail)} icon:{Image(systemName:"exclamationmark.circle")} },
            description: { EmptyView() },
            actions: { Button(String(localized:"Try Again",table:"BellCatalog")) { Task { await retry() } } }
        )
    }
}
