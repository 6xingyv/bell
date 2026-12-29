// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import ImageIO
import PhotosUI
import SwiftUI
import UIKit

@MainActor
struct BellAccountPage: View {
    let model: BellModel
    let account: Account
    @State private var profile: AccountProfile?
    @State private var avatar: UIImage?
    @State private var quickConnect = false
    @State private var saved: [AccountChoice] = []
    @State private var signOutOwner: Int?
    @State private var authenticatedEpoch: Int?
    @State private var refreshTicket = UUID()
    @State private var resolvedServerName: String?
    @State private var serverNameEpoch: Int?

    private var accountServerName: String? {
        let fresh=authenticatedEpoch==model.accountEpoch
            ? (profile?.serverName.trimmingCharacters(in:.whitespacesAndNewlines) ?? "") : ""
        if serverNameEpoch==model.accountEpoch,let name=resolvedServerName,!name.isEmpty {return name}
        if !fresh.isEmpty {return fresh}
        let known=account.serverName.trimmingCharacters(in:.whitespacesAndNewlines)
        return known.isEmpty ? nil:known
    }

    var body: some View {
        List {
            Section {
                VStack(spacing: 0) {
                    BellSettingsAvatar(name: account.name, photo: authenticatedEpoch == model.accountEpoch ? avatar : nil, side: 128)
                    Text(verbatim: account.name).font(.largeTitle.bold()).padding(.top, 10)
                    if let name=accountServerName {
                        Text(verbatim:name).font(.system(size:16)).foregroundStyle(.secondary)
                    }
                }.frame(maxWidth: .infinity).padding(.vertical, 8)
                    .listRowInsets(EdgeInsets()).listRowBackground(Color.clear).listRowSeparator(.hidden)
            }.listSectionMargins(.horizontal, 20)
            if authenticatedEpoch == model.accountEpoch {
                BellSettingsSection {
                    NavigationLink {
                        BellPersonalInformation(model: model, account: account, profile: profile, avatar: $avatar)
                    } label: {
                        BellSettingsLabel(bs("Personal Information"), symbol: "person.text.rectangle.fill", rgb: 0x8E8E93)
                    }.bellSettingRow().bellSettingsDivider(leading:56)
                    if profile?.hasQuickConnect == true {
                        Button { quickConnect = true } label: {
                            HStack(spacing:0) {
                                BellSettingsLabel(bs("Quick Connect"),symbol:"qrcode",rgb:0x8E8E93)
                                Spacer(minLength:8)
                                BellSettingsDisclosure()
                            }
                        }.buttonStyle(.plain).bellSettingRow().bellSettingsDivider(leading:56)
                            .modifier(BellQuickConnect(model: model, showing: $quickConnect))
                    }
                    if account.service == ServerKind.plex.rawValue,
                       let url = URL(string: "https://app.plex.tv/desktop/#!/settings/devices") {
                        Link(destination:url) {
                            HStack(spacing:0) {
                                devicesLabel
                                Spacer(minLength:8)
                                BellSettingsDisclosure()
                            }
                        }.buttonStyle(.plain).bellSettingRow().bellSettingsDivider(leading:56)
                    } else {
                        NavigationLink { BellAccountDevices(model: model) } label: { devicesLabel }
                            .bellSettingRow().bellSettingsDivider(leading:56).disabled(profile?.canManageDevices != true)
                    }
                }.listSectionMargins(.horizontal, 20)
                BellSettingsSection {
                    NavigationLink {
                        BellServerSelection(model:model,saved:saved) { name,choices in
                            resolvedServerName=name
                            serverNameEpoch=model.accountEpoch
                            saved=choices
                        }
                    } label: {
                        LabeledContent(bs("Server"), value:accountServerName ?? "—")
                    }
                    NavigationLink { BellServerAddresses(model: model) } label: {
                        LabeledContent(bs("Addresses"), value: account.settingsServerLabel)
                    }
                }.listSectionMargins(.horizontal, 20)
                BellSettingsSection {
                    Button(bs("Sign Out"), role: .destructive) { signOutOwner = authenticatedEpoch }
                        .alert(bs("Sign out of this account?"), isPresented: $signOutOwner.bellPresents(model.accountEpoch),
                                            presenting: signOutOwner) { owner in
                            Button(bs("Sign Out"), role: .destructive) {
                                guard owner == authenticatedEpoch else { return }
                                Task { if owner == model.accountEpoch { await model.signOut() } }
                            }
                            Button(bs("Cancel"), role: .cancel) {}
                        }
                }.listSectionMargins(.horizontal, 20)
            }
        }.bellSettingsPage(bs("Account"))
            .task(id:model.accountEpoch) {
                let owner=model.accountEpoch
                guard account.serverName.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty else{return}
                let name=try? await model.accountServerName()
                guard !Task.isCancelled,model.accountEpoch==owner else{return}
                resolvedServerName=name
                serverNameEpoch=owner
            }
            .task(id: model.accountEpoch) { await load() }
            .refreshable { await load() }
    }

    private var devicesLabel: some View {
        BellSettingsLabel(bs("Devices"), symbol: "laptopcomputer.and.iphone", rgb: 0x8E8E93)
    }

    private func load() async {
        let owner = model.accountEpoch
        let ticket = UUID(); refreshTicket = ticket
        if authenticatedEpoch != owner { profile = nil; avatar = nil; saved = [] }
        authenticatedEpoch = owner
        func current() -> Bool { !Task.isCancelled && model.accountEpoch == owner && ticket == refreshTicket }
        // Saved accounts remain available even when the active server is offline.
        do { let result = try await model.savedAccounts(); if current() { saved = result } }
        catch is CancellationError { return } catch { if current() { model.show(error) } }
        guard current() else { return }
        do { let result = try await model.accountProfile(); if current() { profile = result } }
        catch is CancellationError { return } catch { if current() { model.show(error) } }
        guard current() else { return }
        let bytes = try? await model.accountAvatar()
        guard current() else { return }
        avatar = BellSettingsAvatar.thumbnail(bytes, maximum: 512)
    }

}
