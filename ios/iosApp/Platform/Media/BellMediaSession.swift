// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import AVFoundation
import Foundation
@_spi(BellPlaybackDiagnostics) import BellAudioLink
import MediaPlayer
import UIKit

@MainActor
final class BellMediaSession {
    enum Action: Sendable {
        case play, pause, toggle, next, previous, seek(TimeInterval)
        enum Kind: Hashable, Sendable { case play, pause, toggle, next, previous, seek }
        var kind: Kind {
            switch self {
            case .play: .play
            case .pause: .pause
            case .toggle: .toggle
            case .next: .next
            case .previous: .previous
            case .seek: .seek
            }
        }
    }

    /// The command's owner is captured on MediaPlayer's callback thread, not
    /// when the MainActor eventually processes the callback.
    struct Context: Equatable, Sendable {
        let identity: Int64
        let session: UInt64
        let device: String?
        let group: String?
        let groupEpoch: Int64
        let item: String
        let occurrence: String?
        let generation: Int64
        let revision: Int64
    }

    private final class CommandGate: @unchecked Sendable {
        private let lock = NSLock()
        private var state: (Context, Set<Action.Kind>)?
        func set(_ context: Context?, allowed: Set<Action.Kind> = []) {
            lock.lock()
            defer { lock.unlock() }
            state = context.map { ($0, allowed) }
        }
        func capture(_ action: Action) -> Context? {
            lock.lock()
            defer { lock.unlock() }
            guard let state, state.1.contains(action.kind) else { return nil }
            return state.0
        }
    }
    private let gate = CommandGate()
    enum SystemEvent: Sendable {
        case interrupted, interruptionEnded(Bool), routeDisconnected, routeChanged, mediaServicesReset
    }

