// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.ServerProtocol

object EmbyDialect : MediaBrowserDialect {
    override val protocol = ServerProtocol.Emby
    override val productName = "Emby Server"
    override val authorizationScheme = "Emby"

    override fun supports(feature: MediaBrowserFeature) =
        when (feature) {
            MediaBrowserFeature.QuickConnect,
            MediaBrowserFeature.SyncPlay,
            MediaBrowserFeature.NativeLyrics -> false
        }
}
