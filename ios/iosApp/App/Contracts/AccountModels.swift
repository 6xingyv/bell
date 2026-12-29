// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation

struct Account: Equatable, Sendable {
    let name: String
    let serverName: String
    let address: String
    let service: String
}

enum ServerKind: String, CaseIterable, Identifiable, Sendable {
    case automatic = "", jellyfin = "Jellyfin", emby = "Emby", subsonic = "Subsonic", plex = "Plex"
    var id: String { rawValue }
}

struct AccountChoice: Identifiable, Sendable {
    let id: String
    let name: String
    let server: String
    let service: String
    let isCurrent: Bool
}

struct AccountProfile: Sendable {
    let isAdministrator: Bool
    let serverName: String
    let hasQuickConnect: Bool
    let canChangePassword: Bool
    let canEditAvatar: Bool
    let canManageDevices: Bool
}

struct ServerConfiguration: Sendable {
    let active: String
    let addresses: [String]
    let addressAssist: Bool
}

struct AccountDevice: Identifiable, Sendable {
    let id: String
    let name: String
    let app: String
    let isCurrent: Bool
    let symbol: String?
    let rotation: Int
}
