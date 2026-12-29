// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

struct Queue: Equatable, Sendable {
    struct Stamp: Equatable, Sendable {
        let owner: Int64
        let revision: Int64
        let generation: Int64
    }
    // The synthetic signed-out/initial queue has no owner.
    var stamp: Stamp? = nil
    struct Entry: Identifiable, Hashable, Sendable {
        let id: String
        let item: Item
    }
    enum Repeat: String, Sendable { case none, all, one }
    let entries: [Entry]
    let currentID: String?
    let previousAvailable: Bool
    let nextAvailable: Bool
    let history: [Entry]
    let shuffle: Bool
    let repeatMode: Repeat
    let autoPlay: Bool
    let canAdvance: Bool
    let manualUpcomingCount: Int
    let station: Item?

    var current: Entry? { entries.first { $0.id == currentID } }
    static let empty = Self(entries: [], currentID: nil, previousAvailable: false, nextAvailable: false,
                            history: [], shuffle: false, repeatMode: .none, autoPlay: false, canAdvance: false,
                            manualUpcomingCount: 0, station: nil)
}
