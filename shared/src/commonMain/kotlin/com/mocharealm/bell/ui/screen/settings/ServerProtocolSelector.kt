// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.server_type
import com.mocharealm.bell.resources.server_type_choose
import com.mocharealm.bell.resources.server_type_detecting
import com.mocharealm.bell.resources.server_type_plex_sign_in
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

internal class ServerProtocolSelection {
    var manual by mutableStateOf<ServerProtocol?>(null)
    var detected by mutableStateOf<ServerProtocol?>(null)
    var detecting by mutableStateOf(false)

    val selected
        get() = manual ?: detected

    val canConnect
        get() = selected != null && selected != ServerProtocol.Plex
}

@Composable
internal fun rememberServerProtocolSelection(
    address: String,
    active: Boolean,
    detect: suspend (String) -> ServerProtocol?,
): ServerProtocolSelection {
    val server = address.trim()
    val selection = remember(server.trimEnd('/')) { ServerProtocolSelection() }
    LaunchedEffect(selection, active) {
        if (!active || server.isBlank() || selection.manual != null || selection.detected != null)
            return@LaunchedEffect
        selection.detecting = true
        try {
            delay(450)
            selection.detected = detect(server)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            selection.detected = null
        } finally {
            selection.detecting = false
        }
    }
    return selection
}

@Composable
internal fun ServerProtocolSelector(selection: ServerProtocolSelection, enabled: Boolean) {
    val selected = selection.selected
    val placeholder =
        stringResource(
            if (selection.detecting) Res.string.server_type_detecting
            else Res.string.server_type_choose
        )
    val options = ServerProtocol.entries.associate { it.name to it.name }
    SettingsListRow(
        title = stringResource(Res.string.server_type),
        subtitle =
            if (selected == ServerProtocol.Plex) stringResource(Res.string.server_type_plex_sign_in)
            else null,
        detail = if (!enabled) selected?.name ?: placeholder else null,
        showDisclosure = false,
        enabled = enabled,
        trailing =
            if (enabled) {
                {
                    SettingsPopupSelector(selected?.name ?: placeholder, options) {
                        selection.manual = ServerProtocol.valueOf(it)
                    }
                }
            } else null,
    )
}
