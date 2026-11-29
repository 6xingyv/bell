// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.StoredSessions
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps the active session observable while using the platform's existing encrypted store. */
class PersistentActiveSessionRepository(private val store: SessionStore) : ActiveSessionRepository {
    private val initial = store.loadSessions()
    private val mutable = MutableStateFlow(initial.active)
    private val saved = MutableStateFlow(initial.inactive)

    override val current = mutable.asStateFlow()
    override val inactive = saved.asStateFlow()

    override fun setCurrent(session: Session?) {
        val previous = mutable.value
        val accounts = saved.value
        val existing = session?.let { candidate ->
            (listOfNotNull(previous) + accounts).firstOrNull(candidate::sameServer)
        }
        val active =
            if (
                session != null &&
                    existing != null &&
                    session.token != existing.token &&
                    session.user.id == existing.user.id
            ) {
                session.copy(
                    addresses = (existing.addresses + session.addresses).distinct(),
                    addressAssist = existing.addressAssist,
                    storageServer = existing.storageServer,
                )
            } else session
        val inactive =
            if (active == null) accounts
            else
                accounts.filterNot(active::sameServer) +
                    listOfNotNull(previous?.takeUnless(active::sameServer))
        store.saveSessions(StoredSessions(active, inactive))
        saved.value = inactive
        mutable.value = active
    }
}
