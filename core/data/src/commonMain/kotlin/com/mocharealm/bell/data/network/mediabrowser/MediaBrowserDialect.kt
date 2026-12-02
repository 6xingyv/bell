// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.ServerProtocol

enum class MediaBrowserFeature {
    QuickConnect,
    SyncPlay,
    NativeLyrics,
}

interface MediaBrowserDialect {
    val protocol: ServerProtocol

    val productName: String

    val authorizationScheme: String

    fun supports(feature: MediaBrowserFeature): Boolean
}
