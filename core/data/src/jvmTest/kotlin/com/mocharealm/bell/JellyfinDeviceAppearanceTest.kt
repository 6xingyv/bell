// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.mediabrowser.MediaBrowserApi
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.DeviceAppearanceV1
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JellyfinDeviceAppearanceTest {
    private val session = Session("https://appearance.invalid/prefix", "fake-private-token", User("owner"), "self")
    private val desk = url(DeviceAppearance(DeviceAppearance.Type.Desktop))
    private val phone = url(DeviceAppearance(DeviceAppearance.Type.Phone, DeviceAppearance.Rotation.R270))
    private val posts = Channel<JsonObject>(Channel.UNLIMITED)

    @Test fun fullReportRemainsCompleteAndReconnectPublishesLatestAppearance() = runTest {
        val state = MutableStateFlow(desk)
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/prefix/Sessions/Capabilities/Full", request.url.encodedPath)
            assertTrue(request.url.parameters.names().isEmpty())
            posts.send(wireJson.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject)
            respond("", HttpStatusCode.NoContent)
        }
        HttpClient(engine) { configureClient(this) }.use { client ->
            val api = MediaBrowserApi(client, supportsVolumeControl = true, deviceIconUrls = state)
            val ready = CompletableDeferred<Unit>()
            val first = launch { api.publishPlaybackCapabilities(session, ready) }
            ready.await()
            checkFull(posts.receive(), desk)
            state.value = phone
            checkFull(posts.receive(), phone)
            state.value = phone
            first.cancelAndJoin()
            assertFalse(posts.tryReceive().isSuccess)
            val restartedReady = CompletableDeferred<Unit>()
            val restarted = launch { api.publishPlaybackCapabilities(session, restartedReady) }
            restartedReady.await()
            checkFull(posts.receive(), phone)
            restarted.cancelAndJoin()
        }
    }

    @Test fun stockSessionFeedParsesMetadataWithoutFetchingIconsAndKeepsOwnerFilter() = runTest {
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/prefix/Sessions", request.url.encodedPath)
            assertEquals("owner", request.url.parameters["controllableByUserId"])
            fun row(id: String, owner: String, icon: String) =
                """{"Id":"$id","UserId":"$owner","DeviceId":"$id","IconUrl":$icon,"Client":"Bell","SupportsMediaControl":true,"PlayableMediaTypes":["Audio"]}"""
            respond(
                listOf(row("phone", "owner", "\"$phone\""), row("foreign", "other", "\"$desk\""),
                    row("legacy", "owner", "\"https://must-not-fetch.invalid/icon.svg\""), row("malformed", "owner", "{}"))
                    .joinToString(",", "[", "]"),
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        HttpClient(engine) { configureClient(this) }.use { client ->
            val devices = MediaBrowserApi(client).playbackDevices(session).associateBy { it.id }
            assertEquals(setOf("phone", "legacy", "malformed"), devices.keys)
            assertEquals(DeviceAppearance(DeviceAppearance.Type.Phone, DeviceAppearance.Rotation.R270), devices.getValue("phone").appearance)
            assertNull(devices.getValue("legacy").appearance)
            assertNull(devices.getValue("malformed").appearance)
        }
    }

    private fun checkFull(report: JsonObject, iconUrl: String) {
        assertEquals(iconUrl, report.getValue("IconUrl").jsonPrimitive.content)
        assertEquals(listOf("Audio"), (report["PlayableMediaTypes"] as JsonArray).map { it.jsonPrimitive.content })
        assertEquals("true", report.getValue("SupportsMediaControl").jsonPrimitive.content)
        assertEquals(listOf("PlayMediaSource", "SetVolume"), (report["SupportedCommands"] as JsonArray).map { it.jsonPrimitive.content })
    }

    private fun url(appearance: DeviceAppearance) = checkNotNull(DeviceAppearanceV1.iconUrl(appearance, "<svg/>"))
}
