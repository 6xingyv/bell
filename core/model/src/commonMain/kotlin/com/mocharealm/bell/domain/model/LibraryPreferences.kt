// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

data class LibraryPreferences(
    val pinIds: List<String> = emptyList(),
    val searchHistoryIds: List<String> = emptyList(),
    val librarySections: List<String>? = null,
)

enum class LibraryPreferenceKey(val value: String) {
    Pins("pins"),
    SearchHistory("searchHistory"),
    LibrarySections("librarySections"),
}
