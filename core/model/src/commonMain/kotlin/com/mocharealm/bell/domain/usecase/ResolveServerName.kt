// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository

/** Resolves the display name only while the captured account is still active. */
class ResolveServerName(
    private val account: AccountRepository,
    private val sessions: ActiveSessionRepository,
) {
    suspend operator fun invoke(session: Session) {
        if (session.serverName.isNotBlank() || !isActive(session)) return

        val name = account.serverName(session).trim()
        if (name.isBlank()) return

        val current = sessions.current.value ?: return
        if (!current.matches(session)) return
        sessions.setCurrent(current.copy(serverName = name))
    }

    private fun isActive(session: Session): Boolean =
        sessions.current.value?.matches(session) == true

    private fun Session.matches(other: Session): Boolean =
        server == other.server && token == other.token
}
