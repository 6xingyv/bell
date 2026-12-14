// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

/** Owns preference writes from settings. */
class ClientPreferencesViewModel
internal constructor(
    private val repository: ClientPreferencesRepository,
) : FeatureViewModel<Nothing>() {
    val values: StateFlow<Map<String, String>> = repository.values

    override fun accept(intent: Nothing) = when (intent) {}

    fun set(key: String, value: String) = repository.set(key, value)

    fun resetLyricsStyle() {
        repository.remove(
            setOf(
                "lyrics.content.size",
                "lyrics.content.weight",
                "lyrics.translation.size",
                "lyrics.translation.weight",
                "lyrics.pronunciation.size",
                "lyrics.pronunciation.weight",
            )
        )
    }
}
