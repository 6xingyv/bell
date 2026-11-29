// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.ClientPreferencesStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class PersistentClientPreferencesRepository(private val storage: ClientPreferencesStorage) :
    ClientPreferencesRepository {
    private val mutable = MutableStateFlow(storage.loadPreferences())

    override val values = mutable.asStateFlow()

    override fun set(key: String, value: String) {
        storage.savePreference(key, value)
        mutable.value = mutable.value + (key to value)
    }

    override fun remove(keys: Set<String>) {
        keys.forEach(storage::removePreference)
        mutable.value = mutable.value - keys
    }
}
