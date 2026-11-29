// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps the active session observable while using the platform's existing encrypted store. */
class PersistentActiveSessionRepository(private val store: SessionStore) : ActiveSessionRepository {
    private val mutable = MutableStateFlow(store.load())

    override val current = mutable.asStateFlow()

    override fun setCurrent(session: Session?) {
        store.save(session)
        mutable.value = session
    }
}
