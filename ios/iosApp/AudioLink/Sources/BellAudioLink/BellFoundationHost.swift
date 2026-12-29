// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import CFoundationAudio
import Dispatch
import Foundation
import CoreFoundation
import OSLog

@_spi(BellPlaybackDiagnostics)
public enum BellPlaybackDiagnostics {
    public enum Event: String {
        case ticketRequested, ticketReady, ticketFailed, ticketConsumeRequested, ticketConsumed, ticketInvalid
        case kmpSelectionReady, kmpSelectionFailed, kmpTransportConsumed, kmpTransportRejected
        case nativeOfferRejected, nativeEngineInitStarted, nativeEngineInitFailed, nativeEngineInitialized
        case nativeAdmissionRejected, nativeLeaseRevoked, nativeStatusUnavailable, nativeAdmitted, playerAdmissionFailed
        case nativeFileAdmitting, nativeRemoteAdmitting, nativeControlRejected, nativeResumeRequested, resumeRejected
        case decoderReady, decoderWaitTimeout, nativeSourceFailedBeforeReady, nativeSourceFailedAfterReady, firstPresentation
        case presentationTimeout, startupBuffering, bufferingStarted, bufferingEnded, nativeError, outputParkTimeout
        case playbackFailed, directiveFailed, audioInterrupted, routeReprobeDeferred, routeReprobeFailed
        case audioCategoryRequested, audioCategoryFailed
        case spatialArmed, spatialRendering, spatialUnavailable, spatialTrackingFresh, spatialTrackingLost
        case audioActivationRequested, audioActivationFailed, audioActivated, audioDeactivated, audioDeactivationFailed
    }

    private static let enabled: Bool = {
        guard let flag = Bundle.main.object(forInfoDictionaryKey: "BellPlaybackDiagnostics") as? NSNumber,
              CFGetTypeID(flag as CFTypeRef) == CFBooleanGetTypeID() else { return true }
        return flag.boolValue
    }()
    public static var recordsLocalEvents: Bool { enabled }
    private static let log = Logger(subsystem: "com.mocharealm.bell.playback", category: "stages")
    private final class Recorder: @unchecked Sendable {
        private let lock = NSLock()
        private var events: [(Date, String)] = []
        // A fixed cap and short per-event debounce bound the local report even if
        // an application repeatedly hits buffer/state transitions. Never called by render.
        func add(_ line: String) -> Bool {
            lock.lock(); defer { lock.unlock() }
            let now = Date()
            if let previous = events.last(where: { $0.1 == line }),
               now.timeIntervalSince(previous.0) < 0.25 { return false }
            if events.count == 128 { events.removeFirst() }
            events.append((now, line))
            return true
        }
        func snapshot(since: Date) -> [String] {
            lock.lock(); defer { lock.unlock() }
            return events.filter { $0.0 >= since }.map { $0.1 }
        }
    }
    private static let recorder = Recorder()
    private static func record(_ line: String) {
        guard enabled, recorder.add(line) else { return }
        log.notice("\(line, privacy: .public)")
    }
    public static func recentEvents(since: Date) -> [String] { recorder.snapshot(since: since) }
    public static func event(_ event: Event) { record("stage=\(event.rawValue)") }
    public static func seekRequest(targetMs: UInt64, originMs: Int64, local: Bool, inPlace: Bool) {
        record("stage=seek_request target_ms=\(targetMs) origin_ms=\(originMs) local=\(local ? 1 : 0) in_place=\(inPlace ? 1 : 0)")
    }
    public static func seekClock(targetMs: UInt64, mediaUs: UInt64, generation: UInt64, revision: UInt64,
                                 frame: UInt64, rate: UInt32, latency: UInt32) {
        record("stage=seek_clock target_ms=\(targetMs) media_us=\(mediaUs) generation=\(generation) revision=\(revision) graph_frame=\(frame) rate=\(rate) latency_frames=\(latency)")
    }
    public static func coreFailure(_ code: String, status: Int) {
        // Kotlin exports only a typed failure code/http status. Map explicitly;
        // unknown codes are not passed to the log, even if backend-provided.
        let reason: String
        switch code.lowercased().replacingOccurrences(of: "_", with: "") {
        case "invalidplaybacksource": reason = "InvalidPlaybackSource"
        case "sourcenotseekable": reason = "SourceNotSeekable"
        case "notloggedin", "unauthorized", "auth", "forbidden": reason = "Authorization"
        case "invalidserver", "invalidurl", "invalidrequest": reason = "InvalidRequest"
        case "network", "connection", "timeout", "offline", "networkunavailable": reason = "Network"
        case "unsupported", "notfound", "currententry": reason = "Unavailable"
        case "stale": return
        default: reason = "Other"
        }
        let http = (100...599).contains(status) ? status : 0
        record("stage=kmpSelectionFailed domain=KMP http=\(http) reason=\(reason)")
    }
    public static func nativeError(_ reason: String) {
        // fa_engine_error returns a compile-time Zig error identifier, never media metadata.
        let safe = reason.utf8.count <= 64 && !reason.isEmpty && reason.utf8.allSatisfy {
            (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 95
        }
        if safe { record("stage=nativeError domain=zig reason=\(reason)") }
    }
    public static func failure(_ event: Event, error: Error) {
        guard enabled else { return }
        let ns = error as NSError
        let domain: String
        switch ns.domain {
        case NSURLErrorDomain: domain = "URL"
        case NSOSStatusErrorDomain: domain = "OSStatus"
        case NSPOSIXErrorDomain: domain = "POSIX"
        case "AVFoundationErrorDomain": domain = "AVFoundation"
        default: domain = "other"
        }
        let code = domain == "other" ? 0 : ns.code
        record("stage=\(event.rawValue) domain=\(domain) code=\(Int32(clamping: code))")
    }
}

// All C queries/commands run off the UI thread, on the same host control lane.
// The native render callback never calls into this code.
public final class BellFoundationHost: @unchecked Sendable {
    public enum Source: Sendable {
        case file(URL)
        case direct(NativeOffer)
        case remote(url: URL, headerName: String?, headerValue: String?)
        case subsonic(url: URL, username: String, salt: String, token: String)
    }

    /// Move-only C ownership behind a synchronized, non-copyable object.
    /// No credentials can be read from it; unsubmitted offers are discarded.
    public final class NativeOffer: @unchecked Sendable {
        private let lock = NSLock()
        private var value: OpaquePointer?
        private init(_ value: OpaquePointer) { self.value = value }

        public static func http(url: URL, name: String?, value: String?,
                                position: TimeInterval, duration: TimeInterval?, cacheKey: String? = nil, timeOriginMs: Int64 = 0) -> NativeOffer? {
            url.absoluteString.withCString { address in
                BellFoundationHost.cString(name) { key in
                    BellFoundationHost.cString(value) { token in
                        fa_ios_direct_offer_http_v2(address, key, token, BellFoundationHost.milliseconds(position),
                                                    BellFoundationHost.milliseconds(duration ?? 0), UInt64(clamping: timeOriginMs)).map { pointer in
                            BellFoundationHost.cString(cacheKey) { fa_ios_direct_offer_set_cache_key_v1(pointer, $0) }
                            return NativeOffer(pointer)
                        }
                    }
                }
            }
        }

        public static func subsonic(url: URL, user: String, salt: String, token: String,
                                    position: TimeInterval, duration: TimeInterval?, cacheKey: String? = nil, timeOriginMs: Int64 = 0) -> NativeOffer? {
            url.absoluteString.withCString { address in
                user.withCString { login in
                    salt.withCString { nonce in
                        token.withCString { credential in
                            fa_ios_direct_offer_subsonic_v2(address, login, nonce, credential, BellFoundationHost.milliseconds(position),
                                                            BellFoundationHost.milliseconds(duration ?? 0), UInt64(clamping: timeOriginMs)).map { pointer in
                                BellFoundationHost.cString(cacheKey) { fa_ios_direct_offer_set_cache_key_v1(pointer, $0) }
                                return NativeOffer(pointer)
                            }
                        }
                    }
                }
            }
        }

