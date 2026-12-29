// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class,
    com.russhwolf.settings.ExperimentalSettingsImplementation::class)

package com.mocharealm.bell.ios

import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.SessionStore
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.StoredSessions
import com.russhwolf.settings.KeychainSettings
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.serialization.json.Json
import platform.CoreCrypto.CC_SHA256
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUUID
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.posix.memcpy

internal val appleJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

internal class AppleSessionStore : SessionStore {
    private val keychain = KeychainSettings(service = "com.mocharealm.bell.session.v1")
    private val defaults = NSUserDefaults.standardUserDefaults
    override val deviceId: String =
        defaults.stringForKey("bell.deviceId") ?: NSUUID().UUIDString.also {
            defaults.setObject(it, forKey = "bell.deviceId")
        }

    override fun load() = loadSessions().active
    override fun save(session: Session?) = saveSessions(StoredSessions(session))
    override fun loadSessions(): StoredSessions =
        keychain.getStringOrNull("accounts")?.let { appleJson.decodeFromString(it) }
            ?: StoredSessions(null)
    override fun saveSessions(sessions: StoredSessions) {
        if (sessions.active == null && sessions.inactive.isEmpty()) keychain.remove("accounts")
        else keychain.putString("accounts", appleJson.encodeToString(sessions))
    }
}

internal class AppleClientPreferences : ClientPreferencesStorage {
    private val defaults = NSUserDefaults.standardUserDefaults
    override fun loadPreferences(): Map<String, String> =
        defaults.stringForKey("bell.preferences")?.let { appleJson.decodeFromString(it) } ?: emptyMap()

    override fun savePreference(key: String, value: String) {
        defaults.setObject(appleJson.encodeToString(loadPreferences() + (key to value)), forKey = "bell.preferences")
    }
    override fun removePreference(key: String) {
        defaults.setObject(appleJson.encodeToString(loadPreferences() - key), forKey = "bell.preferences")
    }
}

internal val files: NSFileManager get() = NSFileManager.defaultManager
internal fun supportDirectory(): String =
    (NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
        .first() as String) + "/Bell/v1"

internal fun mkdir(path: String) {
    check(files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)) {
        "Could not create Bell media directory"
    }
}

internal fun readDocument(path: String): String? =
    NSFileManager.defaultManager.contentsAtPath(path)?.asBellBytes()?.decodeToString()

internal fun writeDocument(path: String, content: String) {
    check(content.encodeToByteArray().asNSData().writeToFile(path, atomically = true)) {
        "Could not write Bell metadata"
    }
}

internal fun ByteArray.asNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

private fun NSData.asBellBytes(): ByteArray {
    require(length <= Int.MAX_VALUE.toULong())
    return ByteArray(length.toInt()).apply {
        if (isNotEmpty()) usePinned { memcpy(it.addressOf(0), bytes, length) }
    }
}

internal fun documentKey(value: String): String {
    val input = value.encodeToByteArray()
    val addressable = if (input.isEmpty()) byteArrayOf(0) else input
    return ByteArray(32).apply {
        usePinned { output ->
            addressable.usePinned { bytes ->
                CC_SHA256(bytes.addressOf(0), input.size.toUInt(), output.addressOf(0).reinterpret())
            }
        }
    }.toHexString()
}

internal fun Session.diskOwner() = documentKey(
    appleJson.encodeToString(listOf(protocol.name, storageServer, user.id))
)
