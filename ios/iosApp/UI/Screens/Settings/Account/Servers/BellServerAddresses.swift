// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import ImageIO
import PhotosUI
import SwiftUI
import UIKit

struct BellServerAddresses: View {
    let model: BellModel
    @State private var entry = ""
    @State private var adding = false
    @State private var configuration: ServerConfiguration?
    @State private var busy = false


    var body: some View {
        List {
            if let configuration {
                BellSettingsSection {
                    BellSettingsSwitch(bs("Address Assist"), isOn: Binding(get: { configuration.addressAssist }, set: { value in
                        update { try await model.setAddressAssist(value) }
                    })).disabled(busy)
                } footer: { Text(bs("Bell tries addresses from top to bottom and uses the first one it can connect to.")) }.listSectionMargins(.horizontal, 20)
                BellSettingsSection(bs("Addresses")) {
                    ForEach(configuration.addresses, id: \.self) { address in
                        let source = BellConfirmationTarget(epoch: model.accountEpoch, id: address)
                        Button {
                            update { try await model.useServerAddress(address) }
                        } label: {
                            HStack {
                                Text(address).lineLimit(2)
                                Spacer()
                                if address == configuration.active {
                                    Image(systemName: "checkmark").accessibilityLabel(bs("Active Address"))
                                }
                            }
                        }.disabled(busy || address == configuration.active)
                        .bellSettingsDivider(leading:16,trailing:16)
                        .swipeActions {
                            if address != configuration.active {
                                Button(bs("Delete"), systemImage: "trash", role: .destructive) {
                                    guard source.epoch == model.accountEpoch else { return }
                                    update {
                                        guard let current = model.serverConfiguration(), current.active != source.id,
                                              current.addresses.contains(source.id) else { return }
                                        try await model.removeServerAddress(source.id)
                                    }
                                }
                            }
                        }
                    }.onMove { offsets, target in
                        var order = configuration.addresses
                        order.move(fromOffsets: offsets, toOffset: target)
                        let addresses = order
                        update { try await model.reorderServerAddresses(addresses) }
                    }
                    Button(bs("Add Address"),systemImage:"plus") { entry="";adding=true }
                        .disabled(busy).bellSettingsDivider(leading:16,trailing:16)
                }.listSectionMargins(.horizontal, 20)
            } else {
                BellSettingsSection {
                    Button(bs("Add Address"),systemImage:"plus") { entry="";adding=true }.disabled(busy)
                }.listSectionMargins(.horizontal,20)
            }
        }.bellSettingsPage(bs("Addresses"))
            .toolbar { EditButton().tint(.primary) }
            .alert(bs("Add Address"), isPresented: $adding) {
                TextField("https://music.example.com", text: $entry)
                    .keyboardType(.URL).textContentType(.URL)
                    .autocorrectionDisabled().textInputAutocapitalization(.never)
                Button(bs("Cancel"), role: .cancel) { entry = "" }
                Button(bs("Save")) {
                    let address = entry.trimmingCharacters(in: .whitespacesAndNewlines)
                    update { try await model.addServerAddress(address); entry = "" }
                }.disabled(busy || entry.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .task(id: model.accountEpoch) { entry = ""; adding = false; busy = false; configuration = model.serverConfiguration() }
    }

    private func update(_ body: @escaping @MainActor () async throws -> Void) {
        guard !busy else { return }
        busy = true
        let epoch = model.accountEpoch
        Task {
            defer { if epoch == model.accountEpoch { busy = false; configuration = model.serverConfiguration() } }
            guard epoch == model.accountEpoch else { return }
            do { try await body() } catch is CancellationError {} catch { if epoch == model.accountEpoch { model.show(error) } }
        }
    }
}
