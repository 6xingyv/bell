// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import UIKit

extension BellModel {
    var meshItem: Item? { displayOverlapArtwork == nil ? displayItem : (displayOverlapItem ?? displayItem) }
    var meshArtwork: UIImage? { displayOverlapArtwork ?? currentArtworkImage }
    var meshArtworkResolved: Bool { displayOverlapArtwork != nil || displayArtworkResolved }
    var meshProgress: Float? { displayOverlapArtwork == nil ? nil : displayOverlapProgress }

    var remoteTargetID: String? {
        guard listening.group == nil else { return nil }
        return remote.selectedID ?? remote.presentation?.id
    }
    var outputDevice: RemoteDevice? {
        guard let id = remoteTargetID else { return nil }
        return remote.presentation?.id == id ? remote.presentation : remote.outputs.first { $0.id == id }
    }

    var displayItem: Item? { remoteTargetID != nil ? outputDevice?.item : presentedItem }

    var displayArtworkResolved: Bool { remoteTargetID != nil ? remoteArtworkResolved : nowPlayingArtworkResolved }
    var displayCanSeek: Bool { remoteTargetID == nil ? canSeek : outputDevice?.canSeek == true && outputDevice?.item != nil }
    var displayCanPrevious: Bool { remoteTargetID == nil ? previousAvailable : outputDevice?.item != nil }
    var displayCanNext: Bool { remoteTargetID == nil ? queue.nextAvailable : outputDevice?.item != nil }

    var previousAvailable: Bool { queue.previousAvailable || (queue.currentID != nil && playerState.position >= 3) }
    var upcomingStart: Int { (queue.entries.firstIndex { $0.id == queue.currentID } ?? -1) + 1 }
    var currentTitle: String? { presentedItem?.title }

    var canInsertNext: Bool { remoteTargetID == nil || outputDevice?.canInsertNext == true }

    var queueShuffle: Bool { listening.group != nil ? listening.shuffle : queue.shuffle }
    var queueRepeat: Queue.Repeat {
        guard listening.group != nil else { return queue.repeatMode }
        let mode = listening.repeatMode.lowercased()
        return mode == "repeatone" ? .one : mode == "repeatall" ? .all : .none
    }
}
