// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.data.network.mediabrowser.JellyfinDialect
import com.mocharealm.bell.data.network.mediabrowser.MediaBrowserApi
import com.mocharealm.bell.data.network.mediabrowser.asRepositories
import com.mocharealm.bell.domain.repository.BellRepositories
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

val wireJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

fun configureClient(config: HttpClientConfig<*>) =
    with(config) {
        expectSuccess = true
        install(ContentNegotiation) { json(wireJson) }
        install(WebSockets)
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
        }
    }

class JellyfinApi(
    client: io.ktor.client.HttpClient,
    deviceName: () -> String = { "Bell" },
    supportsVolumeControl: Boolean = false,
) : MediaBrowserApi(client, deviceName, supportsVolumeControl, JellyfinDialect)

fun MediaBrowserApi.repositories(): BellRepositories = asRepositories()

fun JellyfinApi.repositories(): BellRepositories = asRepositories()
