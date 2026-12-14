// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.StoredSessions

interface SessionStore {
    fun load(): Session?

    fun save(session: Session?)

    fun loadSessions(): StoredSessions = StoredSessions(load())

    fun saveSessions(sessions: StoredSessions) = save(sessions.active)

    val deviceId: String
}
