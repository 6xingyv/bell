// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@_spi(BellPlaybackDiagnostics) import BellAudioLink
import Foundation

@MainActor
final class NativeBellPlayer: BellPlayer {
    private(set) var snapshot = PlaybackSnapshot.idle
    var onState: (@MainActor (PlaybackSnapshot) -> Void)?
    var onTransition: (@MainActor (TransitionWitness) -> Void)?
    private var ticket: UInt64 = 0
    private var observedSequence: UInt64 = 0
    private var admitted = false
    private var seekFenced = false
    private let driver = BellFoundationHost()
    private var physicalLease = BellFoundationHost.AdmissionLease()
    private var singingLease: BellFoundationHost.AdmissionLease?

    func load(_ source: Stream, at position: TimeInterval, duration: TimeInterval?, autostart: Bool,
              confirmPausedSeek: Bool) async throws {
        revokeSinging()
        physicalLease.revoke()
        let currentLease = BellFoundationHost.AdmissionLease()
        physicalLease = currentLease
        ticket &+= 1
        let request = ticket
        observedSequence = 0
        admitted = false
        seekFenced = false
        // Intention/admission never contains a requested timeline point.
        commit(.init(status: .loading, duration: duration))
        try Task.checkCancellation()
        BellPlaybackDiagnostics.event(.ticketConsumeRequested)
        guard let transport = source.consume() else {
            BellPlaybackDiagnostics.event(.ticketInvalid)
            throw BellScreenError.playback
        }
        BellPlaybackDiagnostics.event(.ticketConsumed)
        guard let input = Self.nativeSource(transport, position: position, duration: duration, timeOriginMs: source.timeOriginMs) else {
            BellPlaybackDiagnostics.event(.nativeOfferRejected)
            throw BellScreenError.playback
        }
        if position.isFinite && (position > 0 || confirmPausedSeek) {
            let targetMs = UInt64((min(max(position, 0), 31_536_000) * 1000).rounded())
            BellPlaybackDiagnostics.seekRequest(targetMs: targetMs, originMs: source.timeOriginMs,
                                                local: source.localFile, inPlace: false)
        }
        let accepted = await withTaskCancellationHandler {
            await driver.load(input, position: position, duration: duration, paused: !autostart,
                                         confirmPausedSeek: confirmPausedSeek, lease: currentLease, observer: { [weak self] value in
            Task { @MainActor [weak self] in
                guard let self, self.ticket == request, value.sequence > self.observedSequence else { return }
                self.observedSequence = value.sequence
                guard !self.seekFenced else { return }
                let status: PlaybackSnapshot.Status
                switch value.status {
                case .loading: status = .loading
                case .pausing: status = .pausing
                case .paused: status = .paused
                case .playing: status = .playing
                case .ended: status = .ended
                case .failed: status = .failed
                }
                if status == .failed || status == .ended { self.admitted = false }
                let seeking: PlaybackSnapshot.Seeking
                switch value.seeking {
                case .unknown: seeking = .unknown
                case .local: seeking = .local
                case .reopenLocal: seeking = .reopenLocal
                case .range: seeking = .range
                case .forwardOnly: seeking = .forwardOnly
                }
                let point = value.point.map {
                    PlaybackSnapshot.Presentation(position: $0.position, generation: $0.generation,
                                                  mediaRevision: $0.mediaRevision, graphFrame: $0.graphFrame, receivedAt: $0.receivedAt)
                }
                self.commit(.init(status: status, position: point?.position ?? 0, duration: value.duration,
                                  presentation: point, outputQuiescent: value.outputQuiescent,
                                  elapsedKnown: point != nil, seeking: seeking,
                                  nativeBuffering: value.buffering, processingLatencyMs: value.processingLatencyMs,
                                  overlapID: value.overlapID, overlapProgress: value.overlapProgress,
                                  overlapAutoMix: value.overlapAutoMix,
                                  overlapPoint: value.overlapPoint.map {
                                      .init(renderStamp: $0.renderStamp, outgoingMs: $0.outgoingMs,
                                            incomingMs: $0.incomingMs, presentation: $0.presentation)
                                  },
                                  pausedSeek: value.pausedSeek.map {
                                      .init(requestedMs: $0.requestedMs, decodedUs: $0.decodedUs)
                                  }, pitchSemitones: value.pitchSemitones, vocals: value.vocals))
            }
        }, transition: { [weak self] value in
            Task { @MainActor [weak self] in
                guard let self, self.ticket == request, !self.seekFenced, value.sequence > self.observedSequence,
                      let id = Int64(exactly: value.id) else { return }
                // C publishes both types on one serial event sequence.
                // A delayed outgoing snapshot must not relabel itself as incoming.
                self.observedSequence = value.sequence
                let sample = PlaybackSnapshot.Presentation(position: value.point.position, generation: value.point.generation,
                                                           mediaRevision: value.point.mediaRevision, graphFrame: value.point.graphFrame, receivedAt: value.point.receivedAt)
                self.onTransition?(TransitionWitness(id: id, revision: value.revision, sample: sample))
            }
            })
        } onCancel: { currentLease.revoke() }
        try Task.checkCancellation()
        guard ticket == request else { throw CancellationError() }
        guard accepted, snapshot.status != .failed else {
            BellPlaybackDiagnostics.event(.playerAdmissionFailed)
            throw BellScreenError.playback
        }
        admitted = true
    }

