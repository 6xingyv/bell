// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

struct BellGeneralSettings: View {
    let model: BellModel
    var body: some View {
        List {
            BellSettingsSection {
                BellPrefOptions(model: model, key: "general.firstScreen", title: bs("First Screen"))
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                NavigationLink {
                    BellPreferenceChoices(title: bs("Theme"), values: ["system", "light", "dark"],
                                          selected: model.appearance, label: themeName) { value in
                        Task { await model.setAppearance(value) }
                    }
                } label: { LabeledContent(bs("Theme"), value: themeName(model.appearance)) }
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                } label: {
                    HStack {
                        Text(bs("Bell Language"))
                        Spacer()
                        let language = Bundle.main.preferredLocalizations.first ?? "en"
                        Text(verbatim: Locale.current.localizedString(forIdentifier: language) ?? language).foregroundStyle(.secondary)
                        Image(systemName: "arrow.up.right").font(.footnote).foregroundStyle(.secondary)
                    }
                }.buttonStyle(.plain)
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("General"))
    }
    private func themeName(_ value: String) -> String {
        value == "dark" ? bs("Dark") : value == "light" ? bs("Light") : bs("System")
    }
}
