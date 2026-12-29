// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import AVFAudio

struct BellSoundCheckSettings: View {
    let model: BellModel
    var body: some View {
        List {
            BellSettingsSection {
                BellPrefToggle(model: model, key: "audio.soundCheck", title: bs("Sound Check"))
            } footer: { Text(bs("Sound Check normalizes loudness when the audio contains ReplayGain data.")) }.listSectionMargins(.horizontal, 20)
            if model.appliedSettings["audio.soundCheck"] != "false",
               let rule = model.nativeSettings.first(where: { $0.key == "audio.soundCheckMode" }) {
                BellSettingsSection(bs("Normalization Mode")) {
                    ForEach(["automatic", "album", "track"].filter { rule.options.contains($0) }, id: \.self) { option in
                        let label = option == "track" ? bs("Track") : option == "album" ? bs("Album") : bs("Automatic")
                        BellAudioChoice(title: label, subtitle: option == "track" ? bs("Normalize each track independently.") :
                            option == "album" ? bs("Keep tracks in an album at their relative loudness.") : bs("Decide by playback queue"),
                            selected: (model.appliedSettings[rule.key] ?? rule.defaultValue) == option) {
                            model.setNativeSetting(rule.key, value: option)
                        }
                    }
                }.listSectionMargins(.horizontal, 20)
            }
        }.bellSettingsPage(bs("Sound Check"))
    }
}

struct BellAudioChoice: View {
    let title: String
    let subtitle: String
    let selected: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: title)
                    Text(verbatim: subtitle).font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer()
                if selected { Image(systemName: "checkmark").foregroundStyle(Color.accentColor) }
            }.padding(.vertical, 4)
        }.buttonStyle(.plain).accessibilityAddTraits(selected ? [.isSelected] : [])
    }
}
