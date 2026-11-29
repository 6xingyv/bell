// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_refresh_server
import com.mocharealm.bell.resources.settings_server
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ServerNameSettings(account: AccountSettingsActions, name: String, groupColor: Color) {
    val operation = rememberSettingsAccountOperation()
    SettingsAccountForm(stringResource(Res.string.settings_server), groupColor, operation) {
        SettingsListRow(title = name, showTopSeparator = false)
        SettingsListRow(
            title = stringResource(Res.string.settings_refresh_server),
            enabled = !operation.running,
            showDisclosure = false,
            onClick = { operation.run { account.refreshServerName() } },
        )
    }
}
