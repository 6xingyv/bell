// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.domain.model.SyncPlayGroupEvent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.jsonObject

class JellyfinSyncPlayWireTest {
    @Test
    fun readsTheGroupUpdateInsideTheWebSocketMessage() {
        HttpClient(MockEngine { error("Unexpected HTTP request") }).use { client ->
            val api = JellyfinApi(client)
            fun decode(frame: String) =
                api.decodeGroupEvent(wireJson.parseToJsonElement(frame).jsonObject)?.event
            val joined =
                assertIs<SyncPlayGroupEvent.Joined>(
                    decode(
                        """{"MessageType":"SyncPlayGroupUpdate","Data":{"GroupId":"group","Type":"GroupJoined","Data":{"GroupId":"group","GroupName":"Music","Participants":["Account"]}}}"""
                    )
                )
            assertEquals("group", joined.group.id)
            assertEquals(listOf("Account"), joined.group.participants)

            val queue =
                assertIs<SyncPlayGroupEvent.QueueChanged>(
                        decode(
                            """{"MessageType":"SyncPlayGroupUpdate","Data":{"GroupId":"group","Type":"PlayQueue","Data":{"Reason":"NewPlaylist","Playlist":[{"ItemId":"song","PlaylistItemId":"entry","AddedByUserId":"user","AddedByUserName":"Account"}],"PlayingItemIndex":0,"StartPositionTicks":123450000,"IsPlaying":true}}}"""
                        )
                    )
                    .queue
            assertEquals("group", queue.groupId)
            assertEquals("entry", queue.entries.single().id)
            assertEquals("Account", queue.entries.single().userName)
            assertEquals(12_345L, queue.positionMs)
            assertEquals(
                SyncPlayGroupEvent.MembershipChanged,
                decode(
                    """{"MessageType":"SyncPlayGroupUpdate","Data":{"GroupId":"group","Type":"UserJoined","Data":"Account"}}"""
                ),
            )
        }
    }
}
