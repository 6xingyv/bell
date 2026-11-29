// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.ResolveServerName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest

class ResolveServerNameTest {
    private class Sessions(initial: Session?) : ActiveSessionRepository {
        private val mutable = MutableStateFlow(initial)

        override val current = mutable.asStateFlow()

        override fun setCurrent(session: Session?) {
            mutable.value = session
        }
    }

    private class Account(private val resolve: suspend (Session) -> String) : AccountRepository {
        override suspend fun login(
            server: String,
            username: String,
            password: String,
            deviceId: String,
        ) = Session(server, "token", User(username), deviceId)

        override suspend fun serverName(session: Session) = resolve(session)

        override suspend fun profile(session: Session) = UserProfile()

        override fun avatar(session: Session, tag: String?) = ""
    }

    @Test
    fun storesTheResolvedNameOnTheSameActiveSession() = runTest {
        val session = Session("https://music.example", "token", User("user"), "device")
        val sessions = Sessions(session)
        val resolve = ResolveServerName(Account { " Music Server " }, sessions)

        resolve(session)

        assertEquals("Music Server", sessions.current.value?.serverName)
    }

    @Test
    fun doesNotWriteANameAfterTheActiveAccountChanges() = runTest {
        val session = Session("https://music.example", "old-token", User("old"), "device")
        val replacement = Session("https://music.example", "new-token", User("new"), "device")
        val sessions = Sessions(session)
        val account = Account {
            sessions.setCurrent(replacement)
            "Stale Server Name"
        }

        ResolveServerName(account, sessions)(session)

        assertEquals(replacement, sessions.current.value)
    }
}
