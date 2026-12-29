// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellPreferenceChoices: View {
    let title: String
    let values: [String]
    let selected: String
    let label: (String) -> String
    let choose: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        List {
            BellSettingsSection {
                ForEach(values, id: \.self) { value in
                    Button {
                        choose(value); dismiss()
                    } label: {
                        HStack {
                            Text(verbatim: label(value))
                            Spacer()
                            if selected == value { Image(systemName: "checkmark").foregroundStyle(Color.accentColor) }
                        }.frame(maxWidth: .infinity).contentShape(Rectangle())
                    }.buttonStyle(.plain).accessibilityAddTraits(value == selected ? [.isSelected] : [])
                }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(title)
    }
}