        fileprivate func take() -> OpaquePointer? {
            lock.lock()
            defer { lock.unlock() }
            let current = value
            value = nil
            return current
        }

        deinit {
            if let abandoned = take() { fa_ios_direct_offer_discard_v1(abandoned) }
        }
    }

    /// Non-secret admission fence shared by the MainActor owner and C lane.
    /// Revocation skips queued jobs without waiting for decoder or RT work.
    public final class AdmissionLease: @unchecked Sendable {
        private let lock = NSLock()
        private var valid = true
        public init() {}

        public func revoke() {
            lock.lock()
            valid = false
            lock.unlock()
        }

        fileprivate func canSubmit() -> Bool {
            lock.lock()
            defer { lock.unlock() }
            return valid
        }
    }

    public struct Point: Equatable, Sendable {
        public let position: TimeInterval
        public let generation: UInt64
        public let mediaRevision: UInt64
        public let graphFrame: UInt64
        public let receivedAt: ContinuousClock.Instant
    }

    public struct Transition: Sendable {
        public let id: UInt64
        public let revision: UInt64
        public let sequence: UInt64
        public let point: Point
    }

    public struct PausedSeek: Sendable {
        public let requestedMs: Int64
        public let decodedUs: Int64
    }

    public enum SeekSubmission: Sendable {
        case accepted(afterSequence: UInt64), notIssued, cannotVerify
    }

    public struct OverlapPoint: Sendable {
        public let renderStamp: UInt64
        public let outgoingMs: Int64
        public let incomingMs: Int64
        public let presentation: ContinuousClock.Instant
    }

    // A published graph is evidence of graph admission, not of measured separation quality.
    public enum Vocals: Equatable, Sendable { case available, preparing, active(Float) }

    public struct Snapshot: Sendable {
        public enum Seeking: Sendable { case unknown, local, reopenLocal, range, forwardOnly }
        public enum Status: Equatable, Sendable { case loading, pausing, paused, playing, ended, failed }
        public let status: Status
        public let point: Point?    // Only the matching native presentation clock.
        public let duration: TimeInterval?
        public let outputQuiescent: Bool
        public let sequence: UInt64
        public let seeking: Seeking
        public let buffering: Bool?
        public let processingLatencyMs: Int64
        public let overlapID: UInt64?
        public let overlapProgress: Float?
        public let overlapPoint: OverlapPoint?
        public let pausedSeek: PausedSeek?
        public let overlapAutoMix: Bool
        // Admitted control value; nil means this actual program cannot transpose.
        public let pitchSemitones: Int?
        public let vocals: Vocals?
    }

    public init() {}

    private let serial = DispatchQueue(label: "Bell.foundation.ios", qos: .userInitiated)
    private let clock = ContinuousClock()
    private var engine: OpaquePointer?
    private var timer: DispatchSourceTimer?
    private var observer: (@Sendable (Snapshot) -> Void)?
    private var transitionObserver: (@Sendable (Transition) -> Void)?
    private var acceptedNativeGeneration: UInt64?
    private struct Prepared {
        let id: UInt64
        let outgoingRevision: UInt64
        let outgoingGeneration: UInt64
        let isRemote: Bool
    }
    private var prepared: Prepared?
    private var pendingTransition: Transition?
    private var eventSequence: UInt64 = 0
    private var commandRevision: UInt64 = 0
    private var mediaRevision: UInt64?
    private var expectedPlaying = false
    private var observedDuration: TimeInterval?
    private var latestPoint: Point?
    private var pendingSeekDiagnostic: (target: UInt64, revision: UInt64)?
    private var pausedSeekRequested: UInt64?
    private var pausedSeekUntil: ContinuousClock.Instant?
    private var lastWithdrawn: UInt64?

    private var resumeFloor: Point?
    private var isRemote = false
    private var demandAt: ContinuousClock.Instant?
    private var drainUntil: ContinuousClock.Instant?
    private var terminal: Snapshot.Status?
    private var fading = false
    private var pitchSemitones = 0
    // Accessed only on serial. A nil demand leaves the initially dry graph alone.
    // Never discover a model from Documents/caches/network or on a render callback.
    private static let singingAsset = Bundle.main.url(forResource: "separator", withExtension: "tflite", subdirectory: "Singing")
    private var rejectedSingingAsset = false
    private struct VocalDemand {
        let scope: AdmissionLease
        let revision, generation, route: UInt64
        let gain: Float
    }
    private var vocalDemand: VocalDemand?
    private var vocalRoute: UInt64?
    private var nextVocalProbe: ContinuousClock.Instant?
    private var observedDecoderReady = false
    private var observedStartupBuffering = false
    private var observedBuffering: Bool?
    private var observedStatusUnavailable = false

    private struct LocalAudio: Equatable, Sendable {
        let equalizer: UInt32
        let replayGain: Bool
        let albumGain: Bool
        let wiredSpatial: Bool
        let confirmedBluetoothUID: String?
        let headTracking: Bool
        let roomStrength: Float
        static let unchanged = Self(equalizer: 0, replayGain: false, albumGain: false, wiredSpatial: false, confirmedBluetoothUID:nil,headTracking:false,roomStrength: 0)
    }
    private var localAudio = LocalAudio.unchanged
    private var audioSessionActive = false
    private var remainingSpatialProbes = 0
    private var spatialEpoch: UInt64?
    private var nextSpatialCheck: ContinuousClock.Instant?
    private var spatialRenderReported = false
    private var spatialTrackingReported = false

    public func applyLocalAudio(equalizer: UInt32, replayGain: Bool, albumGain: Bool, wiredSpatial: Bool,
                                confirmedBluetoothUID: String? = nil,headTracking: Bool = false,roomStrength: Float) {
        let next = LocalAudio(equalizer: equalizer, replayGain: replayGain, albumGain: albumGain,
                              wiredSpatial: wiredSpatial, confirmedBluetoothUID: confirmedBluetoothUID,headTracking:headTracking,roomStrength: roomStrength.isFinite ? min(1, max(0, roomStrength)) : 0)
        serial.async {
            let previous = self.localAudio
            guard previous != next else { return }
            self.localAudio = next
            guard let engine = self.engine else { return }
            self.applyAudioProfile(engine, replacing: previous)
            if previous.wiredSpatial != next.wiredSpatial || previous.confirmedBluetoothUID != next.confirmedBluetoothUID ||
                previous.headTracking != next.headTracking {
                self.spatialEpoch=nil;self.nextSpatialCheck=nil
                self.disableSpatial(engine,sessionActive:self.audioSessionActive)
                if next.wiredSpatial { self.scheduleSpatialProbes(engine) }
                else {
                    self.remainingSpatialProbes = 0
                    self.disableSpatial(engine,sessionActive:self.audioSessionActive)
                }
            }
        }
    }

    public func setAudioSessionActive(_ active: Bool) {
        serial.async {
            guard active != self.audioSessionActive else { return }
            self.audioSessionActive = active
            self.vocalRoute = nil
            self.nextVocalProbe = nil
            if !active, let engine = self.engine { _ = self.neutralizeVocals(engine) }
            guard let engine = self.engine, self.localAudio.wiredSpatial else { return }
            if active { self.scheduleSpatialProbes(engine) }
            else {
                self.remainingSpatialProbes = 0
                self.disableSpatial(engine,sessionActive:false)
            }
        }
    }

    private func applyAudioProfile(_ engine: OpaquePointer, replacing previous: LocalAudio) {
        if localAudio.equalizer != previous.equalizer { fa_engine_equalizer(engine, localAudio.equalizer) }
        if localAudio.albumGain != previous.albumGain { _ = fa_engine_album_replay_gain(engine, localAudio.albumGain) }
        if localAudio.replayGain != previous.replayGain { _ = fa_engine_replay_gain(engine, localAudio.replayGain) }
        if localAudio.roomStrength != previous.roomStrength { fa_engine_set_room_tail_strength(engine, localAudio.roomStrength) }
    }

