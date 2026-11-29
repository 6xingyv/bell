// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.storage.PersistentClientPreferencesRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesStorage
import kotlin.test.Test
import kotlin.test.assertEquals

class PersistentClientPreferencesRepositoryTest {
    private class MemoryPreferencesStorage(initial: Map<String, String>) :
        ClientPreferencesStorage {
        val saved = initial.toMutableMap()

        override fun loadPreferences() = saved.toMap()

        override fun savePreference(key: String, value: String) {
            saved[key] = value
        }

        override fun removePreference(key: String) {
            saved.remove(key)
        }
    }

    @Test
    fun exposesPersistedPreferencesAndPublishesUpdatesAfterSaving() {
        val storage = MemoryPreferencesStorage(mapOf("general.theme" to "dark"))
        val repository = PersistentClientPreferencesRepository(storage)

        assertEquals(mapOf("general.theme" to "dark"), repository.values.value)

        repository.set("audio.soundCheck", "true")
        assertEquals("true", storage.saved["audio.soundCheck"])
        assertEquals("true", repository.values.value["audio.soundCheck"])

        repository.remove(setOf("general.theme"))
        assertEquals(mapOf("audio.soundCheck" to "true"), repository.values.value)
        assertEquals(repository.values.value, storage.saved)
    }
}
