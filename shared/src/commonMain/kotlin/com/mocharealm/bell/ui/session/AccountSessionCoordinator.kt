// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.session

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Coordinates only lifecycle reactions to active-session changes across feature owners. */
class AccountSessionCoordinator(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val onIdentityChanged: (Session?) -> Unit,
    private val connectListening: suspend (Session?) -> Unit,
    private val onSessionReady: suspend (Session) -> Unit,
    private val beforeLogout: suspend () -> Unit = {},
) {
    private var logoutJob: Job? = null
    private val collectorJob: Job = scope.launch {
        var previousIdentity: Pair<String, String>? = null
        sessions.current.collect { current ->
            val identity = current?.let { it.server to it.token }
            if (identity != previousIdentity) {
                onIdentityChanged(current)
                connectListening(current)
                if (current != null) onSessionReady(current)
            }
            previousIdentity = identity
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

    fun close() {
        collectorJob.cancel()
        logoutJob?.cancel()
    }
}
