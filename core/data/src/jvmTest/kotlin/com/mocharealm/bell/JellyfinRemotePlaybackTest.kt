// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.mediabrowser.decodeRemotePlayback
import com.mocharealm.bell.data.network.repositories
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject

class JellyfinRemotePlaybackTest {
    @Test
    fun decodesVolumeAndBellHandoffCommands() {
        fun decode(message: String) =
            decodeRemotePlayback(wireJson.parseToJsonElement(message).jsonObject)
        assertEquals(
            RemotePlaybackCommand.SetVolume(37),
            decode(
                """{"MessageType":"GeneralCommand","Data":{"Name":"SetVolume","Arguments":{"Volume":"37"}}}"""
            ),
        )
        assertEquals(
            RemotePlaybackCommand.Handoff(
                "transfer",
                false,
                RemotePlaybackCommand.Play(
                    listOf("first", "first", "second"),
                    RemoteQueueMode.PlayNow,
                    1,
                    4210,
                ),
            ),
            decode(
                """{"MessageType":"GeneralCommand","Data":{"Name":"PlayMediaSource","Arguments":{"BellHandoffId":"transfer","BellHandoffAction":"Begin","BellQueue":"first,first,second","BellIndex":"1","BellPositionMs":"4210"}}}"""
            ),
        )
        assertEquals(
            RemotePlaybackCommand.JumpToQueueEntry("transfer/17"),
            decode(
                """{"MessageType":"GeneralCommand","Data":{"Name":"PlayMediaSource","Arguments":{"BellQueueEntryId":"transfer/17"}}}"""
            ),
        )
    }

    @Test
    fun decodesQueueAndSeekCommands() {
        fun decode(message: String) =
            decodeRemotePlayback(wireJson.parseToJsonElement(message).jsonObject)

        assertEquals(
            RemotePlaybackCommand.Play(listOf("one", "two"), RemoteQueueMode.PlayNow, 1, 12_345),
            decode(
                """{"MessageType":"Play","Data":{"ItemIds":["one","two"],"PlayCommand":"PlayNow","StartIndex":1,"StartPositionTicks":123450000}}"""
            ),
        )
        assertEquals(
            RemotePlaybackCommand.Transport(RemoteTransport.Seek, 60_000),
            decode(
                """{"MessageType":"Playstate","Data":{"Command":"Seek","SeekPositionTicks":600000000}}"""
            ),
        )
        assertNull(decode("""{"MessageType":"Playstate","Data":{"Command":"Seek"}}"""))
    }

    @Test
    fun discoversAnIdleAudioClientAndSendsCommandsToItsSession() = runBlocking {
        val session = Session("https://music.test/prefix", "token", User("user"), "local-device")
        HttpClient(
                MockEngine { request ->
                    val params = request.url.parameters
                    when (request.url.encodedPath) {
                        "/prefix/Sessions" -> {
                            assertEquals(HttpMethod.Get, request.method)
                            assertEquals("user", params["controllableByUserId"])
                            respond(
                                """
                                [
                                  {"Id":"local","DeviceId":"local-device","SupportsMediaControl":true,"PlayableMediaTypes":["Audio"]},
                                  {"Id":"idle-session","DeviceId":"remote","DeviceName":"Desk","SupportsMediaControl":true,"PlayableMediaTypes":["Audio"]},
                                  {"Id":"offline","IsActive":false,"SupportsMediaControl":true,"PlayableMediaTypes":["Audio"]},
                                  {"Id":"video","SupportsMediaControl":true,"PlayableMediaTypes":["Video"]}
                                ]
                                """
                                    .trimIndent(),
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }
                        "/prefix/Sessions/idle-session/Playing" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("first,second", params["itemIds"])
                            assertEquals("PlayNow", params["playCommand"])
                            assertEquals("1", params["startIndex"])
                            assertEquals("2340000", params["startPositionTicks"])
                            respond("", HttpStatusCode.NoContent)
                        }
                        "/prefix/Sessions/idle-session/Playing/Seek" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("123400000", params["seekPositionTicks"])
                            respond("", HttpStatusCode.NoContent)
                        }
                        else -> error("Unexpected URL: ${request.url}")
                    }
                }
            ) {
                configureClient(this)
            }
            .use { client ->
                val api = JellyfinApi(client).repositories().remotePlayback
                val target = api.playbackDevices(session).single()
                assertEquals("Desk", target.label)
                assertNull(target.item)
                api.playOnDevice(
                    session,
                    target.id,
                    RemotePlaybackCommand.Play(
                        listOf("first", "second"),
                        RemoteQueueMode.PlayNow,
                        1,
                        234,
                    ),
                )
                api.controlDevice(
                    session,
                    target.id,
                    RemotePlaybackCommand.Transport(RemoteTransport.Seek, 12_340),
                )
            }
    }
}
