// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.StoredSessions
import kotlinx.serialization.json.jsonObject

internal fun decodeStoredSessions(payload: String): StoredSessions =
    if ("server" in storageJson.parseToJsonElement(payload).jsonObject)
        StoredSessions(storageJson.decodeFromString<Session>(payload))
    else storageJson.decodeFromString<StoredSessions>(payload)
