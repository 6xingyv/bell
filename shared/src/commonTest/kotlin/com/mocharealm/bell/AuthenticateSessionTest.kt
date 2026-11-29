// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.AuthenticateSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest

class AuthenticateSessionTest {
    private class Sessions : ActiveSessionRepository {
        private val mutable = MutableStateFlow<Session?>(null)

        override val current = mutable.asStateFlow()

        override fun setCurrent(session: Session?) {
            mutable.value = session
        }
    }

    private class Account : AccountRepository {
        var receivedDeviceId: String? = null

        override suspend fun login(
            server: String,
            username: String,
            password: String,
            deviceId: String,
        ): Session {
            receivedDeviceId = deviceId
            return Session(server, "token", User(username, username), deviceId)
        }

        override suspend fun serverName(session: Session) = ""

        override suspend fun profile(session: Session) = UserProfile()

        override fun avatar(session: Session, tag: String?) = ""
    }

    @Test
    fun commitsTheAuthenticatedSessionAndPassesDeviceIdentity() = runTest {
        val account = Account()
        val sessions = Sessions()
        val authenticate = AuthenticateSession(account, sessions)

        val result = authenticate("https://music.example", "user", "password", "device-1")

        assertEquals("device-1", account.receivedDeviceId)
        assertEquals(result, sessions.current.value)
    }
}
