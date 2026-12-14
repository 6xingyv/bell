// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import kotlinx.coroutines.flow.StateFlow

/** Observable, account-independent preferences owned by this client installation. */
interface ClientPreferencesRepository {
    val values: StateFlow<Map<String, String>>

    fun set(key: String, value: String)

    fun remove(keys: Set<String>)
}

object NoopClientPreferencesRepository : ClientPreferencesRepository {
    override val values: StateFlow<Map<String, String>> =
        kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())

    override fun set(key: String, value: String) = Unit

    override fun remove(keys: Set<String>) = Unit
}
