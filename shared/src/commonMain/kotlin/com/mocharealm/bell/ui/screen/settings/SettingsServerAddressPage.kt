// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.cancel
import com.mocharealm.bell.resources.delete
import com.mocharealm.bell.resources.move_song_down
import com.mocharealm.bell.resources.move_song_up
import com.mocharealm.bell.resources.save
import com.mocharealm.bell.resources.server_address
import com.mocharealm.bell.resources.settings_add_address
import com.mocharealm.bell.resources.settings_address_assist
import com.mocharealm.bell.resources.settings_address_assist_hint
import com.mocharealm.bell.resources.settings_addresses
import com.mocharealm.bell.resources.settings_reorder_address
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.utils.displayText
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableColumn

@Composable
internal fun ServerAddressSettings(account: AccountSettingsActions, groupColor: Color) {
    val connections = account.connections
    val current by connections.current.collectAsState()
    val session = current ?: return
    val operation = rememberSettingsAccountOperation()
    val addresses = session.addresses
    var showInput by remember(session.storageServer) { mutableStateOf(false) }
    var input by remember(session.storageServer) { mutableStateOf(TextFieldValue()) }
    val add = stringResource(Res.string.settings_add_address)
    val delete = stringResource(Res.string.delete)
    val reorder = stringResource(Res.string.settings_reorder_address)
    val moveUp = stringResource(Res.string.move_song_up)
    val moveDown = stringResource(Res.string.move_song_down)

    fun move(from: Int, to: Int): Boolean {
        if (
            operation.running ||
                from !in addresses.indices ||
                to !in addresses.indices ||
                from == to
        )
            return false
        connections.reorderAddresses(addresses.toMutableList().apply { add(to, removeAt(from)) })
        return true
    }

    fun remove(address: String) {
        operation.run { connections.removeAddress(address) }
    }

    MusicPage(
        stringResource(Res.string.settings_addresses),
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "address-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    SettingsGroup(groupColor) {
                        SettingsListRow(
                            title = stringResource(Res.string.settings_address_assist),
                            showTopSeparator = false,
                            trailing = {
                                SettingsNativeSwitch(
                                    session.addressAssist,
                                    connections::setAssist,
                                    enabled = !operation.running,
                                )
                            },
                        )
                    }
                    SettingsFooter(stringResource(Res.string.settings_address_assist_hint))
                }
                Column {
                    SettingsGroup(groupColor) {
                        ReorderableColumn(
                            list = addresses,
                            onSettle = { from, to -> move(from, to) },
                        ) { index, address, _ ->
                            key(address) {
                                ReorderableItem(modifier = Modifier.fillMaxWidth()) {
                                    val active = session.server == address
                                    val row: @Composable () -> Unit = {
                                        SettingsListRow(
                                            title = address,
                                            modifier =
                                                Modifier.semantics {
                                                    selected = active
                                                    if (addresses.size > 1 && !operation.running) {
                                                        customActions =
                                                            listOf(
                                                                CustomAccessibilityAction(delete) {
                                                                    remove(address)
                                                                    true
                                                                }
                                                            )
                                                    }
                                                },
                                            onClick =
                                                if (
                                                    !active && !session.addressAssist &&
                                                        !operation.running
                                                ) {
                                                    {
                                                        operation.run {
                                                            connections.selectAddress(address)
                                                        }
                                                    }
                                                } else null,
                                            showDisclosure = false,
                                            showTopSeparator = index > 0,
                                            trailing = {
                                                Row(
                                                    horizontalArrangement =
                                                        Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    if (active)
                                                        MusicIcon(
                                                            "checkmark",
                                                            Color(0xFF007AFF),
                                                            19.dp,
                                                        )
                                                    if (addresses.size > 1) {
                                                        Box(
                                                            Modifier.size(36.dp)
                                                                .then(
                                                                    if (operation.running) Modifier
                                                                    else Modifier.draggableHandle()
                                                                )
                                                                .semantics {
                                                                    contentDescription = reorder
                                                                    customActions = buildList {
                                                                        if (index > 0)
                                                                            add(
                                                                                CustomAccessibilityAction(
                                                                                    moveUp
                                                                                ) {
                                                                                    move(
                                                                                        index,
                                                                                        index - 1,
                                                                                    )
                                                                                }
                                                                            )
                                                                        if (
                                                                            index < addresses.lastIndex
                                                                        )
                                                                            add(
                                                                                CustomAccessibilityAction(
                                                                                    moveDown
                                                                                ) {
                                                                                    move(
                                                                                        index,
                                                                                        index + 1,
                                                                                    )
                                                                                }
                                                                            )
                                                                    }
                                                                },
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            MusicIcon(
                                                                "line.3.horizontal",
                                                                Color(0xFF8E8E93),
                                                                20.dp,
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (addresses.size > 1 && !operation.running) {
                                        SettingsSwipeDelete(
                                            id = address,
                                            label = delete,
                                            onDelete = { remove(address) },
                                            content = row,
                                        )
                                    } else row()
                                }
                            }
                        }
                        SettingsTextActionRow(
                            title = add,
                            showTopSeparator = addresses.isNotEmpty(),
                            enabled = !operation.running,
                        ) {
                            operation.clearError()
                            input = TextFieldValue()
                            showInput = true
                        }
                    }
                    if (!showInput)
                        operation.error?.let { SettingsFooter(it.displayText()) }
                }
            }
        }
    }

    SettingsAlertDialog(
        onDismissRequest = { if (!operation.running) showInput = false },
        title = add,
        message = if (showInput) operation.error?.displayText() else null,
        visible = showInput,
        buttons =
            listOf(
                SettingsAlertAction(
                    stringResource(Res.string.cancel),
                    { showInput = false },
                    SettingsAlertActionRole.Cancel,
                    enabled = !operation.running,
                ),
                SettingsAlertAction(
                    stringResource(Res.string.save),
                    {
                        operation.run {
                            connections.addAddress(input.text.trim())
                            showInput = false
                        }
                    },
                    enabled = input.text.isNotBlank() && !operation.running,
                ),
            ),
    ) {
        SettingsAlertFields {
            SettingsAddressInput(input, { input = it }, stringResource(Res.string.server_address))
        }
    }
}
