// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.cancel
import com.mocharealm.bell.resources.settings_current_device
import com.mocharealm.bell.resources.settings_devices
import com.mocharealm.bell.resources.settings_no_devices
import com.mocharealm.bell.resources.settings_remove_device
import com.mocharealm.bell.resources.settings_remove_device_prompt
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DevicesSettings(account: AccountSettingsActions, groupColor: Color) {
    val operation = rememberSettingsAccountOperation(account.errorMapper)
    var devices by remember { mutableStateOf<List<AccountDevice>?>(null) }
    var pendingRemoval by remember { mutableStateOf<AccountDevice?>(null) }
    LaunchedEffect(account) { operation.run { devices = account.operations.devices() } }
    SettingsAccountForm(stringResource(Res.string.settings_devices), groupColor, operation) {
        devices?.forEachIndexed { index, device ->
            val current = device.id == account.operations.deviceId
            SettingsListRow(
                title = device.name.ifBlank { device.appName.ifBlank { device.id } },
                subtitle =
                    if (current) stringResource(Res.string.settings_current_device)
                    else device.appName.takeIf { it.isNotBlank() },
                showTopSeparator = index > 0,
                onClick = if (current || operation.running) null else ({ pendingRemoval = device }),
            )
        }
        if (devices?.isEmpty() == true)
            SettingsListRow(
                title = stringResource(Res.string.settings_no_devices),
                showTopSeparator = false,
            )
    }
    pendingRemoval?.let { device ->
        SettingsAlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = stringResource(Res.string.settings_remove_device),
            message =
                stringResource(
                    Res.string.settings_remove_device_prompt,
                    device.name.ifBlank { device.id },
                ),
            buttons =
                listOf(
                    SettingsAlertAction(
                        stringResource(Res.string.cancel),
                        { pendingRemoval = null },
                        SettingsAlertActionRole.Cancel,
                    ),
                    SettingsAlertAction(
                        stringResource(Res.string.settings_remove_device),
                        {
                            pendingRemoval = null
                            operation.run {
                                account.operations.removeDevice(device.id)
                                devices = devices?.filterNot { it.id == device.id }
                            }
                        },
                        SettingsAlertActionRole.Destructive,
                    ),
                ),
        )
    }
}
