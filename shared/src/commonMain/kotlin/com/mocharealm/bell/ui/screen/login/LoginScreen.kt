// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.password
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.resources.connect_library
import com.mocharealm.bell.resources.connecting
import com.mocharealm.bell.resources.login_subtitle
import com.mocharealm.bell.resources.password
import com.mocharealm.bell.resources.server_address
import com.mocharealm.bell.resources.settings_server
import com.mocharealm.bell.resources.username
import com.mocharealm.bell.ui.composables.BellButton
import com.mocharealm.bell.ui.composables.BellField
import com.mocharealm.bell.ui.composables.BellFormSurface
import com.mocharealm.bell.ui.composables.BellGroup
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.referenceTopInset
import com.mocharealm.bell.ui.screen.settings.ServerProtocolSelector
import com.mocharealm.bell.ui.screen.settings.rememberServerProtocolSelection
import com.mocharealm.bell.ui.utils.displayText
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LoginScreen(viewModel: LoginViewModel) {
    val text_app_name = stringResource(Res.string.app_name)
    val text_connect_library = stringResource(Res.string.connect_library)
    val text_connecting = stringResource(Res.string.connecting)
    val text_login_subtitle = stringResource(Res.string.login_subtitle)
    val text_password = stringResource(Res.string.password)
    val text_server_address = stringResource(Res.string.server_address)
    val text_username = stringResource(Res.string.username)

    val observedState by viewModel.state.collectAsState()
    val errorText = observedState.error?.displayText()

    val form by viewModel.form.collectAsState()
    val savedServers by viewModel.inactive.collectAsState()
    val server = form.server
    val protocol =
        rememberServerProtocolSelection(
            server,
            !observedState.loading,
            viewModel.detectServerProtocol,
        )
    val user = form.user
    val password = form.password
    BellFormSurface {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(horizontal = 20.dp, vertical = referenceTopInset() + 14.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item { MusicText(text_app_name, 34, weight = FontWeight.Bold) }
            item { MusicText(text_login_subtitle, 20, color = Color(0xFF737373)) }
            item {
                BellGroup {
                    BellField(
                        server,
                        { viewModel.accept(LoginIntent.ServerChanged(it)) },
                        text_server_address,
                    )
                    ServerProtocolSelector(protocol, !observedState.loading)
                    BellField(
                        user,
                        { viewModel.accept(LoginIntent.UserChanged(it)) },
                        text_username,
                    )
                    BellField(
                        password,
                        { viewModel.accept(LoginIntent.PasswordChanged(it)) },
                        text_password,
                        true,
                    )
                }
            }
            errorText?.let { item { MusicText(it, 15, MusicAccent, lines = 3) } }
            item {
                BellButton(
                    if (observedState.loading) text_connecting else text_connect_library,
                    {
                        protocol.selected?.let {
                            viewModel.accept(LoginIntent.SubmitWithProtocol(it))
                        }
                    },
                    Modifier.fillMaxWidth(),
                    !observedState.loading &&
                        user.isNotBlank() &&
                        server.isNotBlank() &&
                        protocol.canConnect,
                )
            }
            if (savedServers.isNotEmpty()) {
                item { MusicText(stringResource(Res.string.settings_server), 20) }
                items(savedServers.size) { index ->
                    val server = savedServers[index]
                    BellButton(
                        server.serverName.ifBlank { server.server },
                        { viewModel.resumeSavedServer(server) },
                        Modifier.fillMaxWidth(),
                        enabled = !observedState.loading,
                    )
                }
            }
        }
    }
}
