// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio

@MainActor
struct BellSettingsView: View {
    let model: BellModel
    let account: Account
    @State private var photo: UIImage?
    @State private var photoEpoch: Int?
    @State private var resolvedServerName: String?
    @State private var serverNameEpoch: Int?

    private var accountServerName: String? {
        let known=account.serverName.trimmingCharacters(in:.whitespacesAndNewlines)
        if !known.isEmpty {return known}
        guard serverNameEpoch==model.accountEpoch else{return nil}
        return resolvedServerName
    }

    var body: some View {
        List {
            BellSettingsSection {
                NavigationLink {
                    BellAccountPage(model: model, account: account).id(model.accountEpoch)
                } label: {
                    HStack(spacing: 10) {
                        BellSettingsAvatar(name: account.name, photo: photoEpoch == model.accountEpoch ? photo : nil, side: 48)
                        VStack(alignment: .leading, spacing: 0) {
                            Text(verbatim: account.name).font(.system(size: 18, weight: .semibold))
                            // A server address identifies a connection, not its display name.
                            // If the server has not provided a name, omit the subtitle.
                            if let name=accountServerName {
                                Text(verbatim:name).lineLimit(1).font(.system(size:15)).foregroundStyle(.secondary)
                            }
                        }
                    }.frame(minHeight: 80)
                }.bellSettingRow(horizontal: 16)
                    .listRowSeparator(.hidden)
                    .accessibilityHint(bs("Manage your account"))
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                destination(bs("Audio"), "speaker.wave.2.fill", 0xFF2D55) { BellAudioSettings(model: model) }
                destination(bs("Data"), "externaldrive.fill", 0x007AFF) { BellDataSettings(model: model) }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                destination(bs("General"), "gear", 0x8E8E93) { BellGeneralSettings(model: model) }
                destination(bs("Now Playing"), "music.note.list", 0x00B8D4) { BellLyricsSettings(model: model) }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                destination(bs("About Bell"), "info.circle.fill", 0x34C759) { BellAboutPage() }
                destination(bs("Feedback"), "exclamationmark.bubble.fill", 0xAF52DE) { BellFeedbackPage(model: model).id(model.accountEpoch) }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Settings"), root: true)
            .task(id:model.accountEpoch) {
                let owner=model.accountEpoch
                guard account.serverName.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty else{return}
                resolvedServerName=nil
                serverNameEpoch=owner
                // Resolve just the name endpoint. KMP deduplicates the work
                // and persists the verified display metadata when possible.
                let name=(try? await model.accountServerName()) ?? ""
                guard !Task.isCancelled,model.accountEpoch==owner else{return}
                if !name.isEmpty {resolvedServerName=name}
            }
            .task(id: model.accountEpoch) {
                let owner = model.accountEpoch
                let bytes = try? await model.accountAvatar()
                guard !Task.isCancelled, owner == model.accountEpoch else { return }
                photo = BellSettingsAvatar.thumbnail(bytes, maximum: 192); photoEpoch = owner
            }
    }

    private func destination<V: View>(_ title: String, _ symbol: String, _ color: UInt32,
                                      @ViewBuilder content: () -> V) -> some View {
        NavigationLink(destination: content()) { BellSettingsLabel(title, symbol: symbol, rgb: color) }.bellSettingRow()
    }
}

