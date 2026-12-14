// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.cancel
import com.mocharealm.bell.resources.connect_library
import com.mocharealm.bell.resources.password
import com.mocharealm.bell.resources.server_address
import com.mocharealm.bell.resources.server_type_plex_sign_in
import com.mocharealm.bell.resources.settings_add_server
import com.mocharealm.bell.resources.settings_refresh_server
import com.mocharealm.bell.resources.settings_server
import com.mocharealm.bell.resources.username
import com.mocharealm.bell.ui.composables.BellField
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.utils.displayText
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ServerNameSettings(
    account: AccountSettingsActions,
    groupColor: Color,
    done: () -> Unit,
) {
    val current by account.operations.connections.current.collectAsState()
    val saved by account.operations.connections.inactive.collectAsState()
    val operation = rememberSettingsAccountOperation(account.errorMapper)
    var showInput by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(TextFieldValue()) }
    var formRevision by remember { mutableStateOf(0) }
    val protocol =
        key(formRevision) {
            rememberServerProtocolSelection(
                address.text,
                showInput,
                account.operations::detectServerProtocol,
            )
        }
    val isPlex = protocol.selected == ServerProtocol.Plex
    val openBrowser = LocalUriHandler.current
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val add = stringResource(Res.string.settings_add_server)

    fun closeInput() {
        showInput = false
        password = ""
        operation.clearError()
    }

    MusicPage(
        stringResource(Res.string.settings_server),
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "server-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    val servers = listOfNotNull(current) + saved
                    SettingsGroup(groupColor) {
                        servers.forEachIndexed { index, session ->
                            val selected = session == current
                            SettingsListRow(
                                title = session.serverName.ifBlank { serverLabel(session.server) },
                                subtitle = session.user.name,
                                showTopSeparator = index > 0,
                                showDisclosure = false,
                                enabled = !operation.running,
                                onClick =
                                    if (selected) null
                                    else {
                                        {
                                            operation.run {
                                                account.operations.switchServer(session)
                                                done()
                                            }
                                        }
                                    },
                                trailing =
                                    if (selected) {
                                        { MusicIcon("checkmark", Color(0xFF007AFF), 22.dp) }
                                    } else null,
                            )
                        }
                        SettingsTextActionRow(
                            title = add,
                            showTopSeparator = servers.isNotEmpty(),
                            enabled = !operation.running,
                        ) {
                            formRevision++
                            address = TextFieldValue()
                            username = ""
                            password = ""
                            operation.clearError()
                            showInput = true
                        }
                    }
                }
                Column {
                    SettingsGroup(groupColor) {
                        SettingsTextActionRow(
                            title = stringResource(Res.string.settings_refresh_server),
                            showTopSeparator = false,
                            enabled = !operation.running,
                        ) {
                            operation.run { account.operations.refreshServerName() }
                        }
                    }
                    if (!showInput) operation.error?.let { SettingsFooter(it.displayText()) }
                }
            }
        }
    }

    SettingsAlertDialog(
        onDismissRequest = {
            if (!operation.running || isPlex) {
                operation.cancel()
                closeInput()
            }
        },
        title = add,
        message = if (showInput) operation.error?.displayText() else null,
        visible = showInput,
        buttons =
            listOf(
                SettingsAlertAction(
                    stringResource(Res.string.cancel),
                    {
                        operation.cancel()
                        closeInput()
                    },
                    SettingsAlertActionRole.Cancel,
                    enabled = !operation.running || isPlex,
                ),
                SettingsAlertAction(
                    stringResource(
                        if (isPlex) Res.string.server_type_plex_sign_in
                        else Res.string.connect_library
                    ),
                    {
                        val selected = protocol.selected
                        if (selected != null)
                            operation.run {
                                if (selected == ServerProtocol.Plex) {
                                    account.operations.addPlexServer(
                                        address.text.trim(),
                                        openBrowser::openUri,
                                    )
                                } else {
                                    account.operations.addServer(
                                        address.text.trim(),
                                        username.trim(),
                                        password,
                                        selected,
                                    )
                                }
                                closeInput()
                                done()
                            }
                    },
                    enabled =
                        address.text.isNotBlank() &&
                            (isPlex || username.isNotBlank()) &&
                            !operation.running &&
                            protocol.canConnect,
                ),
            ),
    ) {
        SettingsAlertFields {
            SettingsAddressInput(
                address,
                { if (!operation.running) address = it },
                stringResource(Res.string.server_address),
            )
            ServerProtocolSelector(protocol, !operation.running)
            if (!isPlex) {
                BellField(username, { username = it }, stringResource(Res.string.username))
                BellField(
                    password,
                    { password = it },
                    stringResource(Res.string.password),
                    secret = true,
                )
            }
        }
    }
}
