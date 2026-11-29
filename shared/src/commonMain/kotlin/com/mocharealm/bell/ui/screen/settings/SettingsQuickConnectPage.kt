// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_quick_connect
import com.mocharealm.bell.resources.settings_quick_connect_authorize
import com.mocharealm.bell.resources.settings_quick_connect_code
import com.mocharealm.bell.ui.composables.BellField
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun QuickConnectSettings(
    account: AccountSettingsActions,
    groupColor: Color,
    done: () -> Unit,
) {
    val operation = rememberSettingsAccountOperation()
    var code by remember { mutableStateOf("") }
    SettingsAccountForm(stringResource(Res.string.settings_quick_connect), groupColor, operation) {
        BellField(
            code,
            { code = it.take(6) },
            stringResource(Res.string.settings_quick_connect_code),
        )
        SettingsListRow(
            title = stringResource(Res.string.settings_quick_connect_authorize),
            enabled = !operation.running && code.length == 6 && code.all { it in '0'..'9' },
            showDisclosure = false,
            onClick = {
                val submitted = code
                operation.run {
                    account.authorize(submitted)
                    done()
                }
            },
        )
    }
}
