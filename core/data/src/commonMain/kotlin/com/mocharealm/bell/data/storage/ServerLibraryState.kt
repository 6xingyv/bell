// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.Session
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

internal class ServerLibraryState(private val storage: ClientPreferencesStorage?) {
    private val lock = Mutex()
    private val values = mutableMapOf<String, State>()

    @Serializable
    private data class State(
        val preferences: Map<String, List<String>> = emptyMap(),
        val dismissed: List<String> = emptyList(),
        val recent: List<Item> = emptyList(),
    )

    private fun key(session: Session): String =
        "server.library." +
            storageJson.encodeToString(
                listOf(
                    session.protocol.name,
                    session.serverId.ifBlank { session.storageServer },
                    session.user.id,
                )
            )

    private fun state(key: String): State =
        values.getOrPut(key) {
            storage?.loadPreferences()?.get(key)?.let {
                runCatching { storageJson.decodeFromString<State>(it) }.getOrNull()
            } ?: State()
        }

    private suspend fun edit(session: Session, update: (State) -> State) = lock.withLock {
        val key = key(session)
        val next = update(state(key))
        storage?.savePreference(key, storageJson.encodeToString(next))
        values[key] = next
    }

    suspend fun preferences(session: Session): LibraryPreferences = lock.withLock {
        val data = state(key(session)).preferences
        LibraryPreferences(
            pinIds = data[LibraryPreferenceKey.Pins.value].orEmpty(),
            searchHistoryIds = data[LibraryPreferenceKey.SearchHistory.value].orEmpty(),
            librarySections = data[LibraryPreferenceKey.LibrarySections.value],
        )
    }

    suspend fun save(session: Session, key: LibraryPreferenceKey, value: List<String>) =
        edit(session) { it.copy(preferences = it.preferences + (key.value to value)) }

    suspend fun dismiss(session: Session, id: String) =
        edit(session) { it.copy(dismissed = (listOf(id) + it.dismissed).distinct().take(500)) }

    suspend fun dismissed(session: Session): Set<String> = lock.withLock {
        state(key(session)).dismissed.toSet()
    }

    suspend fun recordPlay(session: Session, item: Item) =
        edit(session) {
            it.copy(recent = (listOf(item) + it.recent).distinctBy(Item::id).take(120))
        }

    suspend fun recent(session: Session): List<Item> = lock.withLock { state(key(session)).recent }
}
