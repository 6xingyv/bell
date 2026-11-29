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
import com.mocharealm.bell.resources.server_address
import com.mocharealm.bell.resources.settings_addresses
import com.mocharealm.bell.ui.composables.BellField
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ServerAddressSettings(
    account: AccountSettingsActions,
    currentAddress: String,
    groupColor: Color,
    done: () -> Unit,
) {
    val operation = rememberSettingsAccountOperation()
    var address by remember(currentAddress) { mutableStateOf(currentAddress) }
    SettingsAccountForm(stringResource(Res.string.settings_addresses), groupColor, operation) {
        BellField(address, { address = it }, stringResource(Res.string.server_address))
        SettingsListRow(
            title = stringResource(Res.string.save),
            enabled =
                !operation.running && address.isNotBlank() && address.trim() != currentAddress,
            showDisclosure = false,
            onClick = {
                val candidate = address.trim()
                operation.run {
                    account.changeAddress(candidate)
                    done()
                }
            },
        )
    }
}
