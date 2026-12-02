// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.appendPathSegments

private const val SUBSONIC_API_VERSION = "1.16.1"
private const val CLIENT_NAME = "Bell"

internal expect fun newSubsonicSalt(): String

internal expect fun subsonicMd5Hex(value: String): String

class SubsonicApi(private val client: HttpClient) {
    suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        require(username.isNotBlank()) { "Subsonic username is required" }
        val base = normalizeServer(server)
        val salt = newSubsonicSalt()
        val token = subsonicMd5Hex(password + salt)
        val session =
            Session(
                server = base,
                token = "$salt:$token",
                user = User(id = username, name = username),
                deviceId = deviceId,
                protocol = ServerProtocol.Subsonic,
            )
        request(session, "ping")
        return session
    }

    suspend fun serverType(session: Session): String =
        request(session, "ping").type.ifBlank { "Subsonic" }

    suspend fun musicFolders(session: Session): List<SubsonicMusicFolder> =
        request(session, "getMusicFolders").musicFolders?.musicFolder.orEmpty()

    suspend fun artists(session: Session): List<Item> =
        request(session, "getArtists")
            .artists
            ?.index
            .orEmpty()
            .flatMap { it.artist }
            .map(SubsonicArtist::toItem)

    suspend fun artist(session: Session, id: String): Pair<Item, List<Item>> {
        val value =
            request(session, "getArtist", mapOf("id" to id)).artist
                ?: error("Subsonic server returned no artist for id ${id}")
        return value.toItem() to value.album.map(SubsonicAlbum::toItem)
    }

    suspend fun albums(session: Session, type: String = "newest", size: Int = 500): List<Item> =
        request(session, "getAlbumList2", mapOf("type" to type, "size" to size.toString()))
            .albumList2
            ?.album
            .orEmpty()
            .map(SubsonicAlbum::toItem)

    suspend fun album(session: Session, id: String): Pair<Item, List<Item>> {
        val value =
            request(session, "getAlbum", mapOf("id" to id)).album
                ?: error("Subsonic server returned no album for id ${id}")
        return value.toItem() to value.song.map(SubsonicSong::toItem)
    }

    suspend fun song(session: Session, id: String): Item =
        request(session, "getSong", mapOf("id" to id)).song?.toItem()
            ?: error("Subsonic server returned no song for id ${id}")

    suspend fun search(session: Session, query: String, count: Int = 100): List<Item> =
        request(
                session,
                "search3",
                mapOf(
                    "query" to query,
                    "songCount" to count.toString(),
                    "albumCount" to count.toString(),
                    "artistCount" to count.toString(),
                ),
            )
            .searchResult3
            ?.let { result ->
                result.artist.map(SubsonicArtist::toItem) +
                    result.album.map(SubsonicAlbum::toItem) +
                    result.song.map(SubsonicSong::toItem)
            }
            .orEmpty()

    suspend fun lyrics(session: Session, artist: String, title: String): LyricDocument =
        request(session, "getLyrics", mapOf("artist" to artist, "title" to title))
            .lyrics
            ?.toLyricDocument() ?: LyricDocument()

    suspend fun star(session: Session, id: String) {
        request(session, "star", mapOf("id" to id))
    }

    suspend fun unstar(session: Session, id: String) {
        request(session, "unstar", mapOf("id" to id))
    }

    suspend fun starAlbum(session: Session, id: String) {
        request(session, "star", mapOf("albumId" to id))
    }

    suspend fun unstarAlbum(session: Session, id: String) {
        request(session, "unstar", mapOf("albumId" to id))
    }

    suspend fun starArtist(session: Session, id: String) {
        request(session, "star", mapOf("artistId" to id))
    }

    suspend fun unstarArtist(session: Session, id: String) {
        request(session, "unstar", mapOf("artistId" to id))
    }

    fun streamUrl(session: Session, id: String): String =
        authenticatedUrl(session, "stream", mapOf("id" to id))

    fun artworkUrl(session: Session, item: Item, size: Int? = null): String? =
        item.imageTags["SubsonicCoverArtId"]?.let { coverArtUrl(session, it, size) }

    fun coverArtUrl(session: Session, coverArtId: String, size: Int? = null): String =
        authenticatedUrl(
            session,
            "getCoverArt",
            buildMap {
                put("id", coverArtId)
                size?.let { put("size", it.toString()) }
            },
        )

    private suspend fun request(
        session: Session,
        method: String,
        parameters: Map<String, String> = emptyMap(),
    ): SubsonicResponse {
        require(session.protocol == ServerProtocol.Subsonic) { "Session is not a Subsonic session" }
        val (salt, token) = session.credentials()
        val url =
            URLBuilder(session.server)
                .apply {
                    appendPathSegments("rest", "$method.view")
                    this.parameters.append("u", session.user.name)
                    this.parameters.append("t", token)
                    this.parameters.append("s", salt)
                    this.parameters.append("v", SUBSONIC_API_VERSION)
                    this.parameters.append("c", CLIENT_NAME)
                    this.parameters.append("f", "json")
                    parameters.forEach { (key, value) -> this.parameters.append(key, value) }
                }
                .buildString()
        val response = client.get(url).body<SubsonicEnvelope>().response
        check(response.status == "ok") {
            response.error?.let { "Subsonic API error ${it.code}: ${it.message}" }
                ?: "Subsonic API returned status ${response.status}"
        }
        return response
    }

    private fun authenticatedUrl(
        session: Session,
        method: String,
        parameters: Map<String, String>,
    ): String {
        require(session.protocol == ServerProtocol.Subsonic) { "Session is not a Subsonic session" }
        val (salt, token) = session.credentials()
        return URLBuilder(session.server)
            .apply {
                appendPathSegments("rest", "$method.view")
                this.parameters.append("u", session.user.name)
                this.parameters.append("t", token)
                this.parameters.append("s", salt)
                this.parameters.append("v", SUBSONIC_API_VERSION)
                this.parameters.append("c", CLIENT_NAME)
                this.parameters.append("f", "json")
                parameters.forEach { (key, value) -> this.parameters.append(key, value) }
            }
            .buildString()
    }

    private fun normalizeServer(server: String): String {
        val value = server.trim().let { if ("://" in it) it else "http://$it" }
        val url = Url(value)
        require(url.protocol.name == "http" || url.protocol.name == "https") {
            "Subsonic server must use HTTP or HTTPS"
        }
        require(
            url.host.isNotBlank() &&
                url.user.isNullOrBlank() &&
                url.password.isNullOrBlank() &&
                url.parameters.isEmpty() &&
                url.fragment.isEmpty()
        ) {
            "Invalid Subsonic server address"
        }
        return url.toString().trimEnd('/')
    }

    private fun Session.credentials(): Pair<String, String> {
        val pair = token.split(':', limit = 2)
        require(pair.size == 2 && pair.all(String::isNotBlank)) {
            "Invalid Subsonic session credentials"
        }
        return pair[0] to pair[1]
    }
}