    private static func nativeSource(_ transport: Stream.Input, position: TimeInterval, duration: TimeInterval?, timeOriginMs: Int64 = 0) -> BellFoundationHost.Source? {
        switch transport {
        case .file(let url): return .file(url)
        case .authenticated(let url, let name, let value, let key):
            return BellFoundationHost.NativeOffer.http(url: url, name: name, value: value,
                                                       position: position, duration: duration, cacheKey: key, timeOriginMs: timeOriginMs).map { .direct($0) }
        case .subsonic(let url, let user, let salt, let token, let key):
            return BellFoundationHost.NativeOffer.subsonic(url: url, user: user, salt: salt, token: token,
                                                           position: position, duration: duration, cacheKey: key, timeOriginMs: timeOriginMs).map { .direct($0) }
        }
    }

    func prepareTransition(_ prepared: TransitionTicket) async -> Bool {
        guard admitted, !seekFenced, prepared.id > 0, !Task.isCancelled,
              let native = prepared.stream.consume().flatMap({
                  Self.nativeSource($0, position: 0, duration: prepared.item.duration)
              }) else { return false }
        let owner = physicalLease
        let submission = BellFoundationHost.AdmissionLease()
        return await withTaskCancellationHandler {
            await driver.prepareTransition(native, id: UInt64(prepared.id),
                duration: prepared.item.duration, fadeMs: UInt32(min(12_000,max(0,prepared.fadeMs))),
                supportsAutoMix: prepared.mode == .autoMix, hints: prepared.hints, requiresRange: prepared.requiresRange,
                lease: owner, submission: submission)
        } onCancel: { submission.revoke() }
    }

    func cancelTransition(_ id: Int64) async -> Bool {
        guard id > 0 else { return false }
        return await driver.cancelTransition(UInt64(id))
    }

    func acceptTransition(_ witness: TransitionWitness) async -> Bool {
        guard witness.id > 0 else { return false }
        let request = ticket
        let accepted = await driver.acceptTransition(id: UInt64(witness.id), revision: witness.revision)
        return accepted && request == ticket
    }

    func awaitControlDrain() async { await driver.awaitControlDrain() }

    func waitUntilOutputParked() async -> Bool {
        let revision = ticket
        guard admitted else { return false }
        let parked = await driver.waitUntilOutputParked()
        return parked && ticket == revision && admitted && !Task.isCancelled
    }

    func waitUntilMediaReady() async -> Bool {
        let revision = ticket
        guard admitted else { return false }
        let ready = await driver.waitUntilMediaReady()
        return ready && ticket == revision && admitted && !Task.isCancelled
    }

