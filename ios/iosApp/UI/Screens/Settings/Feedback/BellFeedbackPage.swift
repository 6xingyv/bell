// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import SwiftUI
import UIKit
import AVFAudio
import CoreTransferable
import OSLog
import UniformTypeIdentifiers
@_spi(BellPlaybackDiagnostics) import BellAudioLink

@MainActor
struct BellFeedbackPage: View {
    let model: BellModel
    @State private var request: UUID?
    @State private var share: ExportedDiagnostics?
    @State private var exportFailed = false
    var body: some View {
        List {
            BellSettingsSection {
                Button {
                    request = UUID()
                } label: {
                    Text(bs("Export diagnostics")).frame(maxWidth: .infinity, alignment: .leading)
                }
                .buttonStyle(.plain)
                .listRowInsets(EdgeInsets(top: 0, leading: 20, bottom: 0, trailing: 20))
                .disabled(request != nil)
            }.listSectionMargins(.horizontal, 20)
        }.bellSettingsPage(bs("Feedback"))
            .task(id: request) {
                guard let id = request else { return }
                let epoch = model.accountEpoch
                let header = BellFeedbackReport.header(model)
                let start = max(model.feedbackSessionBeganAt, Date().addingTimeInterval(-900))
                let enabled = BellPlaybackDiagnostics.recordsLocalEvents
                let worker = Task.detached(priority: .utility) {
                    BellFeedbackReport.collect(header: header, since: start, enabled: enabled)
                }
                let result = await withTaskCancellationHandler(operation: { await worker.value },
                                                               onCancel: { worker.cancel() })
                guard !Task.isCancelled, request == id, model.accountEpoch == epoch else { return }
                do {
                    share = try ExportedDiagnostics(result.text)
                } catch {
                    exportFailed = true
                }
                request = nil
            }
            .onDisappear { request = nil }
            .sheet(item: $share) { item in BellDiagnosticShare(file: item.file) }
            .alert(bs("Could not export diagnostics"), isPresented: $exportFailed) {
                Button(bs("OK"), role: .cancel) {}
            }
    }
}

// One immutable file per share. Its lifetime includes the share sheet reading it.
private final class ExportedDiagnostics: Identifiable {
    let id: UUID
    let file: URL
    private let directory: URL
    init(_ text: String) throws {
        id = UUID()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(id.uuidString, isDirectory: true)
        file = directory.appendingPathComponent(BellFeedbackReport.filename)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        do { try Data(text.utf8).write(to: file, options: [.atomic, .completeFileProtection]) }
        catch { try? FileManager.default.removeItem(at: directory); throw error }
    }
    deinit { try? FileManager.default.removeItem(at: directory) }
}

private struct BellDiagnosticShare: UIViewControllerRepresentable {
    let file: URL
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [file], applicationActivities: nil)
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

/// Typed snapshot plus a small allowlist, never a system/application log dump.
/// The export action shares only this sanitized process-local snapshot.
private struct BellFeedbackReport: Sendable, Transferable, FileDocument {
    enum Access: String, Sendable { case disabled, empty, available, partial, unavailable }
    static let filename = "Bell-iOS-diagnostics.txt"
    let text: String
    let access: Access

