// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.ServerProtocol

object JellyfinDialect : MediaBrowserDialect {
    override val protocol = ServerProtocol.Jellyfin
    override val productName = "Jellyfin"
    override val authorizationScheme = "MediaBrowser"

    override fun supports(feature: MediaBrowserFeature) = true
}

object AutoMediaBrowserDialect : MediaBrowserDialect {
    override val protocol = ServerProtocol.Jellyfin
    override val productName = ""
    override val authorizationScheme = "MediaBrowser"

    override fun supports(feature: MediaBrowserFeature) = JellyfinDialect.supports(feature)
}