    @discardableResult
    func resume() -> Bool {
        guard admitted else { BellPlaybackDiagnostics.event(.resumeRejected); return false }
        driver.resume()
        return true
    }

    func pause(emergency: Bool) async -> Bool {
        revokeSinging()
        return await driver.pause(emergency: emergency)
    }

    func stop() {
        revokeSinging()
        physicalLease.revoke()
        ticket &+= 1
        observedSequence = 0
        admitted = false
        seekFenced = false
        driver.stop()
        commit(.idle)
    }

    func seekInPlace(_ request: LocalSeekTicket) async -> LocalSeekSubmission {
        let ownership = ticket
        guard admitted, !seekFenced, !Task.isCancelled, snapshot.seeking == .local,
              snapshot.status == .playing || snapshot.status == .paused else { return .notIssued }
        revokeSinging()
        seekFenced = true
        let result = await driver.seekLocal(milliseconds: request.milliseconds, wasPaused: request.wasPaused)
        guard ownership == ticket else { return .cannotVerify }
        switch result {
        case .accepted(let afterSequence):
            observedSequence = max(observedSequence, afterSequence)
            // Main actor applies the KMP revision before the next snapshot.
            return .accepted
        case .notIssued:
            seekFenced = false
            driver.republishAfterSeek()
            return .notIssued
        case .cannotVerify:
            return .cannotVerify
        }
    }

    func republishAfterSeek() {
        seekFenced = false
        driver.republishAfterSeek()
    }

    func reprobePausedRoute() async -> (reconfigured: Bool, outputQuiescent: Bool) {
        let result = await driver.reprobePausedRoute()
        return (result.reconfigured, result.outputQuiescent)
    }

    func setSingingGain(_ gain: Float) async -> Bool {
        guard admitted, !seekFenced, !Task.isCancelled, snapshot.status == .playing,
              snapshot.vocals != nil, let point = snapshot.presentation else { return false }
        let owner = ticket
        let scope = singingLease ?? BellFoundationHost.AdmissionLease()
        singingLease = scope
        let accepted = await driver.setVocalGain(gain, generation: point.generation, lease: physicalLease, scope: scope)
        return accepted && !Task.isCancelled && ticket == owner && singingLease === scope
    }

    func revokeSinging() {
        guard let scope = singingLease else { return }
        singingLease = nil
        scope.revoke() // Synchronous even if the serial lane is still constructing the interpreters.
        driver.revokeVocalScope(scope)
    }

    func vocalsAreNeutral() async -> Bool { await driver.vocalsAreNeutral() }

    func setPlaybackPitch(_ semitones: Int) async -> Bool {
        guard admitted, !seekFenced, !Task.isCancelled, snapshot.pitchSemitones != nil,
              let point = snapshot.presentation else { return false }
        let request = ticket
        let changed = await driver.setPitch(semitones, generation: point.generation, lease: physicalLease)
        return changed && ticket == request
    }

    func clearPlaybackPitch() async -> Bool {
        let request = ticket
        let cleared = await driver.clearPitch(lease: physicalLease)
        return cleared && ticket == request
    }

    func visualSpectrum() async -> (levels: SIMD3<Float>, sequence: UInt32)? {
        await driver.visualSpectrum()
    }

    func cancelVisualSpectrum() { driver.cancelVisualSpectrum() }

    func applyLocalAudio(_ settings: BellLocalAudioPreferences) {
        driver.applyLocalAudio(equalizer: settings.equalizer, replayGain: settings.soundCheck,
                               albumGain: settings.albumGain, wiredSpatial: settings.wiredSpatial,
                                confirmedBluetoothUID: settings.confirmedBluetoothUID, headTracking: settings.headTracking,
                               roomStrength: settings.roomStrength)
    }

    func setAudioSessionActive(_ active: Bool) {
        if !active { revokeSinging() }
        driver.setAudioSessionActive(active)
    }

    private func commit(_ value: PlaybackSnapshot) {
        guard snapshot != value else { return }
        snapshot = value
        onState?(value)
    }
}