    init(_ text: String, _ access: Access) { self.text = text; self.access = access }
    static var readableContentTypes: [UTType] { [.plainText] }
    init(configuration: ReadConfiguration) throws { throw CocoaError(.fileReadUnsupportedScheme) } // export only
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(text.utf8))
    }
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .plainText) { (item: BellFeedbackReport) in Data(item.text.utf8) }
            .suggestedFileName(filename)
    }

    var notice: String {
        switch access {
        case .disabled: return bs("Detailed playback logging is off in this build. The report still includes the current audio status.")
        case .unavailable: return bs("iOS did not make this process’s playback log available.")
        case .empty: return bs("No matching playback events were available in this process and session.")
        case .available: return bs("Includes recent playback event counts from this Bell process only.")
        case .partial: return bs("Only part of the recent playback log could be examined.")
        }
    }
    @MainActor static func header(_ model: BellModel) -> String {
        func version(_ key: String) -> String {
            guard let s = Bundle.main.object(forInfoDictionaryKey: key) as? String, (1...24).contains(s.utf8.count),
                  s.utf8.allSatisfy({ (48...57).contains($0) || $0 == 46 }) else { return "unknown" }
            return s
        }
        let os = ProcessInfo.processInfo.operatingSystemVersion
        let device: String
        switch UIDevice.current.userInterfaceIdiom { case .phone: device = "phone"; case .pad: device = "tablet"; default: device = "other" }
        let session = AVAudioSession.sharedInstance() // read only; never activate/reconfigure the audio session
        let hz = session.sampleRate, channels = session.outputNumberOfChannels
        let status: String
        switch model.playerState.status {
        case .idle: status = "idle"; case .loading: status = "loading"; case .pausing: status = "pausing"
        case .paused: status = "paused"; case .playing: status = "playing"; case .ended: status = "ended"; case .failed: status = "failed"
        }
        func flag(_ key: String) -> String {
            switch model.appliedSettings[key] ?? "" { case "true": return "on"; case "false": return "off"; default: return "unknown" }
        }
        return ["Bell iOS diagnostics v1", "app=\(version("CFBundleShortVersionString"))",
                "build=\(version("CFBundleVersion"))", "os=\(os.majorVersion).\(os.minorVersion).\(os.patchVersion)",
                "device_class=\(device)", "low_power=\(ProcessInfo.processInfo.isLowPowerModeEnabled)",
                "local_engine_state=\(status)", "audio_sample_rate_hz=\((8000...384000).contains(hz) ? String(Int(hz.rounded())) : "unknown")",
                "audio_output_channels=\((1...64).contains(channels) ? String(channels) : "unknown")",
                "native_buffering=\(model.playerState.nativeBuffering.map { $0 ? "yes" : "no" } ?? "unknown")",
                "transition_setting=\(model.transitionMode.mode.rawValue)", "eq_setting=\(flag("audio.equalizer.enabled"))",
                "spatial_setting=\(flag("audio.spatialAudio.enabled"))"].joined(separator: "\n")
    }

    private static let subsystem = "com.mocharealm.bell.playback"
    private static let nativeEvents: Set<String> = [
        "device_open_failed", "device_start_failed", "device_opened", "device_started", "decoder_scheduled", "decoder_failed", "engine_command_failed",
        "scene_pump_failed", "wide_pump_failed", "stream_pump_failed", "pcm_pump_failed", "tls_failed",
        "redirect_rejected", "range_headers_accepted", "sequential_headers_accepted",
        "encoded_body_rejected", "invalid_range_response", "http_status_rejected", "unexpected_partial_header",
        "sequential_not_allowed", "sequential_body_rejected", "url_session_failed", "range_body_incomplete", "range_wait_timeout"
    ]
    private static let domains: Set<String> = ["none", "URL", "POSIX", "OSStatus", "AVFoundation", "miniaudio", "KMP", "zig", "other"]
    private static func summaryKey(_ entry: OSLogEntryLog) -> String? {
        guard entry.subsystem == subsystem, entry.category == "stages" || entry.category == "native" else { return nil }
        let message = entry.composedMessage
        if entry.category == "native", message.hasPrefix("stage=first_pcm_clock ") {
            guard message.utf8.count <= 512 else { return nil }
            let tokens = message.split(separator: " ")
            let keys = ["target_ms", "pts", "frame_pts", "origin", "tb_num", "tb_den", "rate",
                        "sample_rate", "converted", "dropped", "swr_delay", "verified_us"]
            guard tokens.count == keys.count + 1 else { return nil }
            var parts = ["first_pcm_clock"]
            for (key, token) in zip(keys, tokens.dropFirst()) {
                let fields = token.split(separator: "=", maxSplits: 1)
                guard fields.count == 2, fields[0] == key, let value = Int64(fields[1]) else { return nil }
                parts.append("\(key)=\(value)")
            }
            return parts.joined(separator: " ")
        }
        guard message.utf8.count <= 180 else { return nil }
        let tokens = message.split(separator: " ")
        guard let first = tokens.first, first.hasPrefix("stage=") else { return nil }
        let stage = String(first.dropFirst(6))
        guard (entry.category == "native" ? nativeEvents.contains(stage) : BellPlaybackDiagnostics.Event(rawValue: stage) != nil) else { return nil }
        var parts = [stage]
        for token in tokens.dropFirst() {
            let field = token.split(separator: "=", maxSplits: 1)
            guard field.count == 2 else { return nil }
            switch field[0] {
            case "domain": guard domains.contains(String(field[1])) else { return nil }; parts.append("domain=" + String(field[1]))
            case "code": guard let n = Int32(field[1]) else { return nil }; parts.append("code=\(n)")
            case "http": guard let n = Int(field[1]), n == 0 || (100...599).contains(n) else { return nil }; parts.append("http=\(n)")
            case "reason":
                let reason = field[1]
                guard (1...64).contains(reason.utf8.count), reason.utf8.allSatisfy({
                    (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 95
                }) else { return nil }
                parts.append("reason=" + reason)
            default: return nil
            }
        }
        return parts.joined(separator: " ")
    }
    static func collect(header: String, since: Date, enabled: Bool) -> Self {
        var counts: [String: Int] = [:], result = Access.disabled
        // Swift stages are held in a 128-entry process-local recorder. This remains useful
        // even if iOS disallows retrieval of the native OSLog archive.
        let swiftEvents = enabled ? BellPlaybackDiagnostics.recentEvents(since: since) : []
        for line in swiftEvents { counts[line, default: 0] += 1 }
        var nativeRecent: [String] = []
        if enabled, !Task.isCancelled {
            do {
                let store = try OSLogStore(scope: .currentProcessIdentifier)
                let predicate = NSPredicate(format: "subsystem == %@ AND category == %@", subsystem, "native")
                let entries = try store.getEntries(with: [], at: store.position(date: since), matching: predicate)
                var scanned = 0, capped = false
                for entry in entries {
                    if Task.isCancelled || scanned >= 1024 { capped = true; break }
                    scanned += 1
                    guard entry.date >= since, let log = entry as? OSLogEntryLog, let key = summaryKey(log) else { continue }
                    counts[key, default: 0] += 1
                    if nativeRecent.count == 64 { nativeRecent.removeFirst() }
                    nativeRecent.append(key)
                }
                result = capped ? .partial : (counts.isEmpty ? .empty : .available)
            } catch { result = swiftEvents.isEmpty ? .unavailable : .partial } // never export localized errors: these can contain paths
        }
        let summary = counts.keys.sorted().map { "\($0) count=\(counts[$0] ?? 0)" }
        return Self(([header, "", "[playback_events]", "scope=current_process_after_last_identity_change_up_to_15min",
                      "availability=" + result.rawValue] + summary + ["", "[recent_swift_stages]", "order=oldest_to_newest"] + swiftEvents +
                      ["", "[recent_native_stages]", "order=oldest_to_newest"] + nativeRecent).joined(separator: "\n") + "\n", result)
    }
}
