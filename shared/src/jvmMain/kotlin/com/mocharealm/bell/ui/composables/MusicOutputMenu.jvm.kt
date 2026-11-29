// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.audio_output
import com.mocharealm.bell.resources.listen_together
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun MusicOutputMenu(
    current: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    modifier: Modifier,
    centerHorizontally: Boolean,
    onGroups: () -> Unit,
) {
    MusicMenu(
        listOf(
            MusicMenuAction(stringResource(Res.string.listen_together), "shareplay") { onGroups() }
        ),
        modifier,
        MusicMenuStyle.Player,
        "airplay",
        stringResource(Res.string.audio_output),
    )
}
