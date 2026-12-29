// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.data.network.mediabrowser.JellyfinDialect
import com.mocharealm.bell.data.network.mediabrowser.MediaBrowserApi
import com.mocharealm.bell.data.network.plex.PlexApi
import com.mocharealm.bell.data.network.subsonic.SubsonicApi
import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.PlaylistArtworkStorage
import com.mocharealm.bell.domain.repository.BellRepositories
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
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

fun createServerApi(
    client: HttpClient,
    deviceName: () -> String = { "Bell" },
    supportsVolumeControl: Boolean = false,
    preferencesStorage: ClientPreferencesStorage? = null,
    playlistArtwork: PlaylistArtworkStorage? = null,
    deviceIconUrls: Flow<String> = emptyFlow(),
    platformName: String = "Android",
    supportsBellHandoff: () -> Boolean = { true },
    handoffState: Flow<Boolean>? = null,
): ServerApi =
    ProtocolServerApi(
        probe = ServerProtocolProbe(client),
        mediaBrowser = MediaBrowserApi(client, deviceName, supportsVolumeControl, deviceIconUrls = deviceIconUrls,
            supportsBellHandoff = supportsBellHandoff, handoffState = handoffState),
        plex = PlexApi(client, platformName = platformName, deviceName = deviceName, preferencesStorage = preferencesStorage),
        subsonic = SubsonicApi(client, preferencesStorage, playlistArtwork),
    )

fun ServerApi.repositories() =
    BellRepositories(
        account = this,
        catalog = this,
        search = this,
        lyrics = this,
        playlists = this,
        preferences = this,
        userData = this,
        playback = this,
        streams = this,
        artwork = this,
        syncPlay = this,
    )
