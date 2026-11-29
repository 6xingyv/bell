// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Authenticates against the account service and commits only a still-active request. */
class AuthenticateSession(
    private val account: AccountRepository,
    private val sessions: ActiveSessionRepository,
) {
    suspend operator fun invoke(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        val session = account.login(server, username, password, deviceId)
        currentCoroutineContext().ensureActive()
        sessions.setCurrent(session)
        return session
    }
}
