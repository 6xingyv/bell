// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import BellAudioLink
@preconcurrency import BellCore

typealias BellVocalState = BellFoundationHost.Vocals

struct Stream: Sendable {
    enum Input: Sendable {
        case file(URL)
        case authenticated(url: URL, headerName: String?, headerValue: String?, cacheKey: String?)
        case subsonic(url: URL, user: String, salt: String, token: String, cacheKey: String?)
    }

    // Only the opaque KMP lease lives across operations. Consume it once on
    // the main actor immediately before the audio link's private submission.
    let timeOriginMs: Int64
    let localFile: Bool
    private let obtain: @MainActor @Sendable () -> Input?
    init(timeOriginMs: Int64 = 0, localFile: Bool = false, obtain: @escaping @MainActor @Sendable () -> Input?) {
        self.timeOriginMs = timeOriginMs
        self.localFile = localFile
        self.obtain = obtain
    }
    @MainActor func consume() -> Input? { obtain() }
}

struct LocalSeekTicket: Sendable {
    let milliseconds: Int64
    let generation: Int64
    let transportRevision: Int64
    let priorRevision: Int64
    let wasPaused: Bool
    let admit: @MainActor @Sendable () -> Bool
}

enum LocalSeekSubmission { case accepted, notIssued, cannotVerify }

struct QueueSelection: Sendable {
    let queue: Queue
    let item: Item
    let stream: Stream
    let position: TimeInterval
    let generation: Int64
    let transportRevision: Int64
}

/// One serialized, display-only shared Android/KMP cursor per remote occurrence.
/// Immutable snapshots may share it; native presentation evidence is untouched.
final class BellRemoteDisplayClock: @unchecked Sendable, Equatable {
    private let gate=NSLock()
    private let cursor=BellRemoteVisualCursor()
    static func ==(lhs:BellRemoteDisplayClock,rhs:BellRemoteDisplayClock)->Bool {lhs === rhs}
    func sample(positionMs:Int64,sampledAt:Int64,paused:Bool,seekPositionMs:Int64,seekRequestedAtMs:Int64,maxAgeMs:Int64) {
        gate.withLock {cursor.updateSample(positionMs:positionMs,sampledAt:sampledAt,pausedNow:paused,
            seekPositionMs:seekPositionMs,seekRequestedAtMs:seekRequestedAtMs,maxAgeMs:maxAgeMs)}
    }
    func invalidate() {gate.withLock {cursor.invalidate()}}
    var position:TimeInterval? {
        gate.withLock {let value=cursor.positionMilliseconds();return value >= 0 ? Double(value)/1000:nil}
    }
    var remaining:TimeInterval {gate.withLock {Double(cursor.remainingMilliseconds())/1000}}
}

struct PlaybackSnapshot: Equatable, Sendable {
    enum Seeking: Equatable, Sendable { case unknown, local, reopenLocal, range, forwardOnly }
    enum Status: Equatable, Sendable { case idle, loading, pausing, paused, playing, ended, failed }

    // Only emitted from the matching native presentation clock. It is not a
    // requested seek timestamp, caller-created zero, or transport admission.
    struct Presentation: Equatable, Sendable {
        let position: TimeInterval
        let generation: UInt64
        let mediaRevision: UInt64
        let graphFrame: UInt64
        let receivedAt: ContinuousClock.Instant
    }

    struct PausedSeek: Equatable, Sendable {
        let requestedMs: Int64
        let decodedUs: Int64
    }
    let pausedSeek: PausedSeek?

    let status: Status
    let position: TimeInterval  // Display anchor; cannot authorize KMP reporting.
    let duration: TimeInterval?
    let presentation: Presentation?
    let remoteClock: BellRemoteDisplayClock?
    let remoteClockRevision: UInt64
    let outputQuiescent: Bool
    let elapsedKnown: Bool
    let seeking: Seeking
    let nativeBuffering: Bool?
    let processingLatencyMs: Int64
    struct DirectOverlap: Equatable, Sendable {
        let renderStamp: UInt64
        let outgoingMs: Int64
        let incomingMs: Int64
        let presentation: ContinuousClock.Instant
    }
    let overlapPoint: DirectOverlap?
    let overlapID: UInt64?
    let overlapProgress: Float?
    let overlapAutoMix: Bool
    let pitchSemitones: Int?
    let vocals: BellVocalState?

