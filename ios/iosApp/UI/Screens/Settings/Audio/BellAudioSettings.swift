// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI

struct BellAudioSettings: View {
    let model: BellModel
    private func exists(_ key: String) -> Bool { model.nativeSettings.contains { $0.key == key } }
    private func flag(_ key: String) -> Bool {
        (model.appliedSettings[key] ?? model.nativeSettings.first { $0.key == key }?.defaultValue) == "true"
    }
    var body: some View {
        List {
            BellSettingsSection {
                if exists("audio.equalizer.enabled") {
                    NavigationLink { BellEqualizerSettings(model: model) } label: {
                        LabeledContent(bs("Equalizer"), value: flag("audio.equalizer.enabled") ? bs("On") : bs("Off"))
                    }
                }
                if exists("audio.soundCheck") {
                    NavigationLink { BellSoundCheckSettings(model: model) } label: {
                        LabeledContent(bs("Sound Check"), value: flag("audio.soundCheck") ? (model.appliedSettings["audio.soundCheckMode"] == "album" ? bs("Album") : bs("Track")) : bs("Off"))
                    }
                }
                if model.transitionMode.available {
                    NavigationLink { BellSongTransitionSettings(model: model) } label: {
                        LabeledContent(bs("Song Transitions"), value: model.transitionMode.mode == .gapless ? bs("Off") :
                            model.transitionMode.mode == .autoMix ? bs("AutoMix") : bs("Crossfade"))
                    }
                }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection(bs("Audio Engine")) {
                LabeledContent(bs("Decoder"), value: "FFmpeg").foregroundStyle(.secondary)
                if exists("audio.spatialAudio.enabled") {
                    NavigationLink { BellSpatialSettings(model: model) } label: {
                        LabeledContent(bs("Spatial Audio"), value: flag("audio.spatialAudio.enabled") ? bs("On") : bs("Off"))
                    }
                }
                NavigationLink { BellOutputSettings() } label: {
                    LabeledContent(bs("Output"), value: bs("Automatic"))
                }
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Audio"))
    }
}
