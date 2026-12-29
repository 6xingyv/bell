// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import AVFAudio

struct BellAudioSlider: View {
    let title: String
    let detail: String
    let value: Int
    let range: ClosedRange<Int>
    var unit: String = " dB"
    let commit: (Int) -> Void
    @State private var draft: Int?
    var body: some View {
        VStack(spacing: 4) {
            LabeledContent(title, value: draft.map { $0.formatted() + unit } ?? detail).monospacedDigit()
            Slider(value: Binding(get: { Double(draft ?? value) }, set: { draft = Int($0.rounded()) }),
                   in: Double(range.lowerBound)...Double(range.upperBound), step: 1, onEditingChanged: { editing in
                    if !editing, let draft { if draft != value { commit(draft) }; self.draft = nil }
                })
                .accessibilityLabel(Text(verbatim: title))
                .accessibilityValue(Text(verbatim: draft.map { $0.formatted() + unit } ?? detail))
        }.padding(.vertical, 8)
    }
}
