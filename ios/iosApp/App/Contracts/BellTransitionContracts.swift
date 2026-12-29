// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

enum TransitionMode: String, CaseIterable, Identifiable, Sendable {
    case gapless, crossfade, autoMix
    var id: String { rawValue }
}

struct TransitionConfiguration: Sendable {
    let mode: TransitionMode
    let seconds: Int
    let available: Bool
}

struct TransitionTicket: Sendable {
    let id: Int64
    let generation: Int64
    let transportRevision: Int64
    let entryID: String
    let item: Item
    let mode: TransitionMode
    let fadeMs: Int
    let requiresRange: Bool
    let hints: [Int32]?
    let stream: Stream
}

struct TransitionWithdrawal: Sendable {
    let id: Int64
    let generation: Int64
    let transportRevision: Int64
}

struct TransitionWitness: Sendable {
    let id: Int64
    let revision: UInt64
    let sample: PlaybackSnapshot.Presentation
}

struct TransitionCommit: Sendable {
    let generation: Int64
    let transportRevision: Int64
    let entryID: String
    let queue: Queue
}

