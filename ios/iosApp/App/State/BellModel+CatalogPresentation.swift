// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

extension BellModel {
    var ordinaryShelves: [CollectionKind] { [.recentlyAdded,.playlists,.artists,.albums,.songs,.downloaded] }
    static func libraryKind(_ token: String) -> CollectionKind? {
        let unsigned = token.hasPrefix("-") ? String(token.dropFirst()) : token
        let value = unsigned.hasPrefix("route:") ? String(unsigned.dropFirst(6)) : unsigned
        return value == "recent" ? .recentlyAdded : CollectionKind(rawValue:value)
    }
    private var sectionOptions: [(CollectionKind,Bool)] {
        var seen = Set<CollectionKind>()
        var entries: [(CollectionKind,Bool)] = []
        for token in sectionTokens {
            guard let kind=Self.libraryKind(token),ordinaryShelves.contains(kind),seen.insert(kind).inserted else { continue }
            entries.append((kind,!token.hasPrefix("-")))
        }
        if !seen.contains(.recentlyAdded) { entries.insert((.recentlyAdded,true),at:0) }
        for kind in ordinaryShelves where kind != .recentlyAdded && !seen.contains(kind) { entries.append((kind,kind != .songs)) }
        return entries
    }
    var librarySectionOrder: [CollectionKind] { sectionOptions.map { $0.0 } }
    var shownLibraryShelves: [CollectionKind] { sectionOptions.compactMap { $0.1 ? $0.0 : nil } }

    var offlineLibraryShelves: [CollectionKind] { [.albums,.artists,.playlists,.songs,.favorites] }
    private var offlineSectionOptions: [(CollectionKind,Bool)] {
        let setting = appliedSettings["library.offlineSections"] ?? ""
        var seen = Set<CollectionKind>()
        var result: [(CollectionKind,Bool)] = []
        for value in setting.split(separator:",") {
            let token=String(value)
            guard let kind=Self.libraryKind(token),offlineLibraryShelves.contains(kind),seen.insert(kind).inserted else {continue}
            result.append((kind,!token.hasPrefix("-")))
        }
        for kind in offlineLibraryShelves where !seen.contains(kind) {result.append((kind,true))}
        return result
    }
    var offlineLibrarySectionOrder: [CollectionKind] { offlineSectionOptions.map { $0.0 } }
    var shownOfflineLibraryShelves: [CollectionKind] { offlineSectionOptions.compactMap { $0.1 ? $0.0 : nil } }

    func isPinned(_ item: Item) -> Bool { pins.contains { $0.id == item.id } }

    func canQueue(_ item: Item) -> Bool {
        item.kind == .track && (item.allowsServerActions || (remoteTargetID == nil && listening.group == nil))
    }

    func favorite(_ item: Item) -> Bool { favoriteOverrides[item.id] ?? item.favorite }
}
