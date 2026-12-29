// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.data.network.plex.PlexApi
import com.mocharealm.bell.domain.model.Session
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal class ApplePlexLogin(private val plex: PlexApi, private val deviceId: String) {
    suspend fun authorize(openBrowser: (String) -> Unit): List<Session> {
        val pin = plex.createPin()
        // The PIN is deliberately one-time and transient. Only this public Plex
        // URL is passed to the native authorization UI; never the account token.
        openBrowser(plex.authenticationUrl(pin))
        val authorized = withTimeoutOrNull(180_000L) {
            var token: String? = null
            while (token == null) {
                delay(1_000L)
                token = plex.pollPin(pin.id).authToken?.takeIf(String::isNotBlank)
            }
            token
        } ?: throw CoreError("Timeout")
        return plex.sessions(authorized, deviceId).filter {
            it.serverId.isNotBlank() && it.addresses.any(::validConnection)
        }.distinctBy { it.serverId }
    }

    suspend fun connectApprovedAddress(serverURL: String, openBrowser: (String) -> Unit): Session {
        val requested = serverURL.trim().let { if ("://" in it) it else "http://$it" }
        require(validConnection(requested))
        val requestedURL = Url(requested).toString().trimEnd('/')
        val approved = authorize(openBrowser)
        val match = approved.firstNotNullOfOrNull { resource ->
            resource.addresses.firstOrNull {
                validConnection(it) && Url(it).toString().trimEnd('/') == requestedURL
            }?.let { resource to it }
        } ?: throw CoreError("SelectServerAddress")
        // A public machine identifier alone is not consent to give credentials
        // to an unlisted URL. Only use the resource URL approved by Plex.
        return connect(match.first, match.second)
    }

    suspend fun connect(session: Session, selectedAddress: String? = null): Session {
        val addresses = if (selectedAddress != null) {
            require(selectedAddress in session.addresses && validConnection(selectedAddress))
            listOf(selectedAddress)
        } else {
            val available = session.addresses.filter(::validConnection).distinct()
            // Don't silently downgrade authenticated traffic if approved HTTPS addresses exist.
            available.filter { Url(it).protocol == URLProtocol.HTTPS }.ifEmpty {
                throw CoreError("SelectServerAddress")
            }
        }
        for (address in addresses) {
            try {
                val verified = plex.changeServerAddress(session, address)
                // The Plex resource identity, endpoint credentials and library are all confirmed.
                plex.sections(verified)
                return verified.copy(storageServer = verified.server,
                    addresses = (listOf(verified.server) + session.addresses.filter(::validConnection)).distinct())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (selectedAddress != null) throw e
            }
        }
        throw CoreError("Connection")
    }

    private fun validConnection(value: String): Boolean = try {
        val url = Url(value)
        url.protocol in setOf(URLProtocol.HTTP, URLProtocol.HTTPS) && url.host.isNotBlank() &&
            url.user.isNullOrEmpty() && url.password.isNullOrEmpty() &&
            url.parameters.isEmpty() && url.fragment.isEmpty()
    } catch (_: IllegalArgumentException) {
        false
    }
}
