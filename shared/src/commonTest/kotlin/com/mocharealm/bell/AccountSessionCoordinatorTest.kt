// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.AccountSessionCoordinator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AccountSessionCoordinatorTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun logoutWaitsForPreLogoutPersistenceBeforeClearingTheSession() = runTest {
        val session = Session("server", "token", User("user"), "device")
        val sessions = FakeSessions(session)
        val persistenceStarted = CompletableDeferred<Unit>()
        val finishPersistence = CompletableDeferred<Unit>()
        var identityChanges = 0
        val coordinator =
            AccountSessionCoordinator(
                scope = backgroundScope,
                sessions = sessions,
                onIdentityChanged = { identityChanges++ },
                connectListening = {},
                onSessionReady = {},
                beforeLogout = {
                    persistenceStarted.complete(Unit)
                    finishPersistence.await()
                },
            )
        runCurrent()

        val logout = coordinator.logout()
        runCurrent()
        persistenceStarted.await()
        assertEquals(session, sessions.current.value)
        assertEquals(1, identityChanges)

        finishPersistence.complete(Unit)
        runCurrent()
        logout.join()
        assertEquals(null, sessions.current.value)
        assertEquals(2, identityChanges)
        coordinator.close()
    }

    private class FakeSessions(session: Session?) : ActiveSessionRepository {
        private val mutableCurrent = MutableStateFlow(session)
        override val current: StateFlow<Session?> = mutableCurrent

        override fun setCurrent(session: Session?) {
            mutableCurrent.value = session
        }
    }
}
