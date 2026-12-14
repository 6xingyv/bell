// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.error_playlist_cover
import com.mocharealm.bell.resources.settings_change_avatar
import com.mocharealm.bell.resources.settings_choose_avatar
import com.mocharealm.bell.ui.composables.rememberPlaylistCoverPicker
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AvatarSettings(account: AccountSettingsActions, groupColor: Color, done: () -> Unit) {
    val operation = rememberSettingsAccountOperation(account.errorMapper)
    var invalidImage by remember { mutableStateOf(false) }
    val pick =
        rememberPlaylistCoverPicker(
            onPicked = { jpeg ->
                invalidImage = false
                operation.run {
                    account.operations.updateAvatar(jpeg)
                    done()
                }
            },
            onError = { invalidImage = true },
        )
    SettingsAccountForm(stringResource(Res.string.settings_change_avatar), groupColor, operation) {
        SettingsListRow(
            title = stringResource(Res.string.settings_choose_avatar),
            onClick = pick,
            enabled = !operation.running,
            showTopSeparator = false,
        )
        if (invalidImage) SettingsFooter(stringResource(Res.string.error_playlist_cover))
    }
}