    init(status: Status, position: TimeInterval = 0, duration: TimeInterval?, presentation: Presentation? = nil,
         outputQuiescent: Bool = false, elapsedKnown: Bool = false, seeking: Seeking = .unknown,
         nativeBuffering: Bool? = nil, processingLatencyMs: Int64 = 0,
         overlapID: UInt64? = nil, overlapProgress: Float? = nil, overlapAutoMix: Bool = false,
         overlapPoint: DirectOverlap? = nil, pausedSeek: PausedSeek? = nil, pitchSemitones: Int? = nil, vocals: BellVocalState? = nil,
         remoteClock: BellRemoteDisplayClock? = nil, remoteClockRevision: UInt64 = 0) {
        self.remoteClock=remoteClock;self.remoteClockRevision=remoteClockRevision
        self.overlapPoint = overlapPoint
        self.pausedSeek = pausedSeek
        self.pitchSemitones = pitchSemitones
        self.vocals = vocals
        self.status = status
        self.position = position
        self.duration = duration
        self.presentation = presentation
        self.outputQuiescent = outputQuiescent
        self.elapsedKnown = elapsedKnown
        self.seeking = seeking
        self.nativeBuffering = nativeBuffering
        self.processingLatencyMs = processingLatencyMs
        self.overlapID = overlapID
        self.overlapProgress = overlapProgress
        self.overlapAutoMix = overlapAutoMix
    }
    // Smooth only visual timing. Never send this inferred value to Core or MediaPlayer.
    var displayClockPosition: TimeInterval? {
        guard elapsedKnown else { return nil }
        if let remoteClock {return remoteClock.position.map {min(duration ?? .infinity,$0)}}
        guard status == .playing, nativeBuffering != true, let presentation else { return position }
        return min(duration ?? .infinity, position + min(0.32, Self.secondsSince(presentation.receivedAt)))
    }
    enum VisualClockRevision: Equatable {case native(UInt64, UInt64),remote(UInt64),none}
    var visualClockRevision: VisualClockRevision {
        if remoteClock != nil {return .remote(remoteClockRevision)}
        if let presentation {return .native(presentation.generation, presentation.mediaRevision)}
        return .none
    }
    private var visualRemaining:TimeInterval {
        guard status == .playing, elapsedKnown, nativeBuffering != true else{return 0}
        if let remoteClock {return remoteClock.remaining}
        if let presentation {return max(0,0.32-Self.secondsSince(presentation.receivedAt))}
        return 0
    }
    var isVisualClockAdvancing:Bool {visualRemaining>0}
    func lyricPaintDates(enabled: Bool, hertz: Double = 30) -> [Date] {
        guard enabled else { return [.distantPast] }
        let now = Date()
        let remaining = visualRemaining
        guard remaining > 0 else { return [.distantPast] }
        let frames = Int(remaining * hertz)
        return (0...frames).map { now.addingTimeInterval(Double($0) / hertz) } +
            [now.addingTimeInterval(remaining + 0.001)]
    }

    private static func secondsSince(_ stamp: ContinuousClock.Instant) -> TimeInterval {
        let delta = (ContinuousClock().now - stamp).components
        return max(0, Double(delta.seconds) + Double(delta.attoseconds) / 1e18)
    }
    static let idle = Self(status: .idle, duration: nil, outputQuiescent: true)
}

struct BellEqualizerProfile {
    /// Exact Bell preset values from domain/model/Equalizer.kt, in 60/230/910/3600/14000 Hz order.
    static let presets: [(name: String, bands: [Int])] = [
        ("flat", [0, 0, 0, 0, 0]),
        ("classical", [4, 2, 0, 2, 4]),
        ("jazz", [4, 2, -2, 2, 5]),
        ("pop", [-1, 2, 4, 1, -2]),
        ("rock", [5, 3, -1, 3, 5])
    ]
    static func bands(_ raw: String) -> [Int] {
        if let preset = presets.first(where: { $0.name == raw }) { return preset.bands }
        if raw.hasPrefix("custom:") {
            let values = raw.dropFirst(7).split(separator: ",", omittingEmptySubsequences: false)
            let parsed = values.compactMap { Int($0) }
            if values.count == 5, parsed.count == 5, parsed.allSatisfy({ (-12...12).contains($0) }) { return parsed }
        }
        return [0, 0, 0, 0, 0]
    }
    static func custom(_ bands: [Int]) -> String {
        "custom:" + bands.map { String(min(12, max(-12, $0))) }.joined(separator: ",")
    }
    static func packed(_ raw: String, enabled: Bool) -> UInt32 {
        guard enabled else { return 0 }
        let gains = bands(raw)
        guard gains.contains(where: { $0 != 0 }) else { return 0 }
        // Foundation Equalizer.configure: five unsigned 5-bit lanes, each dB + 12. Zero bypasses.
        return gains.enumerated().reduce(UInt32(0)) { $0 | (UInt32($1.element + 12) << ($1.offset * 5)) }
    }
}

struct BellLocalAudioPreferences: Equatable {
    let equalizer: UInt32
    let soundCheck: Bool
    let albumGain: Bool
    let wiredSpatial: Bool
    let confirmedBluetoothUID: String?
    let headTracking: Bool
    let roomStrength: Float
}

@MainActor
protocol BellPlayer: AnyObject {
    var snapshot: PlaybackSnapshot { get }
    var onState: (@MainActor (PlaybackSnapshot) -> Void)? { get set }
    var onTransition: (@MainActor (TransitionWitness) -> Void)? { get set }
    func load(_ source: Stream, at position: TimeInterval, duration: TimeInterval?, autostart: Bool,
              confirmPausedSeek: Bool) async throws
    func waitUntilMediaReady() async -> Bool
    func waitUntilOutputParked() async -> Bool
    func prepareTransition(_ ticket: TransitionTicket) async -> Bool
    func cancelTransition(_ id: Int64) async -> Bool
    func acceptTransition(_ witness: TransitionWitness) async -> Bool
    func awaitControlDrain() async
    @discardableResult func resume() -> Bool
    func pause(emergency: Bool) async -> Bool
    func stop()
    func seekInPlace(_ request: LocalSeekTicket) async -> LocalSeekSubmission
    func republishAfterSeek()
    func reprobePausedRoute() async -> (reconfigured: Bool, outputQuiescent: Bool)
    func setSingingGain(_ gain: Float) async -> Bool
    func revokeSinging()
    func vocalsAreNeutral() async -> Bool
    func setPlaybackPitch(_ semitones: Int) async -> Bool
    func clearPlaybackPitch() async -> Bool
    func visualSpectrum() async -> (levels: SIMD3<Float>, sequence: UInt32)?
    func cancelVisualSpectrum()
    func applyLocalAudio(_ settings: BellLocalAudioPreferences)
    func setAudioSessionActive(_ active: Bool)
}
