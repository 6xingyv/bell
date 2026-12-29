// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit

/// The picker passes only canonical language/script/region tags to the KMP preference.
struct BellTranslationPreferences: View {
    let model: BellModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    struct Choice: Identifiable { let id: String; let script: String; let region: String; let title: String }
    struct Language: Identifiable { let id: String; let native: String; let name: String; let choices: [Choice] }
    static let languages: [Language] = {
        var languages: [String: [String: Choice]] = [:]
        for raw in Locale.availableIdentifiers {
            let locale = Locale(identifier: raw)
            guard let language = locale.language.languageCode?.identifier, (2...8).contains(language.count) else { continue }
            let script = locale.language.script?.identifier ?? ""
            let region = locale.region?.identifier ?? ""
            let tag = [language, script, region].filter { !$0.isEmpty }.joined(separator: "-")
            languages[language, default: [:]][tag] = .init(id: tag, script: script, region: region, title: languageLabel(tag))
        }
        return languages.map { key, values in
            Language(id: key, native: Locale(identifier: key).localizedString(forLanguageCode: key) ?? key, name: Locale.current.localizedString(forLanguageCode: key) ?? key,
                     choices: values.values.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending })
        }.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }()
    var body: some View {
        let saved = model.appliedSettings["lyrics.translationLanguage"] ?? "system"
        let savedLanguage = saved == "system" ? "" : Locale(identifier: saved).language.languageCode?.identifier ?? ""
        List {
            if query.isEmpty {
                BellSettingsSection { option("system", native: bs("System"), localized: bs("System"), selected: saved == "system") }.listSectionMargins(.horizontal, 20)
                if saved != "system", !Self.languages.contains(where: { $0.choices.contains { $0.id == saved } }) {
                    option(saved, native: Locale(identifier: saved).localizedString(forIdentifier: saved) ?? saved,
                           localized: languageLabel(saved), selected: true)
                }
            }
            BellSettingsSection {
                ForEach(Self.languages.filter { item in
                    query.isEmpty || [item.native, item.name, item.id].contains { $0.localizedCaseInsensitiveContains(query) }
                }) { language in
                    let groups = Dictionary(grouping: language.choices, by: \.script)
                    if language.choices.count == 1, let only = language.choices.first {
                        option(only.id, native: language.native, localized: language.name, selected: savedLanguage == language.id)
                    } else {
                        NavigationLink {
                            if groups.count > 1 {
                                List { BellSettingsSection { ForEach(groups.keys.sorted(), id: \.self) { script in
                                    let items = groups[script] ?? []
                                    let name = Locale.current.localizedString(forScriptCode: script) ?? language.name
                                    let native = Locale(identifier: language.id + "-" + script).localizedString(forScriptCode: script) ?? name
                                    let checked = items.contains { matches(saved, $0.id) }
                                    if items.count == 1, let only = items.first {
                                        option(only.id, native: native, localized: name, selected: checked)
                                    } else {
                                        NavigationLink { regions(items, title: name, saved: saved) } label: { label(native, localized: name, checked: checked) }
                                    }
                                } }.listSectionMargins(.horizontal, 20) }.bellSettingsPage(language.name)
                            } else { regions(language.choices, title: language.name, saved: saved) }
                        } label: { label(language.native, localized: language.name, checked: savedLanguage == language.id) }
                    }
                }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Translation Language")).searchable(text: $query)
    }
    private func regions(_ options: [Choice], title: String, saved: String) -> some View {
        List { BellSettingsSection { ForEach(options) { item in
            let localized = Locale.current.localizedString(forRegionCode: item.region) ?? item.title
            let locale = Locale(identifier: item.id)
            let native = locale.localizedString(forRegionCode: item.region) ?? locale.localizedString(forIdentifier: item.id) ?? localized
            option(item.id, native: native, localized: localized, selected: matches(saved, item.id))
        } }.listSectionMargins(.horizontal, 20) }.bellSettingsPage(title)
    }
    private func option(_ tag: String, native: String, localized: String, selected: Bool) -> some View {
        Button {
            model.setNativeSetting("lyrics.translationLanguage", value: tag); dismiss()
        } label: { label(native, localized: localized, checked: selected) }
            .buttonStyle(.plain)
    }
    private func label(_ native: String, localized: String, checked: Bool) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: native)
                if native != localized { Text(verbatim: localized).font(.subheadline).foregroundStyle(.secondary) }
            }
            Spacer()
            if checked { Image(systemName: "checkmark").foregroundStyle(Color.accentColor) }
        }.accessibilityAddTraits(checked ? [.isSelected] : [])
    }
    private func matches(_ saved: String, _ candidate: String) -> Bool {
        let parts = saved.lowercased().replacingOccurrences(of: "_", with: "-").split(separator: "-")
        let other = candidate.lowercased().split(separator: "-")
        guard saved != "system", parts.first == other.first else { return false }
        let details = parts.dropFirst().filter { $0.count == 2 || $0.count == 4 || ($0.count == 3 && $0.allSatisfy(\.isNumber)) }
        return !details.isEmpty && details.allSatisfy { other.dropFirst().contains($0) }
    }
}