    var onAction: (@MainActor (Action, Context) -> Void)?
    var onSystemEvent: (@MainActor (SystemEvent) -> Void)?
    private let session = AVAudioSession.sharedInstance()
    static var usesModernNowPlaying: Bool {
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) { return true }
        #endif
        return false
    }
    #if canImport(NowPlaying)
    private var modernLocalStorage: AnyObject?
    @available(iOS 27.0, *)
    var localNowPlaying: BellLocalNowPlaying27 {
        if let value = modernLocalStorage as? BellLocalNowPlaying27 { return value }
        let value = BellLocalNowPlaying27()
        modernLocalStorage = value
        return value
    }
    #endif
    private var center: MPRemoteCommandCenter { MPRemoteCommandCenter.shared() }
    private var commandTokens: [(MPRemoteCommand, Any)] = []
    private var observers: [any NSObjectProtocol] = []

    init() {
        if !Self.usesModernNowPlaying {
        bind(center.playCommand, .play)
        bind(center.pauseCommand, .pause)
        bind(center.togglePlayPauseCommand, .toggle)
        bind(center.nextTrackCommand, .next)
        bind(center.previousTrackCommand, .previous)
        let seek = center.changePlaybackPositionCommand
        commandTokens.append((seek, seek.addTarget { [weak self, gate] event in
            guard let change = event as? MPChangePlaybackPositionCommandEvent,
                  change.positionTime.isFinite, change.positionTime >= 0 else { return .commandFailed }
            let action = Action.seek(change.positionTime)
            guard let context = gate.capture(action) else { return .noActionableNowPlayingItem }
            Task { @MainActor [weak self] in
                guard let self, gate.capture(action) == context else { return }
                self.onAction?(action, context)
            }
            return .success
        }))
        clear()
        }

        observers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification,
                                                                 object: nil, queue: nil) { [weak self] note in
            guard let raw = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? NSNumber)?.uintValue,
                  let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
            let event: SystemEvent
            switch type {
            case .began: event = .interrupted
            case .ended:
                let rawOptions = (note.userInfo?[AVAudioSessionInterruptionOptionKey] as? NSNumber)?.uintValue ?? 0
                event = .interruptionEnded(AVAudioSession.InterruptionOptions(rawValue: rawOptions).contains(.shouldResume))
            @unknown default: return
            }
            Task { @MainActor [weak self] in self?.onSystemEvent?(event) }
        })
        observers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification,
                                                                 object: nil, queue: nil) { [weak self] note in
            guard let raw = (note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? NSNumber)?.uintValue,
                  let reason = AVAudioSession.RouteChangeReason(rawValue: raw) else { return }
            let event: SystemEvent
            switch reason {
            case .oldDeviceUnavailable, .noSuitableRouteForCategory: event = .routeDisconnected
            case .newDeviceAvailable, .routeConfigurationChange, .override: event = .routeChanged
            default: return  // Do not reconfigure in response to our own setCategory.
            }
            Task { @MainActor [weak self] in self?.onSystemEvent?(event) }
        })
        observers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification,
                                                                 object: nil, queue: nil) { [weak self] _ in
            Task { @MainActor [weak self] in self?.onSystemEvent?(.mediaServicesReset) }
        })
    }

    private func bind(_ command: MPRemoteCommand, _ action: Action) {
        commandTokens.append((command, command.addTarget { [weak self, gate] _ in
            guard let context = gate.capture(action) else { return .noActionableNowPlayingItem }
            Task { @MainActor [weak self] in
                guard let self, gate.capture(action) == context else { return }
                self.onAction?(action, context)
            }
            return .success
        }))
    }

    func activate() throws {
        BellPlaybackDiagnostics.event(.audioCategoryRequested)
        do { try session.setCategory(.playback, mode: .default) }
        catch { BellPlaybackDiagnostics.failure(.audioCategoryFailed, error: error); throw error }
        BellPlaybackDiagnostics.event(.audioActivationRequested)
        do { try session.setActive(true) }
        catch { BellPlaybackDiagnostics.failure(.audioActivationFailed, error: error); throw error }
        BellPlaybackDiagnostics.event(.audioActivated)
    }

    /// MediaPlayer's UI-owned slider is the system-volume path. This is intentionally
    /// separate from the engine gain and remains conditional on a live foreground scene.
    func setSystemVolume(percent: Int, stillCurrent: @MainActor () -> Bool) async {
        guard (0...100).contains(percent), stillCurrent(),
              UIApplication.shared.applicationState == .active else { return }
        let route = session.currentRoute.outputs.map(\.uid)
        guard !route.isEmpty else { return }
        @MainActor func valid() -> Bool {
            stillCurrent() && !Task.isCancelled &&
                UIApplication.shared.applicationState == .active &&
                session.currentRoute.outputs.map(\.uid) == route
        }
        @MainActor func slider(in view: UIView) -> UISlider? {
            if let value = view as? UISlider { return value }
            for child in view.subviews {
                if let found = slider(in: child) { return found }
            }
            return nil
        }
        @MainActor func volumeView(in view: UIView) -> MPVolumeView? {
            if view.isHidden || view.alpha <= 0.01 { return nil }
            if let volume = view as? MPVolumeView, volume.showsVolumeSlider { return volume }
            for child in view.subviews {
                if let found = volumeView(in: child) { return found }
            }
            return nil
        }
        guard let window = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .filter({ $0.activationState == .foregroundActive })
            .flatMap(\.windows).first(where: { $0.isKeyWindow }) else { return }
        let target = Float(percent) / 100
        guard abs(session.outputVolume - target) > 0.005 else { return }
        let mounted = volumeView(in: window)
        let volume = mounted ?? MPVolumeView(frame: CGRect(x: -240, y: 0, width: 200, height: 44))
        if mounted == nil {
            volume.showsRouteButton = false
            volume.isUserInteractionEnabled = false
            volume.accessibilityElementsHidden = true
            window.addSubview(volume)
            volume.layoutIfNeeded()
        }
        defer { if mounted == nil { volume.removeFromSuperview() } }
        for _ in 0..<8 {
            guard valid(), volume.window === window else { return }
            if let control = slider(in: volume), control.isEnabled {
                // An MPVolumeView owns this actual system slider; no private selector,
                // native engine gain or synthetic output-volume value is involved.
                control.setValue(target, animated: false)
                control.sendActions(for: .valueChanged)
                // Hardware may quantize the value, or the OS may refuse the request.
                // Report the observed output via KVO/readback, not the requested target.
                try? await Task.sleep(for: .milliseconds(120))
                return
            }
            try? await Task.sleep(for: .milliseconds(20))
        }
    }

    func deactivate() {
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) { (modernLocalStorage as? BellLocalNowPlaying27)?.audioSessionDeactivated() }
        #endif
        // A system interruption may have deactivated already. Never restart audio here.
        do {
            try session.setActive(false, options: [.notifyOthersOnDeactivation])
            BellPlaybackDiagnostics.event(.audioDeactivated)
        } catch { BellPlaybackDiagnostics.failure(.audioDeactivationFailed, error: error) }
    }

    func update(context: Context, item: Item, image: UIImage?, snapshot: PlaybackSnapshot,
                canPrevious: Bool, canNext: Bool, canSeek: Bool) {
        guard !Self.usesModernNowPlaying else { return }
        let playing = snapshot.status == .playing
        let loading = snapshot.status == .loading
        let length = snapshot.duration ?? item.duration
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: item.title,
            MPMediaItemPropertyArtist: item.subtitle,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: 1.0,
            MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0,
            MPNowPlayingInfoPropertyMediaType: MPNowPlayingInfoMediaType.audio.rawValue,
            MPNowPlayingInfoPropertyExternalContentIdentifier: item.id
        ]
        if snapshot.elapsedKnown, snapshot.position.isFinite {
            let maximum = length.flatMap { $0.isFinite && $0 > 0 ? $0 : nil } ?? .greatestFiniteMagnitude
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = min(maximum, max(0, snapshot.position))
        }
        if let album = item.album { info[MPMediaItemPropertyAlbumTitle] = album }
        if let length, length.isFinite, length > 0 { info[MPMediaItemPropertyPlaybackDuration] = length }
        if let image { info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: image.size) { _ in image } }
        var allowed: Set<Action.Kind> = [.toggle]
        if !playing && !loading { allowed.insert(.play) }
        if playing || loading { allowed.insert(.pause) }
        if canNext { allowed.insert(.next) }
        if canPrevious { allowed.insert(.previous) }
        if canSeek && !loading && (length ?? 0).isFinite && (length ?? 0) > 0 { allowed.insert(.seek) }
        gate.set(context, allowed: allowed)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        center.playCommand.isEnabled = allowed.contains(.play)
        center.pauseCommand.isEnabled = allowed.contains(.pause)
        center.togglePlayPauseCommand.isEnabled = allowed.contains(.toggle)
        center.nextTrackCommand.isEnabled = allowed.contains(.next)
        center.previousTrackCommand.isEnabled = allowed.contains(.previous)
        center.changePlaybackPositionCommand.isEnabled = allowed.contains(.seek)
    }

    func clear() {
        #if canImport(NowPlaying)
        if #available(iOS 27.0, *) {
            (modernLocalStorage as? BellLocalNowPlaying27)?.clear()
            return
        }
        #endif
        gate.set(nil)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        for (command, _) in commandTokens { command.isEnabled = false }
    }
}

