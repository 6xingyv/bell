// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import kotlinx.coroutines.CancellationException

data class CreditsDetails(val item: Item, val document: CreditDocument?)

/** Loads shared credits with cached item metadata as a fallback. */
class LoadCredits(
    private val catalog: CatalogRepository,
    private val media: LocalMediaLibrary,
) {
    suspend operator fun invoke(session: Session, item: Item): CreditsDetails {
        val details =
            try {
                catalog.item(session, item.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                media.item(session, item.id) ?: item
            }
        val document =
            try {
                catalog.credits(session, item.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        return CreditsDetails(details, document)
    }
}
