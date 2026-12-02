// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.ServerProtocol
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal class ServerProtocolProbe(private val client: HttpClient) {
    suspend fun detect(base: String): ServerProtocol? = coroutineScope {
        val subsonic = async {
            val envelope =
                read("$base/rest/ping.view?v=1.16.1&c=Bell&f=json", allowAuthError = true)
            val response = envelope?.get("subsonic-response") as? JsonObject
            response?.text("status") in setOf("ok", "failed") &&
                !response?.text("version").isNullOrBlank()
        }
        val mediaBrowser = async { mediaBrowserProtocol(base) }
        val emby = async {
            if (base.endsWith("/emby", true)) null else mediaBrowserProtocol("$base/emby")
        }
        val plex = async {
            plexId(base) != null
        }
        when {
            subsonic.await() -> ServerProtocol.Subsonic
            mediaBrowser.await() != null -> mediaBrowser.await()
            emby.await() == ServerProtocol.Emby -> ServerProtocol.Emby
            plex.await() -> ServerProtocol.Plex
            else -> null
        }
    }

    suspend fun plexId(base: String): String? {
        val identity = read("$base/identity")?.get("MediaContainer") as? JsonObject ?: return null
        if (identity.text("version").isNullOrBlank()) return null
        return identity.text("machineIdentifier")?.takeIf { it.isNotBlank() }
    }

    suspend fun embyBase(base: String): String? =
        when {
            mediaBrowserProtocol(base) == ServerProtocol.Emby -> base
            !base.endsWith("/emby", true) &&
                mediaBrowserProtocol("$base/emby") == ServerProtocol.Emby -> "$base/emby"
            else -> null
        }

    private suspend fun mediaBrowserProtocol(base: String): ServerProtocol? {
        val product = read("$base/System/Info/Public")?.text("ProductName") ?: return null
        return when {
            product.contains("Emby", ignoreCase = true) -> ServerProtocol.Emby
            product.contains("Jellyfin", ignoreCase = true) -> ServerProtocol.Jellyfin
            else -> null
        }
    }

    private suspend fun read(url: String, allowAuthError: Boolean = false): JsonObject? =
        try {
            val response =
                client.get(url) {
                    expectSuccess = false
                    accept(ContentType.Application.Json)
                    timeout { requestTimeoutMillis = 3_000 }
                }
            val status = response.status.value
            if (status in 200..299 || allowAuthError && (status == 400 || status == 401))
                response.body<JsonObject>()
            else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
}
