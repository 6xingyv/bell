// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.SessionStore
import com.mocharealm.bell.data.storage.decodeStoredSessions
import com.mocharealm.bell.data.storage.storageJson
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.StoredSessions
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidSessionStore(context: Context) : SessionStore, ClientPreferencesStorage {
    private val prefs = context.getSharedPreferences("jellify-session", Context.MODE_PRIVATE)
    override val deviceId: String =
        prefs.getString("device", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keys.getKey("jellify-session", null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                "jellify-session",
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                }
                .generateKey()
    }

    override fun load(): Session? = loadSessions().active

    override fun loadSessions(): StoredSessions = runCatching {
        val stored = prefs.getString("session", null) ?: return StoredSessions(null)
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
        decodeStoredSessions(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
    }
        .getOrElse { StoredSessions(null) }

    override fun save(session: Session?) = saveSessions(StoredSessions(session))

    override fun saveSessions(sessions: StoredSessions) {
        if (sessions.active == null && sessions.inactive.isEmpty()) {
            prefs.edit().remove("session").apply()
            return
        }
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.doFinal(storageJson.encodeToString(sessions).encodeToByteArray())
        prefs
            .edit()
            .putString("session", Base64.encodeToString(cipher.iv + data, Base64.NO_WRAP))
            .apply()
    }

    override fun loadPreferences(): Map<String, String> =
        prefs.all
            .filterKeys { it.startsWith("client.") }
            .mapKeys { it.key.removePrefix("client.") }
            .mapValues { it.value?.toString().orEmpty() }

    override fun savePreference(key: String, value: String) {
        prefs.edit().putString("client.$key", value).apply()
    }

    override fun removePreference(key: String) {
        prefs.edit().remove("client.$key").apply()
    }
}

/**
 * A seekable, bounded-memory HTTP range reader. Native pread calls execute on a dedicated handler.
 */
