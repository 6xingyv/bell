// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import AVFAudio

struct BellEqualizerSettings: View {
    let model: BellModel
    private let profileKey = "audio.equalizer.profile"
    private var enabled: Bool { model.appliedSettings["audio.equalizer.enabled"] == "true" }
    private var selected: String { model.appliedSettings[profileKey] ?? "flat" }
    private var bands: [Int] { BellEqualizerProfile.bands(selected) }

    var body: some View {
        List {
            BellSettingsSection {
                BellPrefToggle(model: model, key: "audio.equalizer.enabled", title: bs("Equalizer"))
            }.listSectionMargins(.horizontal, 20)
            if enabled { BellSettingsSection {
                Picker(bs("Preset"), selection: Binding(get: { selected.hasPrefix("custom:") ? "custom" : selected }, set: { name in
                    model.setNativeSetting(profileKey, value: name == "custom" ? BellEqualizerProfile.custom(bands) : name)
                })) {
                    Text(bs("Flat")).tag("flat")
                    Text(bs("Classical")).tag("classical")
                    Text(bs("Jazz")).tag("jazz")
                    Text(bs("Pop")).tag("pop")
                    Text(bs("Rock")).tag("rock")
                    Text(bs("Custom")).tag("custom")
                }
                ForEach(0..<5, id: \.self) { index in
                    let frequency = ["60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz"][index]
                    let gain = bands[index]
                    let format = (gain > 0 ? "+" : "") + gain.formatted()
                    BellAudioSlider(title: frequency, detail: format + " dB", value: gain, range: -12...12) { value in
                        var adjusted = bands; adjusted[index] = value
                        model.setNativeSetting(profileKey, value: BellEqualizerProfile.custom(adjusted))
                    }
                }
            }.listSectionMargins(.horizontal, 20) }
        }.bellSettingsPage(bs("Equalizer"))
    }
}

