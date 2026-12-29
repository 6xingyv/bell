// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary

/** Resolves artwork from the local cache first, then from the active server when allowed. */
class LoadArtwork(
    private val catalog: CatalogRepository,
    private val media: LocalMediaLibrary,
    private val sessions: ActiveSessionRepository,
) {
    operator fun invoke(item: Item, width: Int, offlineOnly: Boolean): String? =
        sessions.current.value?.let { invoke(it, item, width, offlineOnly) }

    operator fun invoke(
        item: Item,
        type: ArtworkImageType,
        width: Int,
        offlineOnly: Boolean,
    ): String? =
        if (offlineOnly) null
        else sessions.current.value?.let { catalog.image(it, item, type, width)?.takeIf(String::isNotBlank) }

    operator fun invoke(session: Session, item: Item, width: Int, offlineOnly: Boolean): String? =
        media.image(session, item)
            ?: if (offlineOnly) null else catalog.image(session, item, width).takeIf(String::isNotBlank)
}
