// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

struct RemoteQueueItem: Identifiable, Equatable, Sendable {
    let id: String
    /// Server media identity, independent of the stable/display row ID and queue occurrence.
    let itemID: String
    let entryID: String?
    let item: Item?
    func matches(mediaID: String, occurrence: String) -> Bool {
        entryID == occurrence && RemoteQueueItem.mediaKey(itemID) == RemoteQueueItem.mediaKey(mediaID)
    }
    static func mediaKey(_ value: String?) -> String? {
        value?.replacingOccurrences(of: "-", with: "").lowercased()
    }
}
struct RemoteDevice: Identifiable, Equatable, Sendable {
    let id: String
    let name: String
    let client: String
    let symbol: String
    let rotation: Int
    let item: Item?
    let position: TimeInterval?
    let paused: Bool
    let canSeek: Bool
    let volume: Int?
    let canSetVolume: Bool
    let canInsertNext: Bool
    let supportsBellHandoff: Bool
    let queue: [RemoteQueueItem]
    let playingEntryID: String?
    var sampledAtMs: Int64 = -1
    var rosterStampMs: Int64 = -1
}
struct RemoteModelState: Equatable, Sendable {
    let outputs: [RemoteDevice]
    let selectedID: String?
    let presentation: RemoteDevice?
    let canDiscover: Bool
    let explicitOutput: Bool
    let hasConnectionIssue: Bool
    let transferBusy: Bool
    let canReturn: Bool
    let canTakeHere: Bool
    var seekPositionMs: Int64 = -1
    var seekRequestedAtMs: Int64 = -1
    static let empty = Self(outputs: [], selectedID: nil, presentation: nil, canDiscover: false,
                            explicitOutput: false, hasConnectionIssue: false, transferBusy: false, canReturn: false, canTakeHere: false)
}
struct ListeningGroup: Identifiable, Equatable, Sendable {
    let id: String
    let name: String
    let participants: [String]
}
struct ListeningModelState: Equatable, Sendable {
    let supported: Bool
    let connected: Bool
    let busy: Bool
    let group: ListeningGroup?
    let groups: [ListeningGroup]
    let repeatMode: String
    let shuffle: Bool
    let confirmationEpoch: Int64
    let hasConfirmedQueue: Bool
    static let empty = Self(supported: false, connected: false, busy: false, group: nil,
                            groups: [], repeatMode: "RepeatNone", shuffle: false, confirmationEpoch: 0, hasConfirmedQueue: false)
}

enum RemoteControl: String, Sendable {
    case pause = "Pause", play = "Unpause", toggle = "PlayPause", stop = "Stop"
    case next = "NextTrack", previous = "PreviousTrack", seek = "Seek"
    var groupCommand: String {
        switch self {
        case .pause: "Pause"
        case .play: "Play"
        case .toggle: "PlayPause"
        case .stop: "ClearQueue"
        case .next: "Next"
        case .previous: "Previous"
        case .seek: "Seek"
        }
    }
}

enum RemoteInsert: String, Sendable {
    case play = "PlayNow", next = "PlayNext", last = "PlayLast"
}

struct NativeVolumeIntent: Sendable {
    let id: Int64
    let identity: Int64
    let percent: Int
}

struct PlaybackDirective: Sendable {
    enum Command: String, Sendable { case load = "Load", pause = "Pause", resume = "Resume", stop = "Stop", revoke = "Revoke" }
    let id: Int64
    let identity: Int64
    let generation: Int64
    let command: Command
    let selection: QueueSelection?
    let shouldPlay: Bool
}


/// Receiver-side snapshot. Only the Kotlin endpoint behind the challenged route creates it.
struct RemoteMixPoint: Equatable, Sendable {
    let identity: Int64
    let device: String
    let epoch: Int64
    let fromID: String
    let fromEntry: String
    let toID: String
    let toEntry: String
    let outgoingMs: Int64
    let incomingMs: Int64
    let progress: Float
    let autoMix: Bool
    let validThrough: ContinuousClock.Instant
    var sampledAtMs: Int64 = -1
    func matches(_ target: RemoteDevice) -> Bool {
        device == target.id && !target.paused && target.supportsBellHandoff &&
            RemoteQueueItem.mediaKey(target.item?.id) == RemoteQueueItem.mediaKey(fromID) &&
            target.playingEntryID == fromEntry && target.queue.contains { $0.matches(mediaID: toID, occurrence: toEntry) }
    }
}