    private func scheduleSpatialProbes(_ engine: OpaquePointer) {
        guard expectedPlaying, terminal == nil, audioSessionActive, localAudio.wiredSpatial else { return }
        // First apply synchronously on the host control lane; bounded retries use the *existing*
        // playback timer while RemoteIO attaches. Never create a settings-only timer or activate AVAudioSession here.
        remainingSpatialProbes = 4
        probeSpatial(engine)
    }

    private func disableSpatial(_ engine: OpaquePointer,sessionActive:Bool) {
        remainingSpatialProbes=0;spatialEpoch=nil;nextSpatialCheck=nil
        spatialRenderReported=false;spatialTrackingReported=false
        _ = fa_ios_engine_set_headphones_v2(engine,false,sessionActive,nil,false)
    }

    private func probeSpatial(_ engine: OpaquePointer) {
        guard remainingSpatialProbes > 0, expectedPlaying, terminal == nil,
              audioSessionActive, localAudio.wiredSpatial else {remainingSpatialProbes=0;return}
        remainingSpatialProbes -= 1
        let armed: Bool
        if let uid=localAudio.confirmedBluetoothUID {
            armed=uid.withCString {fa_ios_engine_set_headphones_v2(engine,true,true,$0,localAudio.headTracking)}
        } else {armed=fa_ios_engine_set_headphones_v2(engine,true,true,nil,localAudio.headTracking)}
        if armed {
            remainingSpatialProbes=0
            BellPlaybackDiagnostics.event(.spatialArmed)
        } else if remainingSpatialProbes==0 {BellPlaybackDiagnostics.event(.spatialUnavailable)}
    }

    private func checkSpatialRoute(_ engine: OpaquePointer) {
        guard expectedPlaying,terminal==nil,audioSessionActive,localAudio.wiredSpatial else{return}
        if let nextSpatialCheck,clock.now<nextSpatialCheck{return}
        nextSpatialCheck=clock.now + .seconds(1)
        var route=fa_ios_output_route_status_v1()
        guard fa_ios_engine_output_route_status_v1(engine,true,&route) else{
            if spatialEpoch != nil {disableSpatial(engine,sessionActive:audioSessionActive)}
            return
        }
        if spatialEpoch != route.route_epoch {
            spatialEpoch=route.route_epoch
            spatialRenderReported=false;spatialTrackingReported=false
            scheduleSpatialProbes(engine)
            return // the pre-authorization snapshot is no longer authoritative
        }
        let rendering=route.flags & UInt32(FA_IOS_ROUTE_HRTF_RENDERING) != 0
        let tracking=rendering && localAudio.headTracking && (fa_engine_head_pose_capabilities(engine) & UInt32(FA_POSE_CAP_TRACKING_FRESH) != 0)
        var confirmed=fa_ios_output_route_status_v1()
        guard fa_ios_engine_output_route_status_v1(engine,true,&confirmed),confirmed.route_epoch==route.route_epoch,
              (confirmed.flags & UInt32(FA_IOS_ROUTE_HRTF_RENDERING)) == (route.flags & UInt32(FA_IOS_ROUTE_HRTF_RENDERING)) else{return}
        if rendering && !spatialRenderReported {BellPlaybackDiagnostics.event(.spatialRendering)}
        spatialRenderReported=rendering
        if tracking != spatialTrackingReported {
            BellPlaybackDiagnostics.event(tracking ? .spatialTrackingFresh:.spatialTrackingLost)
            spatialTrackingReported=tracking
        }
    }

    public func load(_ stream: Source, position: TimeInterval, duration: TimeInterval?, paused: Bool,
                     confirmPausedSeek: Bool, lease: AdmissionLease,
                     observer: @escaping @Sendable (Snapshot) -> Void,
                     transition: @escaping @Sendable (Transition) -> Void) async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                guard lease.canSubmit() else { BellPlaybackDiagnostics.event(.nativeLeaseRevoked); wait.resume(returning: false); return }
                self.commandRevision &+= 1
                self.stopTimer()
                self.observer = observer
                self.transitionObserver = transition
                self.prepared = nil
                self.pendingTransition = nil
                self.acceptedNativeGeneration = nil
                self.mediaRevision = nil
                self.latestPoint = nil
                self.pendingSeekDiagnostic = nil
                self.pausedSeekRequested = nil
                self.pausedSeekUntil = nil
                self.resumeFloor = nil
                self.terminal = nil
                self.observedDecoderReady = false
                self.observedStartupBuffering = false
                self.observedBuffering = nil
                self.observedStatusUnavailable = false
                self.fading = false
                self.drainUntil = nil
                self.expectedPlaying = !paused
                self.demandAt = paused ? nil : self.clock.now
                self.observedDuration = duration
                self.isRemote = false
                self.remainingSpatialProbes = 0
                let newEngine = self.engine == nil
                if newEngine {
                    BellPlaybackDiagnostics.event(.nativeEngineInitStarted)
                    self.engine = fa_engine_create(false)
                    if self.engine != nil { BellPlaybackDiagnostics.event(.nativeEngineInitialized) }
                }
                guard let engine = self.engine else {
                    BellPlaybackDiagnostics.event(.nativeEngineInitFailed)
                    wait.resume(returning: false)
                    return
                }

