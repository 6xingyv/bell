// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import java.io.File

class FileClientPreferencesStorage(private val file: File) : ClientPreferencesStorage {
    private val data =
        if (file.isFile) {
            storageJson.decodeFromString<Map<String, String>>(file.readText()).toMutableMap()
        } else mutableMapOf()

    @Synchronized override fun loadPreferences(): Map<String, String> = data.toMap()

    @Synchronized
    override fun savePreference(key: String, value: String) = save(data + (key to value))

    @Synchronized override fun removePreference(key: String) = save(data - key)

    private fun save(next: Map<String, String>) {
        file.parentFile?.mkdirs()
        atomicMediaText(file, storageJson.encodeToString(next))
        data.clear()
        data.putAll(next)
    }
}
