// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

struct BellAccountDevices: View {
    let model: BellModel
    @State private var entries: [AccountDevice] = []
    @State private var removing: BellConfirmationTarget?
    @State private var loading = true

    var body: some View {
        Group {
            if loading && entries.isEmpty { Color.clear }
            else if entries.isEmpty { ContentUnavailableView(bs("No registered devices"), systemImage: "iphone") }
            else {
                List { BellSettingsSection { ForEach(entries) { device in
                    let hasIcon=device.symbol.flatMap { UIImage(systemName:$0) } != nil
                    let source = BellConfirmationTarget(epoch: model.accountEpoch, id: device.id)
                    Button {
                        if !device.isCurrent { removing = source }
                    } label: {
                        HStack(spacing: 8) {
                            if let symbol = device.symbol, UIImage(systemName: symbol) != nil {
                                Image(systemName:symbol).font(.system(size:24)).frame(width:24,height:24)
                                    .rotationEffect(.degrees(Double(device.rotation))).accessibilityHidden(true)
                            }
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: device.name.isEmpty ? (device.app.isEmpty ? device.id : device.app) : device.name)
                                if device.isCurrent { Text(bs("This Device")).foregroundStyle(.secondary) }
                                else if !device.app.isEmpty { Text(verbatim: device.app).foregroundStyle(.secondary) }
                            }
                        }.frame(minHeight: 52)
                    }.buttonStyle(.plain).bellSettingsDivider(leading:hasIcon ? 52:20).disabled(device.isCurrent)
                    .swipeActions {
                        if !device.isCurrent {
                        Button(bs("Delete"), systemImage: "trash", role: .destructive) { removing = source }
                        }
                    }
                    .alert(bs("Remove Device"), isPresented: $removing.bellPresents(source),
                                        presenting: removing) { selected in
                        Button(bs("Cancel"), role: .cancel) {}
                        Button(bs("Remove Device"), role: .destructive) {
                            guard selected == source else { return }
                            Task {
                                let owner = selected.epoch
                                guard owner == model.accountEpoch, entries.contains(where: { $0.id == selected.id && !$0.isCurrent }) else { return }
                                do { try await model.removeAccountDevice(selected.id); if owner == model.accountEpoch { await load() } }
                                catch is CancellationError {} catch { if owner == model.accountEpoch { model.show(error) } }
                            }
                        }
                    } message: { _ in
                        Text(verbatim: String(format: bs("Remove “%@” from your account?"), device.name.isEmpty ? device.id : device.name))
                    }
                } }.listSectionMargins(.horizontal, 20) }
            }
        }.bellSettingsPage(bs("Account Devices"))
            .task(id: model.accountEpoch) { entries = []; removing = nil; loading = true; await load() }
    }

    private func load() async {
        let epoch = model.accountEpoch
        defer { if !Task.isCancelled && epoch == model.accountEpoch { loading = false } }
        do {
            let devices = try await model.accountDevices()
            if !Task.isCancelled && epoch == model.accountEpoch { entries = devices }
        }
        catch is CancellationError {} catch { if model.accountEpoch == epoch { model.show(error) } }
    }
}
