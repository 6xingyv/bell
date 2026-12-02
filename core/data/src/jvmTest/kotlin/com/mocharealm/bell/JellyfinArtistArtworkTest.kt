// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class JellyfinArtistArtworkTest {
    @Test
    fun usesTheFirstTaggedBackdropAndPreservesTransparentLogos() = runBlocking {
        val session = Session("https://music.test/prefix", "token", User("user"), "device")
        HttpClient(
                MockEngine {
                    assertEquals("/prefix/Items/artist", it.url.encodedPath)
                    respond(
                        """{"Id":"artist","Type":"MusicArtist","ImageTags":{"Logo":"logo"},"BackdropImageTags":["first","second"]}""",
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
                ::configureClient,
            )
            .use { client ->
                val jellyfin = JellyfinApi(client)
                val artist = jellyfin.item(session, "artist")
                val backdrop =
                    Url(
                        assertNotNull(
                            jellyfin.image(session, artist, ArtworkImageType.Backdrop, 900)
                        )
                    )
                val logo =
                    Url(assertNotNull(jellyfin.image(session, artist, ArtworkImageType.Logo, 720)))

                assertEquals("/prefix/Items/artist/Images/Backdrop", backdrop.encodedPath)
                assertEquals("first", backdrop.parameters["tag"])
                assertEquals("900", backdrop.parameters["maxWidth"])
                assertEquals("/prefix/Items/artist/Images/Logo", logo.encodedPath)
                assertEquals("logo", logo.parameters["tag"])
                assertEquals("Png", logo.parameters["format"])
                assertEquals("token", logo.parameters["api_key"])

                val untagged = Item("other", type = "MusicArtist")
                assertNull(jellyfin.image(session, untagged, ArtworkImageType.Logo, 720))
                assertNull(jellyfin.image(session, untagged, ArtworkImageType.Backdrop, 900))
                assertEquals(
                    "/prefix/Items/other/Images/Primary",
                    Url(jellyfin.image(session, untagged, 900)).encodedPath,
                )
            }
    }
}
