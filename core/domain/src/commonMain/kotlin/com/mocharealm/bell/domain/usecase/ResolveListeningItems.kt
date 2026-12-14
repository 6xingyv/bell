// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.CatalogRepository

/** Resolves SyncPlay entries from already-known queue/library items before querying the catalog. */
class ResolveListeningItems(
    private val catalog: CatalogRepository,
    private val knownItems: () -> List<Item>,
) {
    suspend operator fun invoke(
        session: Session,
        entries: List<ListeningEntry>,
        seed: List<Item>,
    ): List<Item> {
        fun normalizedId(value: String) = value.replace("-", "").lowercase()
        val known = (knownItems() + seed).associateBy { normalizedId(it.id) }.toMutableMap()
        val missing = entries.map { it.itemId }.filter { normalizedId(it) !in known }.distinct()
        catalog.byIds(session, missing).forEach { known[normalizedId(it.id)] = it }
        return entries.map { entry ->
            known[normalizedId(entry.itemId)] ?: catalog.item(session, entry.itemId)
        }
    }
}
