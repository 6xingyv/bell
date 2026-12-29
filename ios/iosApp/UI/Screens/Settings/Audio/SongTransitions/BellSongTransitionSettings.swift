// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import AVFAudio

struct BellSongTransitionSettings: View {
    let model: BellModel
    @AppStorage("Bell.lastEnabledTransition") private var previous = "crossfade"
    var body: some View {
        let transition = model.transitionMode
        List {
            BellSettingsSection {
                BellSettingsSwitch(bs("Song Transitions"), isOn: Binding(get: { transition.mode != .gapless }, set: { enabled in
                    if !enabled { previous = transition.mode.rawValue }
                    model.setTransition(enabled ? (previous == TransitionMode.autoMix.rawValue ? .autoMix : .crossfade) : .gapless, seconds: transition.seconds)
                }))
            } footer: { Text(bs("Seamlessly blends beginnings and endings of songs together. Albums and some other genres will still play without transitions.")) }.listSectionMargins(.horizontal, 20)
            if transition.mode != .gapless {
                BellSettingsSection {
                    BellAudioChoice(title: bs("Crossfade"), subtitle: bs("Simple song transitions from one to the next for a set duration."), selected: transition.mode == .crossfade) {
                        model.setTransition(.crossfade, seconds: transition.seconds)
                    }
                    BellAudioChoice(title: bs("AutoMix"), subtitle: bs("Songs transition at the perfect moment, based on the analysis of the music."), selected: transition.mode == .autoMix) {
                        model.setTransition(.autoMix, seconds: transition.seconds)
                    }
                } header: { Text(bs("Transition Style")) } footer: {
                    Text(bs("AutoMix requires Bell Music Analysis or a compatible server plugin."))
                    Link(bs("Learn More"), destination: URL(string: "https://github.com/6xingyv/bell-music-analysis")!)
                }.listSectionMargins(.horizontal, 20)
            }
            if transition.mode == .crossfade {
                BellSettingsSection { BellAudioSlider(title: bs("Crossfade Duration"), detail: Duration.seconds(transition.seconds).formatted(.units(allowed: [.seconds], width: .wide)),
                                          value: transition.seconds, range: 1...12, unit: " s") {
                    model.setTransition(.crossfade, seconds: $0)
                } }.listSectionMargins(.horizontal, 20)
            }
        }.bellSettingsPage(bs("Song Transitions"))
    }
}
