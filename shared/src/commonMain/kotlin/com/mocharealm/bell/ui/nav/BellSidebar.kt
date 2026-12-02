// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.screen.library.LibraryActions

internal data class BellSidebar(
    val pins: List<Item>,
    val sections: List<String>,
    val artwork: MusicArtworkState,
    val actions: LibraryActions,
    val accountName: String,
    val avatarUrl: String,
    val navigate: (String) -> Unit,
)
