// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.defaultMusicError
import com.mocharealm.bell.domain.usecase.AuthenticateSession
import com.mocharealm.bell.ui.screen.login.LoginIntent
import com.mocharealm.bell.ui.screen.login.LoginViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout

class SessionRaceTest {
    @Test
    fun closingLoginFeatureCancelsPendingAuthenticationBeforeSessionCommit() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val entered = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val client =
            HttpClient(
                MockEngine {
                    entered.complete(Unit)
                    try {
                        response.await()
                    } catch (e: CancellationException) {
                        cancelled.complete(Unit)
                        throw e
                    }
                    respond(
                        """{"AccessToken":"token","User":{"Id":"user"}}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            ) {
                configureClient(this)
            }
        val store =
            object : SessionStore {
                var session: com.mocharealm.bell.domain.model.Session? = null
                override val deviceId = "test"

                override fun load() = session

                override fun save(session: Session?) {
                    this.session = session
                }
            }
        val sessions = PersistentActiveSessionRepository(store)
        val apiRepositories = JellyfinApi(client).repositories()
        val authenticate = AuthenticateSession(apiRepositories.account, sessions)
        val login =
            LoginViewModel(
                login = { server, user, password ->
                    authenticate(server, user, password, store.deviceId)
                },
                mapError = ::defaultMusicError,
            )
        try {
            login.accept(LoginIntent.Login("http://localhost", "user", "password"))
            runCurrent()
            entered.await()
            login.close()
            runCurrent()
            withTimeout(5_000) { cancelled.await() }
            response.complete(Unit)
            runCurrent()
            assertNull(sessions.current.value)
            assertNull(store.session)
        } finally {
            login.close()
            Dispatchers.resetMain()
            client.close()
        }
    }
}
