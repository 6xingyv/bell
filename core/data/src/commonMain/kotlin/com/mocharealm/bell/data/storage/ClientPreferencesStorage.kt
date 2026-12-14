// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

/** Platform persistence port used by the repository implementation. */
interface ClientPreferencesStorage {
    fun loadPreferences(): Map<String, String>

    fun savePreference(key: String, value: String)

    fun removePreference(key: String)
}
