// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.model.musicRequire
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

    internal suspend fun items(
        session: Session,
        types: String,
        parent: String? = null,
        search: String? = null,
        favorites: Boolean = false,
    ): List<Item> {
        val requested = types.split(',')
        if (!search.isNullOrBlank()) {
            return search(session, search).filter {
                it.type in requested && (!favorites || it.userData.favorite)
            }
        }
        if (favorites) {
            val starred = request(session, "getStarred2").starred2 ?: return emptyList()
            return (starred.album.map(SubsonicAlbum::toItem) +
                    starred.artist.map(SubsonicArtist::toItem) +
                    starred.song.map(SubsonicSong::toItem))
                .filter { it.type in requested }
        }
        return requested.flatMap { type ->
            when (type) {
                "MusicAlbum" ->
                    if (parent == null) allAlbums(session) else artist(session, parent).second
                "MusicArtist" -> artists(session)
                "Playlist" ->
                    request(session, "getPlaylists")
                        .playlists
                        ?.playlist
                        .orEmpty()
                        .map(SubsonicPlaylist::toItem)
                "Audio" -> if (parent == null) allSongs(session) else album(session, parent).second
                else -> emptyList()
            }
        }
    }

    internal suspend fun allAlbums(session: Session): List<Item> = pages { offset ->
        request(
                session,
                "getAlbumList2",
                mapOf(
                    "type" to "alphabeticalByName",
                    "size" to "200",
                    "offset" to offset.toString(),
                ),
            )
            .albumList2
            ?.album
            .orEmpty()
            .map(SubsonicAlbum::toItem)
    }

    private suspend fun allSongs(session: Session): List<Item> = pages { offset ->
        request(
                session,
                "search3",
                mapOf(
                    "query" to "",
                    "artistCount" to "0",
                    "albumCount" to "0",
                    "songCount" to "200",
                    "songOffset" to offset.toString(),
                ),
            )
            .searchResult3
            ?.song
            .orEmpty()
            .map(SubsonicSong::toItem)
    }

    private suspend fun pages(load: suspend (Int) -> List<Item>): List<Item> {
        val result = linkedMapOf<String, Item>()
        var offset = 0
        while (true) {
            val page = load(offset)
            val previousSize = result.size
            page.forEach { result[it.id] = it }
            if (page.isEmpty() || result.size == previousSize) break
            offset += page.size
        }
        return result.values.toList()
    }

    internal suspend fun item(session: Session, id: String): Item? {
        for (method in listOf("getSong", "getAlbum", "getArtist", "getPlaylist")) {
            val result =
                try {
                    request(session, method, mapOf("id" to id))
                } catch (error: SubsonicRequestError) {
                    if (error.code != 70) throw error
                    continue
                }
            val item =
                result.song?.toItem()
                    ?: result.album?.toItem()
                    ?: result.artist?.toItem()
                    ?: result.playlist?.toItem()
            if (item != null) return item
        }
        return null
    }

    internal suspend fun playlist(session: Session, id: String): SubsonicPlaylist =
        requireNotNull(request(session, "getPlaylist", mapOf("id" to id)).playlist)

    internal suspend fun addToPlaylist(session: Session, id: String, ids: List<String>) {
        request(
            session,
            "updatePlaylist",
            mapOf("playlistId" to id),
            ids.map { "songIdToAdd" to it },
        )
    }

    internal suspend fun createPlaylist(session: Session, name: String, ids: List<String>): String =
        requireNotNull(
            request(
                    session,
                    "createPlaylist",
                    mapOf("name" to name),
                    ids.map { "songId" to it },
                )
                .playlist
                ?.id
        )

    internal suspend fun renamePlaylist(session: Session, id: String, name: String) {
        request(session, "updatePlaylist", mapOf("playlistId" to id, "name" to name))
    }

    internal suspend fun deletePlaylist(session: Session, id: String) {
        request(session, "deletePlaylist", mapOf("id" to id))
    }

    internal suspend fun jukebox(
        session: Session,
        action: String,
        options: Map<String, String> = emptyMap(),
        ids: List<String> = emptyList(),
    ): SubsonicJukebox? {
        val response =
            try {
                request(
                    session,
                    "jukeboxControl",
                    options + ("action" to action),
                    ids.map { "id" to it },
                )
            } catch (error: com.mocharealm.bell.domain.model.MusicException) {
                if (action == "get" && error.error.kind == MusicErrorKind.Unauthorized) return null
                throw error
            } catch (error: SubsonicRequestError) {
                if (action == "get" && error.code in listOf(0, 70)) return null
                throw error
            } catch (error: io.ktor.client.plugins.ClientRequestException) {
                if (action == "get" && error.response.status.value in listOf(401, 403, 404, 501))
                    return null
                throw error
            }
        return response.jukeboxPlaylist ?: response.jukeboxStatus
    }

    internal suspend fun validate(session: Session) {
        request(session, "ping")
    }

    internal suspend fun scrobble(session: Session, id: String, submission: Boolean) {
        request(session, "scrobble", mapOf("id" to id, "submission" to submission.toString()))
    }

    internal suspend fun favorite(session: Session, item: Item, value: Boolean) {
        val key =
            when (item.type) {
                "MusicAlbum" -> "albumId"
                "MusicArtist" -> "artistId"
                else -> "id"
            }
        request(session, if (value) "star" else "unstar", mapOf(key to item.id))
    }

    internal suspend fun lyricsById(session: Session, id: String): LyricDocument {
        val tracks =
            try {
                request(session, "getLyricsBySongId", mapOf("id" to id))
                    .lyricsList
                    ?.structuredLyrics
                    .orEmpty()
            } catch (error: SubsonicRequestError) {
                if (error.code !in listOf(0, 70)) throw error
                emptyList()
            } catch (error: io.ktor.client.plugins.ClientRequestException) {
                if (error.response.status.value !in listOf(404, 405, 501)) throw error
                emptyList()
            }
        if (tracks.any { it.line.isNotEmpty() }) return tracks.toLyricDocument()
        val song = song(session, id)
        return lyrics(session, song.albumArtist.orEmpty(), song.name)
    }

    internal suspend fun artistTracks(session: Session, id: String): List<Item> =
        artist(session, id).second.flatMap { album(session, it.id).second }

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

    fun streamUrl(session: Session, id: String, maxBitRate: Int? = null): String =
        authenticatedUrl(
            session,
            "stream",
            buildMap {
                put("id", id)
                if (maxBitRate != null) put("maxBitRate", maxBitRate.toString())
                else put("format", "raw")
            },
        )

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
        repeated: List<Pair<String, String>> = emptyList(),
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
                    repeated.forEach { (key, value) -> this.parameters.append(key, value) }
                }
                .buildString()
        val response = client.get(url).body<SubsonicEnvelope>().response
        if (response.status != "ok") {
            musicRequire(response.error?.code !in 40..50, MusicErrorKind.Unauthorized)
            throw SubsonicRequestError(response.error?.code, response.error?.message.orEmpty())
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

private class SubsonicRequestError(val code: Int?, message: String) : IllegalStateException(message)
