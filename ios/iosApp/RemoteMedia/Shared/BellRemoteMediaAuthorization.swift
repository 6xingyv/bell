// SPDX-License-Identifier: LicenseRef-Mocha-1.0
import Foundation
import Security
import OSLog

/// A separate, single-route authorization stored solely in the signed shared
/// Keychain group. Never encode this type into RemoteMediaSessionAttributes.
struct BellRemoteMediaGrant: Codable, Equatable, Sendable {
    let sessionID: String
    let trackID: String
    let sessionJSON: String
    let deviceID: String
    let itemID: String
    let entryID: String?
    let expiresAt: Date

    var valid: Bool {
        UUID(uuidString: sessionID) != nil && UUID(uuidString: trackID) != nil &&
        !sessionJSON.isEmpty && !deviceID.isEmpty && !itemID.isEmpty &&
        expiresAt.timeIntervalSinceNow > 0 && expiresAt.timeIntervalSinceNow <= 15 * 60 + 5
    }

    /// Renewal of the same authority does not invalidate an in-flight command.
    func sameAuthority(_ other: Self) -> Bool {
        sessionID == other.sessionID && trackID == other.trackID &&
        sessionJSON == other.sessionJSON && deviceID == other.deviceID &&
        itemID == other.itemID && entryID == other.entryID
    }
}

/// Bounded one-track artwork cache, separate from credentials. The
/// extension reads it only for the still-authorized session and occurrence.
struct BellRemoteMediaArtwork: Codable, Equatable, Sendable {
    let sessionID: String
    let trackID: String
    let artworkID: String
    let bytes: Data
    var valid: Bool {
        UUID(uuidString: sessionID) != nil && UUID(uuidString: trackID) != nil &&
        UUID(uuidString: artworkID) != nil && !bytes.isEmpty && bytes.count <= 48 * 1024
    }
}

enum BellRemoteMediaError: Error {
    case unauthorized
    case unavailable
}

/// Keychain access group must be granted by the actual provisioning profiles
/// and signatures of BOTH targets. No UserDefaults/files fallback.
enum BellRemoteMediaAuthorization {
    private static let logger = Logger(subsystem: "com.mocharealm.bell", category: "RemoteMediaKeychain")
    private static let suffix = "com.mocharealm.bell.remote-media"
    private static let service = "com.mocharealm.bell.remote-media.v1"
    private static let account = "active"
    private static let artworkAccount = "active-artwork"
    private static let groupLock = NSLock()
    private static var cachedGroup: String?
    private static var base: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service, kSecAttrAccount as String: account,
         kSecAttrSynchronizable as String: false]
    }

    /// Discover the actual signed Keychain prefix (not a hard-coded Team ID or
    /// bundle identifier). The probe contains no credentials and is removed.
    private static func query() throws -> [String: Any] {
        groupLock.lock()
        defer { groupLock.unlock() }
        if let cachedGroup {
            var query = base
            query[kSecAttrAccessGroup as String] = cachedGroup
            return query
        }
        let probe: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "\(service).prefix-probe",
            kSecAttrAccount as String: UUID().uuidString,
            kSecAttrSynchronizable as String: false
        ]
        var add = probe
        add[kSecValueData as String] = Data([0])
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        add[kSecReturnAttributes as String] = true
        var result: CFTypeRef?
        let status = SecItemAdd(add as CFDictionary, &result)
        guard status == errSecSuccess else {
            logger.error("remote group probe failed OSStatus=\(status, privacy: .public)")
            throw BellRemoteMediaError.unauthorized
        }
        defer { SecItemDelete(probe as CFDictionary) }
        guard let attributes = result as? [String: Any],
              let group = attributes[kSecAttrAccessGroup as String] as? String,
              let separator = group.firstIndex(of: "."), separator > group.startIndex else {
            throw BellRemoteMediaError.unauthorized
        }
        var query = base
        let shared = String(group[...separator]) + suffix
        cachedGroup = shared
        query[kSecAttrAccessGroup as String] = shared
        return query
    }

    static func read() -> BellRemoteMediaGrant? {
        guard var query = try? query() else { return nil }
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess else {
            if status != errSecItemNotFound { logger.error("remote grant read failed OSStatus=\(status, privacy: .public)") }
            return nil
        }
        guard let data = result as? Data,
              let record = try? JSONDecoder().decode(BellRemoteMediaGrant.self, from: data),
              record.valid else { return nil }
        return record
    }

    /// No read of the main application's saved-account Keychain entry.
    static func write(_ grant: BellRemoteMediaGrant) throws {
        guard grant.valid else { throw BellRemoteMediaError.unauthorized }
        let query = try query()
        let values: [String: Any] = [
            kSecValueData as String: try JSONEncoder().encode(grant),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]
        let result = SecItemUpdate(query as CFDictionary, values as CFDictionary)
        if result == errSecItemNotFound {
            var add = query
            for (key, value) in values { add[key] = value }
            let status = SecItemAdd(add as CFDictionary, nil)
            guard status == errSecSuccess else {
                logger.error("remote grant create failed OSStatus=\(status, privacy: .public)")
                throw BellRemoteMediaError.unauthorized
            }
        } else if result != errSecSuccess {
            logger.error("remote grant update failed OSStatus=\(result, privacy: .public)")
            throw BellRemoteMediaError.unauthorized
        }
    }

    static func writeArtwork(_ artwork: BellRemoteMediaArtwork) throws {
        guard artwork.valid, let grant = read(),
              grant.sessionID == artwork.sessionID && grant.trackID == artwork.trackID else {
            throw BellRemoteMediaError.unauthorized
        }
        var query = try query()
        query[kSecAttrAccount as String] = artworkAccount
        let values: [String: Any] = [
            kSecValueData as String: try JSONEncoder().encode(artwork),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]
        let status = SecItemUpdate(query as CFDictionary, values as CFDictionary)
        if status == errSecItemNotFound {
            for (key, value) in values { query[key] = value }
            guard SecItemAdd(query as CFDictionary, nil) == errSecSuccess else {
                throw BellRemoteMediaError.unavailable
            }
        } else if status != errSecSuccess { throw BellRemoteMediaError.unavailable }
    }

    static func readArtwork(sessionID: String, trackID: String, artworkID: String) -> Data? {
        guard let grant = read(), grant.sessionID == sessionID, grant.trackID == trackID,
              var query = try? query() else { return nil }
        query[kSecAttrAccount as String] = artworkAccount
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data,
              let record = try? JSONDecoder().decode(BellRemoteMediaArtwork.self, from: data),
              record.valid, record.sessionID == sessionID, record.trackID == trackID,
              record.artworkID == artworkID, read()?.sameAuthority(grant) == true else { return nil }
        return record.bytes
    }

    static func clearArtwork() {
        guard var query = try? query() else { return }
        query[kSecAttrAccount as String] = artworkAccount
        SecItemDelete(query as CFDictionary)
    }

    @discardableResult
    static func revoke() -> Bool {
        guard let query = try? query() else { return false }
        let result = SecItemDelete(query as CFDictionary)
        clearArtwork()
        if result != errSecSuccess && result != errSecItemNotFound {
            logger.error("remote grant revoke failed OSStatus=\(result, privacy: .public)")
        }
        return result == errSecSuccess || result == errSecItemNotFound
    }
}
