// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.data.playback.mediaScope
import com.mocharealm.bell.data.storage.FileMediaLibrary
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineLibraryTest {
    private val session =
        Session(
            "http://library.test",
            "fixture-token",
            User("fixture-user", "fixture"),
            "test-device",
        )
    private val payload = ByteArray(128 * 1024) { (it % 251).toByte() }
    private val song = Item("song", "Song", album = "Album", albumId = "album", ticks = 900_000_000)
    private val artwork =
        java.util.Base64.getDecoder()
            .decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jVxkAAAAASUVORK5CYII="
            )
    private var emptySongArtwork = false
    private var version = 1
    private var online = true
    private val requests = java.util.Collections.synchronizedList(mutableListOf<String>())

    private val analysisId = "aa00112233445566778899aabbccddee"
    private var analysisBody =
        """{"schemaVersion":1,"duration":90.0,"features":{"key":{"global":{"key":"C:major","confidence":0.95}},"rhythm":{"bpm":124},"futureField":[42]}}"""

    private fun client() =
        HttpClient(
            MockEngine { request ->
                check(online) { "Offline fixture" }
                val path = request.url.encodedPath
                requests += path
                val body =
                    when (path) {
                        "/MusicAnalysis/Items/$analysisId" -> analysisBody
                        "/Items/song" ->
                            """{"Id":"song","Name":"Song $version","Type":"Audio","Album":"Album","AlbumId":"album","RunTimeTicks":900000000,"ImageTags":{"Primary":"cover"},"ExtendedMetadata":{"allFields":true}}"""
                        "/Items/album" ->
                            """{"Id":"album","Name":"Album","Type":"MusicAlbum","Overview":"Album description $version","AlbumArtists":[{"Id":"artist","Name":"Album artist"}],"ExtraAlbumField":42}"""
                        "/Items" ->
                            """{"Items":[{"Id":"song","Name":"Song $version","Type":"Audio","AlbumId":"album","RunTimeTicks":900000000}],"TotalRecordCount":1}"""
                        "/Audio/song/Lyrics" ->
                            """{"Metadata":{"Artists":[{"Id":"v1","Type":"person"}]},"Tracks":[{"Type":"Main","Lines":[{"Text":"original $version","Start":0,"End":10000000,"SourceKey":"L1"}]},{"Type":"Translation","Language":"fr","Lines":[{"Text":"français","Start":0,"SourceKey":"L1"}]},{"Type":"Translation","Language":"de","Lines":[{"Text":"Deutsch","Start":0,"SourceKey":"L1"}]},{"Type":"Phonetic","Lines":[{"Text":"reading","Start":0,"SourceKey":"L1"}]},{"Type":"Background","Lines":[{"Text":"backing","Start":0,"ParentKey":"L1","SourceKey":"L1/bg/0"}]}],"ExtraLyricField":{"kept":true}}"""
                        else -> null
                    }
                if (body != null)
                    respond(
                        body,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                else if (path.endsWith("/Images/Primary"))
                    respond(
                        if (emptySongArtwork && path == "/Items/song/Images/Primary") byteArrayOf()
                        else artwork,
                        HttpStatusCode.OK,
                    )
                else if (path == "/Audio/song/stream")
                    respond(
                        payload,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, payload.size.toString()),
                    )
                else error("Unexpected fixture endpoint $path")
            }
        ) {
            configureClient(this)
        }

    private fun temporary() =
        Files.createTempDirectory(
                File(System.getProperty("jellify.cacheDir", "D:/BellBuildCache"))
                    .apply { mkdirs() }
                    .toPath(),
                "offline-test-",
            )
            .toFile()

    @Test
    fun aSingleDownloadRetainsFullDocumentsAndPlaysLocallyAfterRestart() = runBlocking {
        val root = temporary()
        val client = client()
        val cache = StreamingAudioCache(File(root, "cache"), client)
        val api = JellyfinApi(client)
        val media = FileMediaLibrary(File(root, "media"), cache, offlineMediaSource = api)
        try {
            media.download(session, song)
            assertTrue("song" in media.downloaded(session))
            assertEquals(5, media.lyrics(session, "song")!!.tracks.size)
            assertEquals("Album artist", media.item(session, "album")!!.albumArtists.single().name)
            assertEquals("song", media.tracks(session, "album")!!.single().id)
            val folder = File(root, "media/${mediaScope(session)}/items/${mediaHash("song")}")
            assertTrue(File(folder, "item.json").readText().contains("ExtendedMetadata"))
            assertTrue(File(folder, "lyrics.json").readText().contains("ExtraLyricField"))
            online = false
            requests.clear()
            val restarted = FileMediaLibrary(File(root, "media"), cache, offlineMediaSource = api)
            val source = restarted.source(api, session, song)
            assertTrue(source.url.startsWith("file:"))
            assertContentEquals(payload, File(java.net.URI(source.url)).readBytes())
            assertEquals(5, restarted.lyrics(session, "song")!!.tracks.size)
            assertTrue(requests.isEmpty())
        } finally {
            media.close()
            client.close()
        }
    }

    private fun analysisSource(api: JellyfinApi) = object : OfflineMediaSource by api {
        override suspend fun analysisDocument(session: Session, itemId: String): String? {
            check(itemId == song.id)
            return api.analysisDocument(session, analysisId)
        }
    }

    @Test
    fun downloadedAnalysisSurvivesRestartAndFailedRefresh() = runBlocking {
        val root = temporary()
        val client = client()
        val folder = File(root, "media")
        val cache = StreamingAudioCache(File(root, "cache"), client)
        val media = FileMediaLibrary(folder, cache, offlineMediaSource = analysisSource(JellyfinApi(client)))
        try {
            media.download(session, Item("album", "Album", "MusicAlbum"))
            val file = File(folder, "${mediaScope(session)}/items/${mediaHash(song.id)}/analysis.json")
            assertTrue(file.readText().contains("futureField"))
            assertEquals(1, requests.count { it == "/MusicAnalysis/Items/$analysisId" })
            analysisBody = "invalid"
            media.refresh(session, true)
            assertTrue(file.readText().contains("futureField"))
            online = false
            requests.clear()
            val restarted = FileMediaLibrary(folder, cache)
            val stored = restarted.trackAnalysis(session, song.id)
            assertEquals("C:major", stored?.features?.key?.global?.key)
            assertEquals(124.0, stored?.features?.rhythm?.bpm)
            assertNull(restarted.trackAnalysis(session.copy(user = User("other")), song.id))
            assertTrue(requests.isEmpty())
            restarted.removeDownload(session, song)
            assertTrue(!file.exists())
            assertNull(restarted.trackAnalysis(session, song.id))
        } finally {
            media.close()
            client.close()
        }
    }

    @Test
    fun invalidAnalysisDoesNotBlockAudioAndLaterReadsRepairTheSidecar() = runBlocking {
        val root = temporary()
        val client = client()
        val media = FileMediaLibrary(
            File(root, "media"),
            StreamingAudioCache(File(root, "cache"), client),
            offlineMediaSource = analysisSource(JellyfinApi(client)),
        )
        try {
            val valid = analysisBody
            analysisBody = "not an analysis"
            media.download(session, song)
            assertTrue(song.id in media.downloaded(session))
            assertNull(media.trackAnalysis(session, song.id))
            analysisBody = valid
            assertEquals(124.0, media.trackAnalysis(session, song.id)?.features?.rhythm?.bpm)
            analysisBody = "invalid"
            assertEquals(124.0, media.trackAnalysis(session, song.id)?.features?.rhythm?.bpm)
        } finally {
            media.close()
            client.close()
        }
    }

    @Test
    fun fullAlbumMetadataRefreshesOnlyWhenDueOrForced() = runBlocking {
        val root = temporary()
        val client = client()
        val api = JellyfinApi(client)
        val media =
            FileMediaLibrary(
                File(root, "media"),
                StreamingAudioCache(File(root, "cache"), client),
                offlineMediaSource = api,
            )
        try {
            media.download(session, Item("album", "Album", "MusicAlbum"))
            requests.clear()
            version = 2
            media.refresh(session, false)
            assertTrue(requests.isEmpty())
            media.refresh(session, true)
            assertEquals("Song 2", media.item(session, "song")!!.name)
            assertEquals("Album description 2", media.item(session, "album")!!.overview)
            assertEquals(
                "original 2",
                media.lyrics(session, "song")!!.tracks.first().lines.single().text,
            )
            assertTrue("song" in media.downloaded(session))
            val old = File(root, "media/${mediaScope(session)}/index.json")
            val raw = wireJson.parseToJsonElement(old.readText()).jsonObject
            val entries =
                raw["entries"]!!.jsonObject.mapValues { (_, record) ->
                    JsonObject(record.jsonObject + ("updated" to JsonPrimitive(0)))
                }
            old.writeText(JsonObject(raw + ("entries" to JsonObject(entries))).toString())
            val restarted =
                FileMediaLibrary(
                    File(root, "media"),
                    media.audioCache,
                    offlineMediaSource = api,
                )
            version = 3
            restarted.refresh(session, false)
            assertEquals("Song 3", restarted.item(session, "song")!!.name)
        } finally {
            media.close()
            client.close()
        }
    }

    @Test
    fun checkpointsPreserveQueueOrderProgressModesAndAccountIsolation() = runBlocking {
        val root = temporary()
        val client = client()
        val media =
            FileMediaLibrary(File(root, "media"), StreamingAudioCache(File(root, "cache"), client))
        try {
            val saved =
                PlaybackCheckpoint(listOf(song, Item("next", "Next")), 1, 12345, true, true, true)
            media.savePlayback(session, saved)
            val restarted = FileMediaLibrary(File(root, "media"), media.audioCache)
            assertEquals(saved, restarted.loadPlayback(session))
            assertNull(restarted.loadPlayback(session.copy(user = User("another"))))
            restarted.savePlayback(session, saved.copy(positionMs = 6000, capturedAt = 200))
            restarted.savePlayback(session, saved.copy(positionMs = 9000, capturedAt = 100))
            assertEquals(6000L, restarted.loadPlayback(session)!!.positionMs)
        } finally {
            media.close()
            client.close()
        }
    }

    @Test
    fun emptyDownloadedArtworkIsRepairedAndFallsBackWithoutDownloadingAudioAgain() = runBlocking {
        val root = temporary()
        val client = client()
        val api = JellyfinApi(client)
        val media =
            FileMediaLibrary(
                File(root, "media"),
                StreamingAudioCache(File(root, "cache"), client),
                offlineMediaSource = api,
            )
        try {
            media.download(session, song)
            val art = File(root, "media/${mediaScope(session)}/art/${mediaHash("song")}.image")
            val albumArt =
                File(root, "media/${mediaScope(session)}/art/${mediaHash("album")}.image")
            art.writeBytes(byteArrayOf())
            assertTrue(media.image(session, song)!!.contains(mediaHash("album")))
            requests.clear()
            media.refresh(session, false)
            assertContentEquals(artwork, art.readBytes())
            assertTrue(media.image(session, song)!!.contains(mediaHash("song")))
            assertTrue(requests.none { it.endsWith("/stream") })
            art.writeBytes(byteArrayOf())
            emptySongArtwork = true
            media.refresh(session, false)
            assertContentEquals(artwork, albumArt.readBytes())
            assertTrue(media.image(session, song)!!.contains(mediaHash("album")))
            assertTrue("song" in media.downloaded(session))
        } finally {
            media.close()
            client.close()
        }
    }
}
