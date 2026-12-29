// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import PhotosUI
import ImageIO
import UIKit

struct BellServerSelection: View {
    let model: BellModel
    let saved: [AccountChoice]
    var onRefreshed: (String,[AccountChoice]) -> Void = { _,_ in }
    @State private var refreshed: [AccountChoice]?
    @State private var showAdd = false
    @State private var switching = false
    var body: some View {
        List {
                BellSettingsSection {
                    ForEach(refreshed ?? saved) { choice in
                        Button {
                            guard !switching, !choice.isCurrent, !Task.isCancelled else { return }
                            let epoch = model.accountEpoch
                            switching = true
                            Task {
                                defer { switching = false }
                                guard epoch == model.accountEpoch else { return }
                                await model.useSavedAccount(choice)
                            }
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(verbatim: choice.server)
                                    Text(verbatim: choice.name).font(.footnote).foregroundStyle(.secondary)
                                }
                                Spacer()
                                if choice.isCurrent { Image(systemName: "checkmark").foregroundStyle(Color.accentColor) }
                            }
                        }.buttonStyle(.plain).disabled(switching || choice.isCurrent)
                            .accessibilityAddTraits(choice.isCurrent ? [.isSelected] : [])
                    }
                    if showAdd {
                        BellLogin(model: model, adding: true, embedded: true)
                        Button(bs("Cancel"), role: .cancel) { showAdd = false }
                    } else {
                        Button(bs("Add Server"), systemImage: "plus") { showAdd = true }
                    }
                }.listSectionMargins(.horizontal, 20)
                BellSettingsSection {
                    Button(bs("Refresh Server Information")) {
                        guard !switching else { return }
                        let epoch=model.accountEpoch
                        switching=true
                        Task { @MainActor in
                            defer { switching=false }
                            guard epoch == model.accountEpoch else { return }
                            do {
                                let name=try await model.refreshAccountServerName()
                                guard epoch == model.accountEpoch else { return }
                                let oldChoices=refreshed ?? saved
                                do {
                                    let choices=try await model.savedAccounts()
                                    guard epoch == model.accountEpoch else { return }
                                    refreshed=choices;onRefreshed(name,choices)
                                } catch {
                                    guard epoch == model.accountEpoch else { return }
                                    onRefreshed(name,oldChoices)
                                    throw error
                                }
                            } catch is CancellationError {} catch {
                                if epoch == model.accountEpoch { model.show(error) }
                            }
                        }
                    }.disabled(switching || showAdd)
                }.listSectionMargins(.horizontal,20)
        }.bellSettingsPage(bs("Server"))
         .onChange(of:model.accountEpoch) { _,_ in refreshed=nil;showAdd=false }
    }
}
