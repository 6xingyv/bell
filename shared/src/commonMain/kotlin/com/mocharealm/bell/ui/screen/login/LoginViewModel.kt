// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.login

import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LoginState(val loading: Boolean = false, val error: MusicError? = null)

data class LoginForm(val server: String = "", val user: String = "", val password: String = "")

sealed interface LoginIntent {
    data class ServerChanged(val value: String) : LoginIntent

    data class UserChanged(val value: String) : LoginIntent

    data class PasswordChanged(val value: String) : LoginIntent

    data object Submit : LoginIntent

    data class SubmitWithProtocol(val protocol: ServerProtocol) : LoginIntent

    data class Login(val server: String, val user: String, val password: String) : LoginIntent
}

class LoginViewModel(
    private val login: suspend (String, String, String) -> Unit,
    private val mapError: (Exception) -> MusicError,
    val inactive: StateFlow<List<Session>> = MutableStateFlow(emptyList()),
    private val resume: suspend (Session) -> Unit = {},
    val detectServerProtocol: suspend (String) -> ServerProtocol? = { null },
    private val authorizePlex: suspend (String, (String) -> Unit) -> Unit = { _, _ ->
        error("Plex sign-in unavailable")
    },
    private val loginWithProtocol: suspend (String, String, String, ServerProtocol?) -> Unit =
        { server, user, password, _ ->
            login(server, user, password)
        },
) : FeatureViewModel<LoginIntent>() {
    private val formMutable = MutableStateFlow(LoginForm())
    val form: StateFlow<LoginForm> = formMutable
    private val stateMutable = MutableStateFlow(LoginState())
    val state = stateMutable.asStateFlow()
    private var loginJob: Job? = null
    private var requestId = 0L

    override fun accept(intent: LoginIntent) {
        val current = formMutable.value
        when (intent) {
            is LoginIntent.ServerChanged -> {
                formMutable.value = current.copy(server = intent.value)
                return
            }
            is LoginIntent.UserChanged -> {
                formMutable.value = current.copy(user = intent.value)
                return
            }
            is LoginIntent.PasswordChanged -> {
                formMutable.value = current.copy(password = intent.value)
                return
            }
            LoginIntent.Submit,
            is LoginIntent.SubmitWithProtocol -> {
                submit(
                    current.server,
                    current.user,
                    current.password,
                    (intent as? LoginIntent.SubmitWithProtocol)?.protocol,
                )
                formMutable.value = current.copy(password = "")
                return
            }
            else -> Unit
        }
        if (intent is LoginIntent.Login) submit(intent.server, intent.user, intent.password)
    }

    fun signInWithPlex(openBrowser: (String) -> Unit) = runLogin {
        authorizePlex(formMutable.value.server, openBrowser)
    }

    fun cancelSignIn() {
        requestId++
        loginJob?.cancel()
        stateMutable.value = LoginState()
    }

    fun resumeSavedServer(server: Session) = runLogin { resume(server) }

    private fun submit(
        server: String,
        user: String,
        password: String,
        protocol: ServerProtocol? = null,
    ) = runLogin {
        loginWithProtocol(server, user, password, protocol)
    }

    private fun runLogin(connect: suspend () -> Unit) {
        val request = ++requestId
        loginJob?.cancel()
        loginJob = scope.launch {
            stateMutable.value = LoginState(loading = true)
            try {
                connect()
                if (request == requestId) stateMutable.value = LoginState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (request == requestId) stateMutable.value = LoginState(error = mapError(e))
            } finally {
                if (request == requestId)
                    stateMutable.value = stateMutable.value.copy(loading = false)
            }
        }
    }
}
