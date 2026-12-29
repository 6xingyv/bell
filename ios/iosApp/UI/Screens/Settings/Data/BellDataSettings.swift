// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio

struct BellDataSettings: View {
    let model: BellModel
    private enum CacheKind: String { case stream, artwork }
    @State private var clearTarget: BellConfirmationTarget?
    @State private var clearing = false
    private struct StorageScope: Equatable {
        let account: Int
        let revision: UInt64
    }
    private var storageScope: StorageScope { .init(account: model.accountEpoch, revision: model.offlineRevision) }
    var body: some View {
        List {
            BellSettingsSection {
                if let failure = model.offlineFailure {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(verbatim: failure).font(.footnote).foregroundStyle(.secondary)
                        Button(bs("Retry Storage Refresh"), systemImage: "arrow.clockwise") {
                            Task { await model.refreshOffline() }
                        }
                    }
                }
                if let storage = model.storage {
                    BellStorageUsageCard(usage: storage).listRowInsets(EdgeInsets())
                }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                BellPrefOptions(model: model, key: "data.cellularQuality", title: bs("Cellular Streaming"))
                BellPrefOptions(model: model, key: "data.wifiQuality", title: bs("Wi-Fi Streaming"))
                BellPrefOptions(model: model, key: "data.downloadQuality", title: bs("Downloads"))
            } header: { Text(bs("Audio Quality")) }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                BellPrefOptions(model: model, key: "data.artworkCache", title: bs("Artworks"))
                clearCacheButton(.artwork)
                BellPrefOptions(model: model, key: "data.streamingCache", title: bs("Streaming Music"))
                clearCacheButton(.stream)
            } header: { Text(bs("Cache Limit")) } footer: {
                Text(bs("Proper cache limit size can help Bell work more efficiently."))
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                NavigationLink { BellOfflineLibraryPage(model: model) } label: {
                    LabeledContent(bs("Downloaded Music"), value: model.storage.map { ByteCountFormatter.string(fromByteCount: $0.audio, countStyle: .file) } ?? "—")
                }.bellSettingRow()
                BellPrefToggle(model:model,key:"data.cellularDownloading",title:bs("Cellular Downloading"))
                BellPrefToggle(model:model,key:"data.downloadPins",title:bs("Download Pins"))
                BellPrefToggle(model:model,key:"data.optimizeStorage",title:bs("Optimize Storage"))
            } header: { Text(bs("Downloads")) } footer: {
                if model.nativeSettings.contains(where:{ $0.key == "data.optimizeStorage" }) {
                    Text(bs("If your phone is low on space, automatically remove music from this phone that you haven’t played in a while."))
                }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Data"))
            .task(id: storageScope) { await model.refreshOffline() }
            .refreshable { await model.refreshOffline() }
            .onChange(of: model.accountEpoch) { _, _ in
                clearTarget = nil
                clearing = false
            }
    }

    private func clearCacheButton(_ kind: CacheKind) -> some View {
        let source = BellConfirmationTarget(epoch: model.accountEpoch, id: kind.rawValue)
        let title = kind == .stream ? bs("Clear Stream Cache") : bs("Clear Artwork Cache")
        let question = kind == .stream ? bs("Clear stream cache for this account?") : bs("Clear artwork for this account?")
        let bytes = kind == .stream ? model.storage?.streaming : model.storage?.artwork
        return Button(title, role: .destructive) { clearTarget = source }
            .disabled(clearing || (bytes ?? 0) == 0)
            .alert(question, isPresented: $clearTarget.bellPresents(source),
                                presenting: clearTarget) { target in
                Button(title, role: .destructive) {
                    guard target == source, target.epoch == model.accountEpoch, !clearing else { return }
                    clearing = true
                    Task {
                        guard target.epoch == model.accountEpoch else { return }
                        if kind == .stream { await model.clearStreamingCache() } else { await model.clearArtworkCache() }
                        if target.epoch == model.accountEpoch { clearing = false }
                    }
                }
                Button(bs("Cancel"), role: .cancel) {}
            }
    }
}
