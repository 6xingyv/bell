// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio

struct BellLyricsSettings: View {
    let model: BellModel
    var body: some View {
        List {
            BellSettingsSection {
                if model.nativeSettings.contains(where: { $0.key == "player.plusEffect" }) {
                    BellPrefOptions(model: model, key: "player.plusEffect", title: bs("Plus Effect"))
                } else { LabeledContent(bs("Plus Effect"), value: bs("Plus")).foregroundStyle(.secondary) }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                NavigationLink(bs("Style")) { BellLyricTypographySettings(model: model) }
                BellPrefToggle(model: model, key: "lyrics.karaokeWhenAvailable", title: bs("Karaoke Lyrics"))
                BellPrefToggle(model: model, key: "lyrics.blurEffect", title: bs("Blur Effect"))
                if model.nativeSettings.contains(where: { $0.key == "lyrics.translationLanguage" }) {
                    NavigationLink { BellTranslationPreferences(model: model) } label: {
                        LabeledContent(bs("Translation Language"), value: languageLabel(model.appliedSettings["lyrics.translationLanguage"] ?? "system"))
                    }
                }
                BellPrefOptions(model: model, key: "lyrics.phonetics", title: bs("Phonetics Preference"))
            } header: { Text(bs("Lyrics")) }.listSectionMargins(.horizontal, 20)
            if model.nativeSettings.contains(where: { $0.key == "player.dynamicBackground" }) {
                BellSettingsSection {
                    BellPrefToggle(model: model, key: "player.dynamicBackground", title: bs("Dynamic Background"))
                    BellPrefToggle(model: model, key: "player.audioReactiveBackground", title: bs("Audio Reactive Background"))
                        .disabled(model.appliedSettings["player.dynamicBackground"] == "false")
                } header: { Text(bs("Background")) } footer: {
                    Text(bs("Audio reactive background can make the background more vibrant."))
                }.listSectionMargins(.horizontal, 20)
            }
        }.bellSettingsPage(bs("Now Playing"))
    }
}

func languageLabel(_ tag: String) -> String {
    tag == "system" ? bs("System") : (Locale.current.localizedString(forIdentifier: tag) ?? tag)
}
