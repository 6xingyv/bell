// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session

/** Account-scoped library pins, section order, and search history. */
internal data class LibraryPreferencesUiState(
    val pins: List<Item> = emptyList(),
    val pinSession: Session? = null,
    val sections: List<String> = emptyList(),
    val searchHistory: List<Item> = emptyList(),
)
