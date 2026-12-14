// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.SessionStore
import com.mocharealm.bell.data.storage.decodeStoredSessions
import com.mocharealm.bell.data.storage.storageJson
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.StoredSessions
import com.sun.jna.platform.win32.Crypt32Util
import java.util.Base64
import java.util.UUID
import java.util.prefs.Preferences

class DesktopSessionStore : SessionStore, ClientPreferencesStorage {
    private val prefs = Preferences.userRoot().node("com/mocharealm/jellify")
    private val windows = System.getProperty("os.name").startsWith("Windows")
    override val deviceId =
        prefs.get("device", null) ?: UUID.randomUUID().toString().also { prefs.put("device", it) }

    override fun load(): Session? = loadSessions().active

    override fun loadSessions(): StoredSessions = runCatching {
        val stored = prefs.get("session", null) ?: return StoredSessions(null)
        val encoded =
            if (stored.startsWith("parts:")) {
                val (_, generation, count) = stored.split(':')
                (0 until count.toInt()).joinToString("") {
                    requireNotNull(prefs.get("session.$generation.$it", null))
                }
            } else stored
        val data = Base64.getDecoder().decode(encoded)
        decodeStoredSessions(
            (if (windows) Crypt32Util.cryptUnprotectData(data) else data).decodeToString()
        )
    }
        .getOrElse { StoredSessions(null) }

    override fun save(session: Session?) = saveSessions(StoredSessions(session))

    override fun saveSessions(sessions: StoredSessions) {
        val previous = prefs.get("session", "").split(':')
        if (sessions.active == null && sessions.inactive.isEmpty()) {
            prefs.remove("session")
        } else {
            // Only Windows currently has an encrypted credential backend.
            if (!windows) return
            val bytes = storageJson.encodeToString(sessions).encodeToByteArray()
            val encoded = Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes))
            val parts = encoded.chunked(Preferences.MAX_VALUE_LENGTH)
            if (parts.size == 1) {
                prefs.put("session", parts.single())
            } else {
                val generation = UUID.randomUUID().toString()
                parts.forEachIndexed { index, part ->
                    prefs.put("session.$generation.$index", part)
                }
                prefs.put("session", "parts:$generation:${parts.size}")
            }
        }
        if (previous.size == 3 && previous[0] == "parts") {
            val (_, generation, count) = previous
            repeat(count.toIntOrNull() ?: 0) { prefs.remove("session.$generation.$it") }
        }
    }

    override fun loadPreferences(): Map<String, String> =
        prefs
            .keys()
            .filter { it.startsWith("client.") }
            .associate {
                it.removePrefix("client.") to prefs.get(it, "")
            }

    override fun savePreference(key: String, value: String) {
        prefs.put("client.$key", value)
    }

    override fun removePreference(key: String) {
        prefs.remove("client.$key")
    }
}
