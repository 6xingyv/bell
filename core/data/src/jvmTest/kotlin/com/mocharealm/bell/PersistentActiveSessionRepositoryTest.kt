// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.storage.PersistentActiveSessionRepository
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PersistentActiveSessionRepositoryTest {
    private class MemorySessionStore(var saved: Session?) : SessionStore {
        override val deviceId = "test-device"

        override fun load() = saved

        override fun save(session: Session?) {
            saved = session
        }
    }

    @Test
    fun exposesPersistedSessionAndPublishesUpdatesAfterSaving() {
        val original = Session("https://music.example", "first-token", User("first"), "device")
        val replacement = Session("https://music.example", "second-token", User("second"), "device")
        val store = MemorySessionStore(original)
        val repository = PersistentActiveSessionRepository(store)

        assertEquals(original, repository.current.value)

        repository.setCurrent(replacement)
        assertEquals(replacement, store.saved)
        assertEquals(replacement, repository.current.value)

        repository.setCurrent(null)
        assertNull(store.saved)
        assertNull(repository.current.value)
    }
}
