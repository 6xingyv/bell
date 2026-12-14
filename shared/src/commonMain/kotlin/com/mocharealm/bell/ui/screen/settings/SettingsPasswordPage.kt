// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.save
import com.mocharealm.bell.resources.settings_change_password
import com.mocharealm.bell.resources.settings_confirm_password
import com.mocharealm.bell.resources.settings_current_password
import com.mocharealm.bell.resources.settings_new_password
import com.mocharealm.bell.ui.composables.BellField
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PasswordSettings(
    account: AccountSettingsActions,
    groupColor: Color,
    done: () -> Unit,
) {
    val operation = rememberSettingsAccountOperation(account.errorMapper)
    var current by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    SettingsAccountForm(
        stringResource(Res.string.settings_change_password),
        groupColor,
        operation,
    ) {
        BellField(
            current,
            { current = it },
            stringResource(Res.string.settings_current_password),
            secret = true,
        )
        BellField(
            replacement,
            { replacement = it },
            stringResource(Res.string.settings_new_password),
            secret = true,
        )
        BellField(
            confirmation,
            { confirmation = it },
            stringResource(Res.string.settings_confirm_password),
            secret = true,
        )
        SettingsListRow(
            title = stringResource(Res.string.save),
            enabled = !operation.running && replacement.isNotEmpty() && replacement == confirmation,
            showDisclosure = false,
            onClick = {
                val password = replacement
                val previous = current
                operation.run {
                    account.operations.updatePassword(previous, password)
                    current = ""
                    replacement = ""
                    confirmation = ""
                    done()
                }
            },
        )
    }
}
