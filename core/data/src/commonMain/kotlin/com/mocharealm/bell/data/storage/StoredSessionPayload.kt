// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.StoredSessions
import kotlinx.serialization.json.jsonObject

internal fun decodeStoredSessions(payload: String): StoredSessions =
    if ("server" in wireJson.parseToJsonElement(payload).jsonObject)
        StoredSessions(wireJson.decodeFromString<Session>(payload))
    else wireJson.decodeFromString<StoredSessions>(payload)
