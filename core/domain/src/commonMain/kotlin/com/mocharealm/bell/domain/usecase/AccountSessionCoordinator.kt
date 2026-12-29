// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy

/** Coordinates only lifecycle reactions to active-session changes across feature owners. */
class AccountSessionCoordinator(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val onIdentityChanged: (Session?) -> Unit,
    private val connectListening: suspend (Session?) -> Unit,
    private val onSessionReady: suspend (Session) -> Unit,
    private val beforeLogout: suspend () -> Unit = {},
    connections: ManageServerConnections? = null,
) {
    private var logoutJob: Job? = null
    private val assistJob = connections?.let { scope.launch { it.watch() } }
    private val collectorJob: Job = scope.launch {
        sessions.current.distinctUntilChangedBy { value ->
            value?.let { ConnectionIdentity(it.protocol, it.storageServer, it.user.id, it.server, it.token) }
        }.collectLatest { current ->
            onIdentityChanged(current)
            connectListening(current)
            if (current != null) onSessionReady(current)
        }
    }

    fun logout(): Job {
        logoutJob
            ?.takeIf { it.isActive }
            ?.let {
                return it
            }
        return scope
            .launch {
                try {
                    beforeLogout()
                } finally {
                    sessions.setCurrent(null)
                }
            }
            .also { logoutJob = it }
    }

    suspend fun switchServer(expected: Session?, replacement: Session) {
        if (sessions.current.value != expected || logoutJob?.isActive == true) return
        if (expected != null) {
            try {
                beforeLogout()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed report for the old connection must not prevent switching.
            }
        }
        if (sessions.current.value == expected) sessions.setCurrent(replacement)
    }

    private data class ConnectionIdentity(
        val protocol: ServerProtocol, val storage: String, val user: String,
        val endpoint: String, val token: String,
    ) {
        override fun toString() = "ConnectionIdentity"
    }

    fun close() {
        assistJob?.cancel()
        collectorJob.cancel()
        logoutJob?.cancel()
    }
}
