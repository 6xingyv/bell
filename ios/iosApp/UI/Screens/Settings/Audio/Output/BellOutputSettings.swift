// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVFAudio
import SwiftUI

/// AVAudioSession is read-only here. Opening this page never activates the session or changes a route.
struct BellOutputSettings: View {
    @State private var snapshot: Output?
    private struct Output {
        let ports: String
        let rate: Double
        let channels: Int
        let latency: TimeInterval
        let buffer: TimeInterval
        static func read() -> Self {
            let session = AVAudioSession.sharedInstance()
            return .init(ports: session.currentRoute.outputs.map(\.portName).joined(separator: ", "),
                         rate: session.sampleRate, channels: session.outputNumberOfChannels,
                         latency: session.outputLatency, buffer: session.ioBufferDuration)
        }
    }
    var body: some View {
        List {
            BellSettingsSection(bs("Native Output")) {
                if let output = snapshot {
                    LabeledContent(bs("Backend"), value: "Core Audio")
                    LabeledContent(bs("Device"), value: output.ports.isEmpty ? bs("Unavailable") : output.ports)
                    LabeledContent(bs("System Output"), value: output.rate > 0 && output.channels > 0
                        ? String(format: bs("%d Hz · %d channels"), Int(output.rate.rounded()), output.channels) : bs("Unavailable"))
                    LabeledContent(bs("I/O Buffer"), value: milliseconds(output.buffer))
                    LabeledContent(bs("Output Latency"), value: milliseconds(output.latency))
                } else {
                    Text(bs("Unavailable"))
                }
            }.listSectionMargins(.horizontal, 20)
            BellSettingsSection {
                LabeledContent(bs("Output Layout"), value: bs("Automatic"))
            } footer: { Text(bs("iOS negotiates the channel layout with the active audio output.")) }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Output"))
            .task {
                while !Task.isCancelled {
                    snapshot = Output.read()
                    do { try await Task.sleep(for: .seconds(2)) } catch { return }
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { _ in snapshot = Output.read() }
    }
    private func milliseconds(_ seconds: TimeInterval) -> String {
        guard seconds.isFinite, seconds > 0 else { return bs("Unavailable") }
        return (seconds * 1000).formatted(.number.precision(.fractionLength(1))) + " ms"
    }
}
