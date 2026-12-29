// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.staticCompositionLocalOf

/** Only the distribution's generated, application-owned resources are visible to Settings. */
enum class BellLicenseAsset(val fileName: String) {
    Catalog("catalog.json"),
    Notice("THIRD-PARTY-NOTICES.txt"),
}

fun interface BellLicenseAssets {
    suspend fun read(asset: BellLicenseAsset): String
}

val LocalBellLicenseAssets = staticCompositionLocalOf<BellLicenseAssets> {
    BellLicenseAssets { "" }
}