                _ = fa_engine_stop(engine)
                self.disableSpatial(engine,sessionActive:self.audioSessionActive)
                guard lease.canSubmit() else { BellPlaybackDiagnostics.event(.nativeLeaseRevoked); wait.resume(returning: false); return }
                guard self.neutralizeVocals(engine), self.resetPitch(on: engine) else {
                    BellPlaybackDiagnostics.event(.nativeControlRejected)
                    BellPlaybackDiagnostics.nativeError(String(cString: fa_engine_error(engine)))
                    wait.resume(returning: false); return
                }
                if newEngine { self.applyAudioProfile(engine, replacing: .unchanged) }
                let accepted: Bool
                switch stream {
                case .file(let url):
                    BellPlaybackDiagnostics.event(.nativeFileAdmitting)
                    accepted = url.withUnsafeFileSystemRepresentation { path in
                        guard let path else { return false }
                        guard fa_engine_play_path(engine, path, paused || position > 0) else { return false }
                        if position > 0 || confirmPausedSeek {
                            guard fa_engine_seek(engine, Int64(Self.milliseconds(position))) else {
                                _ = fa_engine_stop(engine)
                                return false
                            }
                            if !paused { fa_engine_pause(engine, false) }
                        }
                        return true
                    }
                case .direct(let offer):
                    BellPlaybackDiagnostics.event(.nativeRemoteAdmitting)
                    self.isRemote = true
                    accepted = offer.take().map { fa_ios_engine_play_direct_offer_v1(engine, $0, paused) } ?? false
                case .remote, .subsonic:
                    // Retained only as the known strict-Range successor API;
                    // a load accepts only an opaque C14 direct offer.
                    accepted = false
                }
                let leaseValid = accepted && lease.canSubmit()
                guard accepted, leaseValid, self.captureRevision(engine) else {
                    BellPlaybackDiagnostics.event(!accepted ? .nativeAdmissionRejected :
                                                  !leaseValid ? .nativeLeaseRevoked : .nativeStatusUnavailable)
                    BellPlaybackDiagnostics.nativeError(String(cString: fa_engine_error(engine)))
                    _ = fa_engine_stop(engine)
                    wait.resume(returning: false)
                    return
                }
                if (position > 0 || confirmPausedSeek), let revision = self.mediaRevision {
                    self.pendingSeekDiagnostic = (Self.milliseconds(position), revision)
                }
                // Only an explicit paused seek on this same occurrence
                // requests the C15 decoder proof. Initial loads never do.
                if paused && confirmPausedSeek {
                    self.pausedSeekRequested = Self.milliseconds(position)
                    self.pausedSeekUntil = self.clock.now + .seconds(4)
                }
                if self.expectedPlaying {self.scheduleSpatialProbes(engine)}
                self.publish()
                if self.expectedPlaying || self.pausedSeekRequested != nil { self.startTimer() }
                BellPlaybackDiagnostics.event(.nativeAdmitted)
                wait.resume(returning: true)
            }
        }
    }

    // A paused admission already requested park. Observe it without sending another
    // pause (which would invalidate a paused-seek proof or its polling timer).
    public func waitUntilOutputParked() async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                guard let revision = self.mediaRevision else { wait.resume(returning: false); return }
                self.pollAdmissionPark(token: self.commandRevision, revision: revision,
                                       until: self.clock.now + .seconds(2), wait: wait)
            }
        }
    }

    private func pollAdmissionPark(token: UInt64, revision: UInt64, until: ContinuousClock.Instant,
                                   wait: CheckedContinuation<Bool, Never>) {
        guard token == commandRevision, mediaRevision == revision, !expectedPlaying, let engine else {
            wait.resume(returning: false); return
        }
        if outputIsParked(engine) { disableSpatial(engine,sessionActive:audioSessionActive);wait.resume(returning: true);return }
        guard clock.now < until else {
            BellPlaybackDiagnostics.event(.outputParkTimeout)
            wait.resume(returning: false); return
        }
        serial.asyncAfter(deadline: .now() + .milliseconds(36)) {
            self.pollAdmissionPark(token: token, revision: revision, until: until, wait: wait)
        }
    }

    public func waitUntilMediaReady() async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                guard let revision = self.mediaRevision else { wait.resume(returning: false); return }
                self.pollMediaReady(token: self.commandRevision, revision: revision,
                                    until: self.clock.now + .seconds(4), wait: wait)
            }
        }
    }

    private func pollMediaReady(token: UInt64, revision: UInt64, until: ContinuousClock.Instant,
                                wait: CheckedContinuation<Bool, Never>) {
        guard token == commandRevision, mediaRevision == revision, let engine, terminal == nil else {
            wait.resume(returning: false)
            return
        }
        var status = fa_ios_transport_status_v1()
        if fa_ios_engine_transport_status_v1(engine, &status), status.media_revision == revision {
            if status.flags & UInt32(FA_IOS_TRANSPORT_SOURCE_FAILED) != 0 {
                BellPlaybackDiagnostics.nativeError(String(cString: fa_engine_error(engine)))
                self.publish()
                wait.resume(returning: false); return
            }
            if status.flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) != 0 {
                publish()
                wait.resume(returning: true)
                return
            }
        }
        guard clock.now < until else { BellPlaybackDiagnostics.event(.decoderWaitTimeout); wait.resume(returning: false); return }
        serial.asyncAfter(deadline: .now() + .milliseconds(36)) {
            self.pollMediaReady(token: token, revision: revision, until: until, wait: wait)
        }
    }

    public func resume() {
        serial.async {
            guard let engine = self.engine, self.mediaRevision != nil, self.terminal == nil else { BellPlaybackDiagnostics.event(.resumeRejected); return }
            BellPlaybackDiagnostics.event(.nativeResumeRequested)
            self.commandRevision &+= 1
            self.expectedPlaying = true
            self.pausedSeekRequested = nil
            self.pausedSeekUntil = nil
            self.fading = false
            self.drainUntil = nil
            self.resumeFloor = self.latestPoint
            self.demandAt = self.clock.now
            fa_engine_pause(engine, false)
            self.scheduleSpatialProbes(engine)
            self.startTimer()
            self.publish()
        }
    }

    // Only the system interruption/route handler is permitted to park immediately.
    // A user pause submits fade/drain and waits for a verified native park bit.
    public func pause(emergency: Bool) async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                self.commandRevision &+= 1
                let token = self.commandRevision
                self.expectedPlaying = false
                self.demandAt = nil
                guard let engine = self.engine else {
                    wait.resume(returning: true)
                    return
                }
                self.vocalRoute = nil
                self.nextVocalProbe = nil
                _ = self.neutralizeVocals(engine)
                let until = self.clock.now + .seconds(2)
                self.fading = !emergency
                self.drainUntil = until
                if emergency {
                    // The request bool is admission, not physical RemoteIO quiet.
                    guard fa_ios_engine_pause_and_quiesce(engine) else { self.disableSpatial(engine,sessionActive:self.audioSessionActive);wait.resume(returning:false);return }
                } else {
                    fa_engine_pause(engine, true)
                }
                self.pollPark(token: token, until: until, wait: wait)
            }
        }
    }

    private func pollPark(token: UInt64, until: ContinuousClock.Instant, wait: CheckedContinuation<Bool, Never>) {
        guard token == commandRevision, !expectedPlaying else { wait.resume(returning: false); return }
        guard let engine else { wait.resume(returning: true); return }
        let parked = mediaRevision != nil ? publish() : outputIsParked(engine)
        if parked || clock.now >= until {
            disableSpatial(engine,sessionActive:audioSessionActive)
            stopTimer()
            if parked { fading = false; drainUntil = nil }
            wait.resume(returning: parked)
            return
        }
        serial.asyncAfter(deadline: .now() + .milliseconds(36)) {
            self.pollPark(token: token, until: until, wait: wait)
        }
    }

    public func seekLocal(milliseconds: Int64, wasPaused: Bool) async -> SeekSubmission {
        await withCheckedContinuation { wait in
            serial.async {
                guard milliseconds >= 0, let engine = self.engine, !self.isRemote, self.terminal == nil,
                      let beforeRevision = self.mediaRevision, let beforeGeneration = self.acceptedNativeGeneration,
                      self.prepared == nil, self.pendingTransition == nil, wasPaused == !self.expectedPlaying else {
                    wait.resume(returning: .notIssued)
                    return
                }
                self.commandRevision &+= 1
                self.stopTimer()
                // A failed native submit might already have mutated the decoder.
                // Keep its timestamp fenced; the caller recovers from checkpoint.
                guard self.neutralizeVocals(engine), fa_engine_seek(engine, milliseconds), self.captureRevision(engine),
                      self.mediaRevision != beforeRevision, self.acceptedNativeGeneration == beforeGeneration else {
                    wait.resume(returning: .cannotVerify)
                    return
                }
                self.latestPoint = nil
                self.pendingSeekDiagnostic = nil
                self.resumeFloor = nil
                self.pausedSeekRequested = wasPaused ? UInt64(milliseconds) : nil
                self.pausedSeekUntil = wasPaused ? self.clock.now + .seconds(4) : nil
                if let revision = self.mediaRevision {
                    BellPlaybackDiagnostics.seekRequest(targetMs: UInt64(milliseconds), originMs: 0, local: true, inPlace: true)
                    self.pendingSeekDiagnostic = (UInt64(milliseconds), revision)
                }
                self.demandAt = self.expectedPlaying ? self.clock.now : nil
                // The Swift owner adopts the new KMP revision before asking us
                // to publish any newly decoded sample.
                wait.resume(returning: .accepted(afterSequence: self.eventSequence))
            }
        }
    }

    public func republishAfterSeek() {
        serial.async {
            self.publish()
            if self.expectedPlaying || self.pausedSeekRequested != nil { self.startTimer() }
        }
    }

    public struct RouteObservation: Sendable {
        public let reconfigured: Bool
        public let outputQuiescent: Bool
    }

    public func reprobePausedRoute() async -> RouteObservation {
        await withCheckedContinuation { wait in
            serial.async {
                guard let engine = self.engine else {
                    wait.resume(returning: RouteObservation(reconfigured: true, outputQuiescent: true))
                    return
                }
                guard !self.expectedPlaying, self.terminal == nil, self.outputIsParked(engine) else {
                    wait.resume(returning: RouteObservation(reconfigured: false, outputQuiescent: false))
                    return
                }
                let token = self.commandRevision
                let changed = fa_engine_set_output_layout(engine, 0, 0)
                if !changed { BellPlaybackDiagnostics.nativeError(String(cString: fa_engine_error(engine))) }
                // A route change can replace the physical AudioUnit. Old-device
                // proof does not authorize AVAudioSession deactivation afterward.
                self.pollReprobedRoute(token: token, changed: changed, until: self.clock.now + .seconds(2), wait: wait)
            }
        }
    }

    private func pollReprobedRoute(token: UInt64, changed: Bool, until: ContinuousClock.Instant,
                                    wait: CheckedContinuation<RouteObservation, Never>) {
        guard token == commandRevision, !expectedPlaying, let engine else {
            wait.resume(returning: RouteObservation(reconfigured: false, outputQuiescent: false))
            return
        }
        let parked = outputIsParked(engine)
        if parked || clock.now >= until {
            if parked { publish() }
            wait.resume(returning: RouteObservation(reconfigured: changed, outputQuiescent: parked))
            return
        }
        serial.asyncAfter(deadline: .now() + .milliseconds(36)) {
            self.pollReprobedRoute(token: token, changed: changed, until: until, wait: wait)
        }
    }

    private func outputIsParked(_ engine: OpaquePointer) -> Bool {
        var value = fa_ios_transport_status_v1()
        return fa_ios_engine_transport_status_v1(engine, &value) &&
            (mediaRevision == nil || value.media_revision == mediaRevision) &&
            value.flags & UInt32(FA_IOS_TRANSPORT_OUTPUT_QUIESCENT) != 0
    }

    public func prepareTransition(_ source: Source, id: UInt64, duration: TimeInterval?, fadeMs: UInt32,
                                  supportsAutoMix: Bool, hints: [Int32]?, requiresRange: Bool,
                                  lease: AdmissionLease, submission: AdmissionLease) async -> Bool {
        guard id != 0, hints == nil || hints?.count == 10 else { return false }
        return await withCheckedContinuation { wait in
            serial.async {
                guard lease.canSubmit(), submission.canSubmit(), let engine = self.engine, self.expectedPlaying, self.terminal == nil,
                      self.prepared == nil, self.pendingTransition == nil, let revision = self.mediaRevision,
                      let point = self.latestPoint, self.resumeFloor == nil,
                      // The global gain is not deck- or generation-scoped. Clear it before arming
                      // the native segue; never let the next decoder inherit the old track’s demand.
                      self.neutralizeVocals(engine), fa_engine_crossfade(engine, fadeMs, supportsAutoMix) else {
                    wait.resume(returning: false)
                    return
                }
                let durationMs = Self.milliseconds(duration ?? 0)
                let submit: (UnsafePointer<Int32>?) -> Bool = { pointer in
                    guard lease.canSubmit(), submission.canSubmit() else { return false }
                    switch source {
                    case .file(let url):
                        return url.withUnsafeFileSystemRepresentation { path in
                            guard let path else { return false }
                            return fa_ios_engine_prepare_path_transition_v1(engine, path, id, pointer)
                        }
                    case .direct(let offer):
                        guard let value = offer.take() else { return false }
                        return fa_ios_engine_prepare_direct_offer_v2(engine, value, id, pointer, requiresRange)
                    case .remote(let url, let name, let value):
                        return url.absoluteString.withCString { cURL in
                            Self.cString(name) { header in Self.cString(value) { token in
                                requiresRange
                                ? fa_ios_engine_prepare_http_transition_v1(engine, cURL, header, token, durationMs, id, pointer)
                                : fa_ios_engine_prepare_http_direct_transition_v1(engine, cURL, header, token, durationMs, id, pointer)
                            } }
                        }
                    case .subsonic(let url, let user, let salt, let token):
                        return url.absoluteString.withCString { cURL in
                            user.withCString { cUser in salt.withCString { cSalt in token.withCString { cToken in
                                requiresRange
                                ? fa_ios_engine_prepare_subsonic_http_transition_v1(engine, cURL, cUser, cSalt, cToken, durationMs, id, pointer)
                                : fa_ios_engine_prepare_subsonic_http_direct_transition_v1(engine, cURL, cUser, cSalt, cToken, durationMs, id, pointer)
                            } } }
                        }
                    }
                }
                let accepted = hints.map { $0.withUnsafeBufferPointer { submit($0.baseAddress) } } ?? submit(nil)
                if accepted {
                    let isNetwork: Bool
                    if case .file = source { isNetwork = false } else { isNetwork = true }
                    self.prepared = Prepared(id: id, outgoingRevision: revision, outgoingGeneration: point.generation, isRemote: isNetwork)
                    self.startTimer()
                }
                wait.resume(returning: accepted)
            }
        }
    }

    public func cancelTransition(_ id: UInt64) async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                // A destroyed engine cannot own the proposed input. A native
                // admission or undecided state is never a cancellation receipt.
                if self.lastWithdrawn == id || self.engine == nil { wait.resume(returning: true); return }
                guard let engine = self.engine, let prepared = self.prepared, prepared.id == id else {
                    wait.resume(returning: false)
                    return
                }
                if self.pendingTransition?.id == id { wait.resume(returning: false); return }
                _ = fa_ios_engine_withdraw_transition_v1(engine, prepared.outgoingRevision, id)
                self.pollWithdrawal(id: id, revision: prepared.outgoingRevision, until: self.clock.now + .milliseconds(3800), wait: wait)
            }
        }
    }

    private func pollWithdrawal(id: UInt64, revision: UInt64, until: ContinuousClock.Instant,
                                wait: CheckedContinuation<Bool, Never>) {
        guard let engine else { wait.resume(returning: true); return }
        guard prepared?.id == id, prepared?.outgoingRevision == revision, pendingTransition == nil else {
            wait.resume(returning: false)
            return
        }
        let result = fa_ios_engine_transition_state_v1(engine, revision, id)
        if result == UInt32(FA_IOS_TRANSITION_WITHDRAWN) {
            lastWithdrawn = id
            prepared = nil
            publish()
            wait.resume(returning: true)
            return
        }
        if result == UInt32(FA_IOS_TRANSITION_COMMITTED) || clock.now >= until {
            publish()
            wait.resume(returning: false)
            return
        }
        serial.asyncAfter(deadline: .now() + .milliseconds(34)) {
            self.pollWithdrawal(id: id, revision: revision, until: until, wait: wait)
        }
    }

    public func acceptTransition(id: UInt64, revision: UInt64) async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                guard let prepared = self.prepared, prepared.id == id,
                      let event = self.pendingTransition, event.id == id, event.revision == revision,
                      self.mediaRevision == prepared.outgoingRevision else { wait.resume(returning: false); return }
                self.mediaRevision = event.revision
                self.acceptedNativeGeneration = event.point.generation
                self.isRemote = prepared.isRemote
                self.latestPoint = event.point
                self.resumeFloor = nil
                self.prepared = nil
                self.pendingTransition = nil
                self.publish()
                wait.resume(returning: true)
            }
        }
    }

    public func awaitControlDrain() async {
        await withCheckedContinuation { (wait: CheckedContinuation<Void, Never>) in
            serial.async { wait.resume() }
        }
    }

    private func readTransition(_ engine: OpaquePointer, current: fa_ios_transport_status_v1,
                                outgoing: UInt64) {
        guard pendingTransition == nil, let prepared, prepared.outgoingRevision == outgoing, let transitionObserver else { return }
        var observed = fa_ios_presented_transition_v1()
        guard fa_ios_engine_presented_transition_v1(engine, &observed), observed.transition_id == prepared.id,
              observed.media_revision == current.media_revision,
              observed.point.generation == current.playback.generation,
              observed.point.generation != prepared.outgoingGeneration,
              observed.point.render_time_ns != 0, observed.point.sample_rate > 0 else { return }
        let point = Point(position: Double(observed.point.media_time_us) / 1_000_000, generation: observed.point.generation,
                          mediaRevision: observed.media_revision, graphFrame: observed.point.graph_frame, receivedAt: clock.now)
        eventSequence &+= 1
        let handoff = Transition(id: prepared.id, revision: observed.media_revision, sequence: eventSequence, point: point)
        pendingTransition = handoff
        transitionObserver(handoff)
    }

    /// Checks the current *actual* output and negotiated callback PCM, not the song’s
    /// declaration, window route picker, or advertised maximum. Cache while off, discard
    /// on route/session park; verify again across model preparation and while active.
    private func checkedVocalRoute(_ engine: OpaquePointer, force: Bool) -> UInt64? {
        guard audioSessionActive else { return nil }
        if !force, let nextVocalProbe, clock.now < nextVocalProbe { return vocalRoute }
        var route = fa_ios_output_route_status_v1()
        var output = fa_output_info()
        let wanted = UInt32(FA_IOS_ROUTE_SESSION_ACTIVE) | UInt32(FA_IOS_ROUTE_SINGLE_PORT)
        if fa_ios_engine_output_route_status_v1(engine, true, &route), route.flags & wanted == wanted,
           route.output_channels == 2, route.hardware_sample_rate.isFinite, route.hardware_sample_rate > 0,
           fa_engine_output_info(engine, &output), output.callback.channels == 2, output.callback.rate > 0 {
            vocalRoute = route.route_epoch
        } else { vocalRoute = nil }
        // All callers are non-RT. No extra timer or audio-session activation.
        nextVocalProbe = clock.now + .seconds(vocalDemand == nil && vocalRoute != nil ? 60 : 2)
        return vocalRoute
    }

    private func vocalProgram(_ engine: OpaquePointer, transport: fa_ios_transport_status_v1,
                              generation: UInt64, forceRoute: Bool, capabilities: UInt32? = nil) -> UInt64? {
        guard !rejectedSingingAsset, terminal == nil, expectedPlaying, !fading,
              prepared == nil, pendingTransition == nil, resumeFloor == nil, audioSessionActive,
              transport.state == 1, transport.media_revision == mediaRevision,
              acceptedNativeGeneration == generation, latestPoint?.generation == generation,
              transport.playback.generation == generation,
              transport.flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) != 0,
              transport.flags & UInt32(FA_IOS_TRANSPORT_SOURCE_FAILED) == 0 else { return nil }
        let bits = capabilities ?? fa_ios_engine_separator_status_v1(engine)
        let want = UInt32(FA_IOS_SEPARATOR_RUNTIME) | UInt32(FA_IOS_SEPARATOR_STEREO_PROGRAM)
        guard bits & want == want, bits & UInt32(FA_IOS_SEPARATOR_AUTHORED_LANE) == 0,
              Self.singingAsset != nil else { return nil }
        return checkedVocalRoute(engine, force: forceRoute)
    }

    @discardableResult private func neutralizeVocals(_ engine: OpaquePointer) -> Bool {
        guard vocalDemand != nil else { return true }
        guard fa_ios_engine_set_vocal_gain_v1(engine, 1) else { return false }
        // Do not unload/flush active delay or tear down independent AutoMix stem demand.
        vocalDemand = nil
        return true
    }

    private func vocalSnapshot(_ engine: OpaquePointer, transport: fa_ios_transport_status_v1,
                               status: Snapshot.Status, capabilities: UInt32) -> Vocals? {
        guard status == .playing, let route = vocalProgram(engine, transport: transport,
                  generation: transport.playback.generation, forceRoute: false, capabilities: capabilities) else {
            _ = neutralizeVocals(engine); return nil
        }
        guard let d = vocalDemand else { return .available }
        guard d.scope.canSubmit(), d.revision == transport.media_revision,
              d.generation == transport.playback.generation, d.route == route else {
            return neutralizeVocals(engine) ? .available : nil
        }
        return capabilities & UInt32(FA_IOS_SEPARATOR_READY_GRAPH) != 0 ? .active(d.gain) : .preparing
    }

    /// The absolute resource is validated by the native adapter (digest, size, tensors);
    /// two private interpreters are built on this control lane, never MainActor/CoreAudio.
    public func setVocalGain(_ gain: Float, generation: UInt64, lease: AdmissionLease, scope: AdmissionLease) async -> Bool {
        guard gain.isFinite, gain >= 0, gain < 1 else { return false }
        return await withCheckedContinuation { wait in
            serial.async {
                guard lease.canSubmit(), scope.canSubmit(), let engine = self.engine,
                      let revision = self.mediaRevision, let asset = Self.singingAsset else {
                    wait.resume(returning: false); return
                }
                var status = fa_ios_transport_status_v1()
                let newScope = self.vocalDemand?.scope !== scope
                guard fa_ios_engine_transport_status_v1(engine, &status),
                      let route = self.vocalProgram(engine, transport: status, generation: generation, forceRoute: newScope)
                else { wait.resume(returning: false); return }
                let bound = UInt32(FA_IOS_SEPARATOR_MODELS_BOUND)
                if fa_ios_engine_separator_status_v1(engine) & bound == 0 {
                    let result = asset.withUnsafeFileSystemRepresentation { path -> UInt32 in
                        guard let path else { return UInt32(FA_IOS_SEPARATOR_ASSET_REJECTED) }
                        return fa_ios_engine_configure_separator_v1(engine, path)
                    }
                    if result == UInt32(FA_IOS_SEPARATOR_ASSET_REJECTED) ||
                       result == UInt32(FA_IOS_SEPARATOR_MODEL_UNUSABLE) { self.rejectedSingingAsset = true }
                    guard result == UInt32(FA_IOS_SEPARATOR_OK) else {
                        self.publish(); wait.resume(returning: false); return
                    }
                }
                guard lease.canSubmit(), scope.canSubmit(), fa_ios_engine_transport_status_v1(engine, &status),
                      status.media_revision == revision,
                      self.vocalProgram(engine, transport: status, generation: generation, forceRoute: newScope) == route,
                      fa_ios_engine_separator_status_v1(engine) & bound != 0,
                      fa_ios_engine_set_vocal_gain_v1(engine, gain) else { wait.resume(returning: false); return }
                self.vocalDemand = VocalDemand(scope: scope, revision: revision, generation: generation, route: route, gain: gain)
                if newScope { self.nextVocalProbe = nil }
                self.pollVocalGraph(scope: scope, lease: lease, until: self.clock.now + .seconds(3), wait: wait)
            }
        }
    }

    private func pollVocalGraph(scope: AdmissionLease, lease: AdmissionLease, until: ContinuousClock.Instant,
                                wait: CheckedContinuation<Bool, Never>) {
        guard let engine, let demand = vocalDemand, demand.scope === scope else {
            wait.resume(returning: false); return
        }
        var status = fa_ios_transport_status_v1()
        guard lease.canSubmit(), scope.canSubmit(), fa_ios_engine_transport_status_v1(engine, &status),
              status.media_revision == demand.revision,
              vocalProgram(engine, transport: status, generation: demand.generation, forceRoute: false) == demand.route else {
            _ = neutralizeVocals(engine); publish(); wait.resume(returning: false); return
        }
        if fa_ios_engine_separator_status_v1(engine) & UInt32(FA_IOS_SEPARATOR_READY_GRAPH) != 0 {
            publish(); wait.resume(returning: true); return
        }
        guard clock.now < until else {
            _ = neutralizeVocals(engine); publish(); wait.resume(returning: false); return
        }
        // Yield the serial lane between observations. A pause, stop, or revoked owner
        // is never held hostage by a graph wait; bound alone is not an enabled state.
        serial.asyncAfter(deadline: .now() + .milliseconds(40)) {
            self.pollVocalGraph(scope: scope, lease: lease, until: until, wait: wait)
        }
    }

    public func revokeVocalScope(_ scope: AdmissionLease) {
        serial.async {
            guard self.vocalDemand?.scope === scope, let engine = self.engine else { return }
            _ = self.neutralizeVocals(engine)
            self.publish()
        }
    }

    public func vocalsAreNeutral() async -> Bool {
        await withCheckedContinuation { wait in
            serial.async { wait.resume(returning: self.vocalDemand == nil) }
        }
    }

    public func setPitch(_ semitones: Int, generation: UInt64, lease: AdmissionLease) async -> Bool {
        guard (-6...6).contains(semitones) else { return false }
        return await withCheckedContinuation { wait in
            serial.async {
                guard lease.canSubmit(), let engine = self.engine, let revision = self.mediaRevision,
                      self.terminal == nil, self.pendingTransition == nil,
                      self.latestPoint?.generation == generation,
                      self.acceptedNativeGeneration == generation else { wait.resume(returning: false); return }
                var status = fa_ios_transport_status_v1()
                guard fa_ios_engine_transport_status_v1(engine, &status), status.media_revision == revision,
                      status.playback.generation == generation,
                      status.flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) != 0,
                      status.flags & UInt32(FA_IOS_TRANSPORT_SOURCE_FAILED) == 0,
                      self.pitchProgramSupported(engine) else { wait.resume(returning: false); return }
                if self.pitchSemitones == semitones { wait.resume(returning: true); return }
                // Pitch is a native graph control. The optional LiteRT
                // runtime/model bits are intentionally irrelevant here.
                guard lease.canSubmit(), fa_ios_engine_set_pitch_v1(engine, Int32(semitones)) else {
                    wait.resume(returning: false); return
                }
                self.pitchSemitones = semitones
                self.publish()
                wait.resume(returning: true)
            }
        }
    }

    public func clearPitch(lease: AdmissionLease) async -> Bool {
        await withCheckedContinuation { wait in
            serial.async {
                // stop() has already parked/destroyed the native engine and
                // reset this value on this serial lane. An idle host has no
                // live admission lease, but a real neutral state needs no
                // mutation to be confirmed for entering a listening group.
                if self.pitchSemitones == 0 { wait.resume(returning: true); return }
                guard lease.canSubmit(), let engine = self.engine else {
                    wait.resume(returning: false); return
                }
                let changed = self.pitchSemitones != 0
                let cleared = self.resetPitch(on: engine)
                if changed && cleared { self.publish() }
                wait.resume(returning: cleared)
            }
        }
    }

    private func pitchProgramSupported(_ engine: OpaquePointer, bits: UInt32? = nil) -> Bool {
        let capabilities = bits ?? fa_ios_engine_separator_status_v1(engine)
        return capabilities & UInt32(FA_IOS_SEPARATOR_STEREO_PROGRAM) != 0 &&
               capabilities & UInt32(FA_IOS_SEPARATOR_AUTHORED_LANE) == 0
    }

    private func resetPitch(on engine: OpaquePointer) -> Bool {
        guard pitchSemitones != 0 else { return true }
        guard fa_ios_engine_set_pitch_v1(engine, 0) else { return false }
        pitchSemitones = 0
        return true
    }

    public func visualSpectrum() async -> (levels: SIMD3<Float>, sequence: UInt32)? {
        await withCheckedContinuation { wait in
            serial.async {
                guard let engine = self.engine, self.expectedPlaying, self.terminal == nil,
                      self.mediaRevision != nil else { wait.resume(returning: nil); return }
                var bands = fa_spectrum_power()
                guard fa_engine_visual_spectrum(engine, &bands), bands.sequence != 0 else {
                    wait.resume(returning: nil)
                    return
                }
                wait.resume(returning: (SIMD3(bands.low, bands.mid, bands.high), bands.sequence))
            }
        }
    }

    public func cancelVisualSpectrum() {
        serial.async {
            if let engine = self.engine { _ = fa_ios_engine_cancel_visual_spectrum_v1(engine) }
        }
    }

    public func stop() {
        serial.async {
            self.commandRevision &+= 1
            self.observer = nil
            self.transitionObserver = nil
            let destroyedReservation = self.prepared?.id
            self.prepared = nil
            self.pendingTransition = nil
            self.acceptedNativeGeneration = nil
            self.mediaRevision = nil
            self.latestPoint = nil
            self.pendingSeekDiagnostic = nil
            self.resumeFloor = nil
            self.expectedPlaying = false
            self.pausedSeekRequested = nil
            self.pausedSeekUntil = nil
            self.observedDuration = nil
            self.isRemote = false
            self.fading = false
            self.demandAt = nil
            self.drainUntil = nil
            self.terminal = nil
            self.pitchSemitones = 0
            self.vocalDemand = nil
            self.vocalRoute = nil
            self.nextVocalProbe = nil
            self.remainingSpatialProbes=0;self.spatialEpoch=nil;self.nextSpatialCheck=nil
            self.spatialRenderReported=false;self.spatialTrackingReported=false
            self.stopTimer()
            if let engine = self.engine {
                _ = fa_engine_stop(engine)
                fa_engine_destroy(engine)
                self.engine = nil
                if let destroyedReservation { self.lastWithdrawn = destroyedReservation }
            }
        }
    }

    private func captureRevision(_ engine: OpaquePointer) -> Bool {
        var value = fa_ios_transport_status_v1()
        guard fa_ios_engine_transport_status_v1(engine, &value) else { return false }
        mediaRevision = value.media_revision
        acceptedNativeGeneration = value.playback.generation
        return true
    }

    private func startTimer() {
        guard timer == nil else { return }
        let source = DispatchSource.makeTimerSource(queue: serial)
        source.schedule(deadline: .now() + .milliseconds(65), repeating: .milliseconds(230), leeway: .milliseconds(45))
        source.setEventHandler { [weak self] in self?.pollTimer() }
        timer = source
        source.resume()
    }

    private func pollTimer() {
        if let engine {
            if remainingSpatialProbes > 0 {probeSpatial(engine)}
            checkSpatialRoute(engine)
        }
        let parked = publish()
        if !expectedPlaying && pausedSeekRequested == nil &&
            (parked || (drainUntil.map { clock.now >= $0 } ?? true)) {
            if let engine {disableSpatial(engine,sessionActive:audioSessionActive)}
            stopTimer()
        }
    }

    private func stopTimer() {
        timer?.cancel()
        timer = nil
    }

    private func beginTerminal(_ status: Snapshot.Status, _ engine: OpaquePointer) {
        guard terminal == nil else { return }
        terminal = status
        remainingSpatialProbes=0
        _ = neutralizeVocals(engine)
        expectedPlaying = false
        fading = false
        demandAt = nil
        drainUntil = clock.now + .seconds(2)
        // EOF drains already-submitted audio. On failure allow an ordinary park,
        // never synthesise a position by running the emergency pause path.
        if status == .failed { fa_engine_pause(engine, true) }
        startTimer()
    }

    private func newerThan(_ reference: Point, _ point: Point) -> Bool {
        reference.mediaRevision != point.mediaRevision || reference.generation != point.generation || point.graphFrame > reference.graphFrame
    }

    @discardableResult
    private func publish() -> Bool {
        guard let engine, let observer, let mediaRevision else { return false }
        var values = fa_ios_transport_status_v1()
        guard fa_ios_engine_transport_status_v1(engine, &values) else {
            if !observedStatusUnavailable { BellPlaybackDiagnostics.event(.nativeStatusUnavailable); observedStatusUnavailable = true }
            return false
        }
        observedStatusUnavailable = false
        if values.media_revision != mediaRevision ||
            (acceptedNativeGeneration.map { values.playback.generation != $0 } ?? false) {
            _ = neutralizeVocals(engine)
            readTransition(engine, current: values, outgoing: mediaRevision)
            // While the Swift/KMP owner reconciles the native handoff, the
            // old program's observer can't publish the new program under it.
            return false
        }
        let flags = values.flags
        let parked = flags & UInt32(FA_IOS_TRANSPORT_OUTPUT_QUIESCENT) != 0
        if !observedDecoderReady, flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) != 0 {
            observedDecoderReady = true
            BellPlaybackDiagnostics.event(.decoderReady)
        }
        if let point = matchedPresentation(engine, values), latestPoint.map({ newerThan($0, point) }) ?? true {
            if latestPoint == nil { BellPlaybackDiagnostics.event(.firstPresentation) }
            latestPoint = point
            if let floor = resumeFloor, newerThan(floor, point) { resumeFloor = nil }
        }
        if fading && parked { fading = false; drainUntil = nil }
        let startupElapsed = demandAt.map { clock.now - $0 > .seconds(30) } ?? false
        let sourceFailed = flags & UInt32(FA_IOS_TRANSPORT_SOURCE_FAILED) != 0
        if sourceFailed || (expectedPlaying && (latestPoint == nil || resumeFloor != nil) && startupElapsed) {
            if terminal == nil {
                BellPlaybackDiagnostics.nativeError(String(cString: fa_engine_error(engine)))
                BellPlaybackDiagnostics.event(sourceFailed
                    ? (observedDecoderReady ? .nativeSourceFailedAfterReady : .nativeSourceFailedBeforeReady)
                    : .presentationTimeout)
            }
            beginTerminal(.failed, engine)
        } else if values.state == 0, expectedPlaying, latestPoint != nil, resumeFloor == nil {
            beginTerminal(.ended, engine)
        }
        if values.playback.duration_ms > 0,
            latestPoint != nil || flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) != 0 {
            observedDuration = Double(values.playback.duration_ms) / 1000
        }

        let status: Snapshot.Status
        if let terminal { status = terminal }
        else if !expectedPlaying {
            if fading && !parked { status = .pausing }
            else if parked || values.state == 2 { status = .paused }
            else { status = .pausing }
        } else if values.state == 1, latestPoint != nil, resumeFloor == nil {
            status = .playing
        } else { status = .loading }

        let seeking: Snapshot.Seeking
        if status == .failed || status == .ended || flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) == 0 { seeking = .unknown }
        else if flags & UInt32(FA_IOS_TRANSPORT_REMOTE_RANGE) != 0 { seeking = .range }
        else if flags & UInt32(FA_IOS_TRANSPORT_REMOTE_SEQUENTIAL) != 0 { seeking = .forwardOnly }
        else if flags & UInt32(FA_IOS_TRANSPORT_LOCAL_REOPEN) != 0 { seeking = .reopenLocal }
        else { seeking = isRemote ? .unknown : .local }

        // Report only a typed native underrun for an already-rendered
        // accepted source. Ticket acceptance/buffering at initial startup is
        // not an authentic listening-group underrun or a Ready transition.
        let buffering: Bool? = if terminal == nil, latestPoint != nil {
            if expectedPlaying && values.state == 3 { true }
            else if values.state == 1 || parked { false }
            else { nil }
        } else { nil }
        if expectedPlaying, terminal == nil, latestPoint == nil, !observedStartupBuffering {
            observedStartupBuffering = true
            BellPlaybackDiagnostics.event(.startupBuffering)
        }
        if let buffering, observedBuffering != buffering {
            if buffering || observedBuffering == true { BellPlaybackDiagnostics.event(buffering ? .bufferingStarted : .bufferingEnded) }
            observedBuffering = buffering
        }
        let latency = buffering != nil ? Int64(fa_engine_processing_latency_ms(engine)) : 0
        let readStart = clock.now
        var overlap = fa_presented_overlap_point_v1()
        let validatedOverlap: Bool
        if let prepared, expectedPlaying, terminal == nil,
           fa_engine_presented_overlap_v1(engine, &overlap), overlap.next_transition_id == prepared.id,
           overlap.generation == values.playback.generation, overlap.progress.isFinite {
            validatedOverlap = true
        } else { validatedOverlap = false }
        let readEnd = clock.now
        var overlapPoint: OverlapPoint?
        if validatedOverlap, status == .playing, overlap.device_clock == 1, overlap.mode == 1 || overlap.mode == 2,
           overlap.progress > 0, overlap.progress <= 1, overlap.render_time_ns > 0,
           let observed = Int64(exactly: overlap.observed_time_ns), let predicted = Int64(exactly: overlap.presentation_time_ns),
           observed > 0, predicted > 0, readStart.duration(to: readEnd) <= .milliseconds(2),
           (-250_000_000...250_000_000).contains(predicted - observed),
           let outgoing = Int64(exactly: overlap.outgoing_us / 1000), let incoming = Int64(exactly: overlap.incoming_us / 1000) {
            let midpoint = readStart.advanced(by: readStart.duration(to: readEnd) / 2)
            overlapPoint = OverlapPoint(renderStamp: overlap.render_time_ns, outgoingMs: outgoing, incomingMs: incoming,
                                        presentation: midpoint.advanced(by: .nanoseconds(predicted - observed)))
        }
        var pausedSeek: PausedSeek?
        if let requested = pausedSeekRequested {
            var decoded = fa_ios_paused_seek_point_v1()
            if status == .paused, parked, fa_ios_engine_paused_seek_point_v1(engine, &decoded),
               decoded.media_revision == mediaRevision, decoded.generation == values.playback.generation,
               decoded.requested_ms == requested,
               let request = Int64(exactly: requested), let actual = Int64(exactly: decoded.decoded_position_us) {
                pausedSeek = PausedSeek(requestedMs: request, decodedUs: actual)
                pausedSeekRequested = nil
                pausedSeekUntil = nil
            } else if terminal != nil || pausedSeekUntil.map({ clock.now >= $0 }) != false {
                pausedSeekRequested = nil
                pausedSeekUntil = nil
            }
        }
        let readyForPitch = flags & UInt32(FA_IOS_TRANSPORT_MEDIA_READY) != 0 &&
                            latestPoint?.generation == values.playback.generation && terminal == nil
        let capabilities = readyForPitch ? fa_ios_engine_separator_status_v1(engine) : 0
        let supportsPitch = readyForPitch && pitchProgramSupported(engine, bits: capabilities)
        if readyForPitch && !supportsPitch && pitchSemitones != 0 { _ = resetPitch(on: engine) }

        eventSequence &+= 1
        observer(Snapshot(status: status, point: latestPoint, duration: observedDuration,
                          outputQuiescent: parked, sequence: eventSequence, seeking: seeking,
                          buffering: buffering, processingLatencyMs: latency,
                          overlapID: validatedOverlap ? overlap.next_transition_id : nil,
                          overlapProgress: validatedOverlap ? min(1,max(0,overlap.progress)) : nil,
                          overlapPoint: overlapPoint, pausedSeek: pausedSeek, overlapAutoMix: validatedOverlap && overlap.mode == 2,
                          pitchSemitones: supportsPitch && (status == .playing || status == .paused) ? pitchSemitones : nil,
                          vocals: vocalSnapshot(engine, transport: values, status: status, capabilities: capabilities)))
        return parked
    }

    private func matchedPresentation(_ engine: OpaquePointer, _ status: fa_ios_transport_status_v1) -> Point? {
        guard status.flags & UInt32(FA_IOS_TRANSPORT_PRESENTATION_READY) != 0 else { return nil }
        var clockValue = fa_presentation_clock()
        guard fa_engine_presentation_clock(engine, &clockValue),
              clockValue.generation == status.playback.generation,
              clockValue.render_time_ns != 0, clockValue.sample_rate > 0 else { return nil }
        // Verify that the independent clock read didn't race a native media change.
        var after = fa_ios_transport_status_v1()
        guard fa_ios_engine_transport_status_v1(engine, &after), after.media_revision == status.media_revision,
              after.playback.generation == clockValue.generation,
              after.flags & UInt32(FA_IOS_TRANSPORT_PRESENTATION_READY) != 0 else { return nil }
        if let pending = pendingSeekDiagnostic, pending.revision == status.media_revision {
            pendingSeekDiagnostic = nil
            BellPlaybackDiagnostics.seekClock(targetMs: pending.target, mediaUs: clockValue.media_time_us,
                generation: clockValue.generation, revision: status.media_revision, frame: clockValue.graph_frame,
                rate: clockValue.sample_rate, latency: clockValue.latency_frames)
        }
        return Point(position: Double(clockValue.media_time_us) / 1_000_000, generation: clockValue.generation,
                     mediaRevision: status.media_revision, graphFrame: clockValue.graph_frame, receivedAt: clock.now)
    }

    private static func milliseconds(_ seconds: TimeInterval) -> UInt64 {
        guard seconds.isFinite, seconds > 0 else { return 0 }
        return UInt64((min(seconds, 31_536_000) * 1000).rounded())
    }

    private static func cString<R>(_ value: String?, _ callback: (UnsafePointer<CChar>?) -> R) -> R {
        if let value { return value.withCString { callback($0) } }
        return callback(nil)
    }
}

