// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

data class MusicMix(val seed: Item, val tracks: List<Item>)

enum class SearchScope {
    Library,
    Favorites,
}
