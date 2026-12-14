// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.data.network.ServerApi
import com.mocharealm.bell.data.network.ServerProtocolProbe
import com.mocharealm.bell.data.network.normalizeServerAddress
import com.mocharealm.bell.data.network.readMusicArtwork
import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.PlaylistArtworkStorage
import com.mocharealm.bell.data.storage.ServerLibraryState
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemotePlaybackPosition
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments

private const val SUBSONIC_API_VERSION = "1.16.1"
private const val CLIENT_NAME = "Bell"

internal expect fun newSubsonicSalt(): String

internal expect fun subsonicMd5Hex(value: String): String

class SubsonicApi(
    private val client: HttpClient,
    preferencesStorage: ClientPreferencesStorage? = null,
    private val playlistArtwork: PlaylistArtworkStorage? = null,
) : ServerApi {
    private val libraryState = ServerLibraryState(preferencesStorage)

    override suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        require(username.isNotBlank()) { "Subsonic username is required" }
        val base = normalizeServerAddress(server)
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
        return session.copy(audioTranscodeOffset = supportsAudioOffset(session))
    }

    override suspend fun updatePassword(session: Session, current: String, replacement: String) {
        musicRequire(
            session.server.startsWith("https://", ignoreCase = true),
            MusicErrorKind.InvalidServerScheme,
        )
        // Validate the supplied current password independently of the saved session.
        val verified = login(session.server, session.user.name, current, session.deviceId)
        val password =
            "enc:" +
                replacement.encodeToByteArray().joinToString("") {
                    (it.toInt() and 0xff).toString(16).padStart(2, '0')
                }
        request(
            verified,
            "changePassword",
            mapOf("username" to session.user.name, "password" to password),
        )
    }

    internal suspend fun supportsAudioOffset(session: Session): Boolean =
        try {
            request(session, "getOpenSubsonicExtensions").openSubsonicExtensions.any {
                it.name == "transcodeOffset" && 1 in it.versions
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

    suspend fun serverType(session: Session): String =
        request(session, "ping").type.ifBlank { "Subsonic" }

    suspend fun musicFolders(session: Session): List<SubsonicMusicFolder> =
        request(session, "getMusicFolders").musicFolders?.musicFolder.orEmpty()

    override suspend fun artists(session: Session): List<Item> =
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

    override suspend fun items(
        session: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> {
        val requested = type.split(',')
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

    private suspend fun findItem(session: Session, id: String): Item? {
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

    override suspend fun addToPlaylist(session: Session, id: String, ids: List<String>) {
        request(
            session,
            "updatePlaylist",
            mapOf("playlistId" to id),
            ids.map { "songIdToAdd" to it },
        )
    }

    override suspend fun createPlaylist(session: Session, name: String, ids: List<String>): String =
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

    override suspend fun favorite(session: Session, item: Item, value: Boolean) {
        val key =
            when (item.type) {
                "MusicAlbum" -> "albumId"
                "MusicArtist" -> "artistId"
                else -> "id"
            }
        request(session, if (value) "star" else "unstar", mapOf(key to item.id))
    }

    override suspend fun lyrics(session: Session, id: String): LyricDocument {
        val tracks =
            try {
                request(session, "getLyricsBySongId", mapOf("id" to id, "enhanced" to "true"))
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

    override suspend fun genres(session: Session): List<Item> =
        request(session, "getGenres")
            .genres
            ?.genre
            .orEmpty()
            .filter { it.value.isNotBlank() }
            .map { Item(id = it.value, name = it.value, type = "MusicGenre") }

    internal suspend fun songsByGenre(session: Session, genre: String, limit: Int): List<Item> =
        request(
                session,
                "getSongsByGenre",
                mapOf("genre" to genre, "count" to limit.coerceIn(1, 500).toString()),
            )
            .songsByGenre
            ?.song
            .orEmpty()
            .map(SubsonicSong::toItem)

    internal suspend fun similar(session: Session, seed: String): List<Item> {
        val track = song(session, seed)
        val related =
            track.artistItems
                .firstOrNull()
                ?.id
                ?.let { artistId ->
                    request(session, "getSimilarSongs2", mapOf("id" to artistId, "count" to "30"))
                        .similarSongs2
                        ?.song
                        .orEmpty()
                        .map(SubsonicSong::toItem)
                }
                .orEmpty()
        return related
            .ifEmpty { track.genres.firstOrNull()?.let { songsByGenre(session, it, 30) }.orEmpty() }
            .filterNot { it.id == seed }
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

    fun streamUrl(
        session: Session,
        id: String,
        maxBitRate: Int? = null,
        positionMs: Long = 0,
    ): String =
        authenticatedUrl(
            session,
            "stream",
            buildMap {
                put("id", id)
                if (maxBitRate != null) put("maxBitRate", maxBitRate.toString())
                else put("format", "raw")
                if (positionMs >= 1_000) put("timeOffset", (positionMs / 1_000).toString())
            },
        )

    fun artworkUrl(session: Session, item: Item, size: Int? = null): String? =
        item.imageTags["SubsonicCoverArtId"]?.let { coverArtUrl(session, it, size) }

    override fun avatar(session: Session, tag: String?): String =
        authenticatedUrl(session, "getAvatar", mapOf("username" to session.user.name))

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

    override suspend fun serverName(session: Session): String = serverType(session)

    override suspend fun profile(session: Session) = UserProfile()

    override suspend fun changeServerAddress(session: Session, address: String): Session {
        val candidate = normalizeServerAddress(address)
        if (candidate != session.server) {
            musicRequire(
                ServerProtocolProbe(client).detect(candidate) == ServerProtocol.Subsonic,
                MusicErrorKind.InvalidServer,
            )
        }
        val replacement = session.copy(server = candidate)
        val name = serverName(replacement)
        musicRequire(
            session.serverName.isBlank() || session.serverName == name,
            MusicErrorKind.InvalidServer,
        )
        return replacement.copy(
            serverName = name,
            audioTranscodeOffset = supportsAudioOffset(replacement),
        )
    }

    override suspend fun credits(session: Session, id: String): CreditDocument? = null

    override suspend fun query(
        session: Session,
        type: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ): List<Item> {
        extra["Ids"]?.let { ids ->
            return byIds(session, ids.split(','))
        }
        if (type == "MusicAlbum" && sort == "DateCreated" && extra.isEmpty())
            return albums(session, "newest", limit.coerceIn(1, 500))
        if (type == "Audio" && sort == "DatePlayed" && extra.isEmpty())
            return libraryState.recent(session).let {
                (if (descending) it else it.asReversed()).take(limit)
            }
        if (type == "Audio")
            extra["GenreIds"]?.let { genre ->
                if (limit <= 0) return emptyList()
                return songsByGenre(session, genre, limit)
            }
        val artist = extra["ArtistIds"]
        val items =
            when {
                artist != null && type == "Audio" -> artistTracks(session, artist)
                artist != null && type == "MusicAlbum" -> artist(session, artist).second
                else ->
                    items(
                        session,
                        type,
                        extra["ParentId"],
                        extra["SearchTerm"],
                        extra["Filters"] == "IsFavorite",
                    )
            }
        val sorted =
            when (sort) {
                "DateCreated" -> items.sortedBy { it.created }
                "ProductionYear",
                "PremiereDate" -> items.sortedBy { it.year }
                "PlayCount" -> items.sortedBy { it.userData.playCount }
                else -> items.sortedBy { it.name.lowercase() }
            }
        return (if (descending) sorted.asReversed() else sorted).take(limit)
    }

    override suspend fun recommendations(session: Session): List<Item> {
        val dismissed = libraryState.dismissed(session)
        return albums(session, "random", 48).filterNot { it.id in dismissed }.take(16)
    }

    override suspend fun mix(session: Session, seed: String) = similar(session, seed)

    override suspend fun byIds(session: Session, ids: List<String>) =
        ids.distinct().mapNotNull { findItem(session, it) }

    override suspend fun item(session: Session, id: String): Item =
        requireNotNull(findItem(session, id))

    override fun image(session: Session, item: Item, width: Int): String {
        val local = if (item.type == "Playlist") playlistArtwork?.url(session, item.id) else null
        return local ?: artworkUrl(session, item, size = width).orEmpty()
    }

    override suspend fun search(session: Session, term: String, favorites: Boolean) =
        search(session, term).filter { !favorites || it.userData.favorite }

    override suspend fun playlistTracks(session: Session, id: String): List<Item> =
        playlist(session, id).entry.map(SubsonicSong::toItem)

    override suspend fun playlistInfo(session: Session, id: String): PlaylistInfo =
        playlist(session, id).let {
            PlaylistInfo(canEdit = it.owner == session.user.name, public = it.public)
        }

    override suspend fun setPlaylistCover(session: Session, id: String, jpeg: ByteArray) =
        requireNotNull(playlistArtwork).save(session, id, jpeg)

    override suspend fun renamePlaylist(session: Session, item: Item, name: String) =
        renamePlaylist(session, item.id, name)

    override suspend fun deleteItem(session: Session, id: String) {
        musicRequire(findItem(session, id)?.type == "Playlist", MusicErrorKind.DeleteForbidden)
        deletePlaylist(session, id)
        playlistArtwork?.remove(session, id)
    }

    override suspend fun preferences(session: Session) = libraryState.preferences(session)

    override suspend fun savePreferences(
        session: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    ) = libraryState.save(session, key, values)

    override suspend fun suggestLess(session: Session, id: String) =
        libraryState.dismiss(session, id)

    override suspend fun report(
        session: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
        queue: List<PlaybackQueueEntry>,
        playingEntryId: String?,
        volume: Int?,
    ) {
        if (event.isEmpty()) scrobble(session, item.id, submission = false)
        if (event == "/Stopped" && position >= 30_000) {
            scrobble(session, item.id, submission = true)
            libraryState.recordPlay(
                session,
                item.copy(
                    userData =
                        item.userData.copy(lastPlayed = kotlin.time.Clock.System.now().toString())
                ),
            )
        }
    }

    override suspend fun stream(session: Session, id: String, quality: AudioQuality) =
        streamUrl(session, id, quality.bitrate?.div(1_000))

    override fun timeSeekUrl(
        session: Session,
        id: String,
        quality: AudioQuality,
    ): ((Long) -> String)? {
        val bitrate = quality.bitrate?.div(1_000) ?: return null
        if (!session.audioTranscodeOffset) return null
        return { position -> streamUrl(session, id, bitrate, position) }
    }

    override suspend fun load(url: String) = readMusicArtwork(url, client)

    override suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> {
        val status = jukebox(session, "get") ?: return emptyList()
        return listOf(
            RemotePlaybackDevice(
                id = jukeboxId,
                deviceId = jukeboxId,
                name = session.serverName.ifBlank { "Jukebox" },
                client = "Jukebox",
                controllable = true,
                mediaTypes = listOf("Audio"),
                item = status.entry.getOrNull(status.currentIndex)?.toItem(),
                playback =
                    RemotePlaybackPosition(
                        ticks =
                            status.position.coerceIn(0, Long.MAX_VALUE / 10_000_000) * 10_000_000,
                        paused = !status.playing,
                        canSeek = true,
                        volume = status.gain?.let { (it * 100).toInt().coerceIn(0, 100) },
                    ),
                queue =
                    status.entry.mapIndexed { index, song ->
                        PlaybackQueueEntry(song.id, index.toString())
                    },
                playingEntryId = status.currentIndex.takeIf { it >= 0 }?.toString(),
                commands = listOf("SetVolume"),
            )
        )
    }

    override suspend fun playOnDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Play,
    ) {
        require(deviceId == jukeboxId)
        if (command.ids.isEmpty()) return
        when (command.mode) {
            RemoteQueueMode.PlayNow -> {
                require(command.index in command.ids.indices)
                jukebox(session, "set", ids = command.ids)
                skip(session, command.index, command.positionMs)
                jukebox(session, "start")
            }
            RemoteQueueMode.PlayLast -> jukebox(session, "add", ids = command.ids)
            RemoteQueueMode.PlayNext -> {
                val state = requireNotNull(jukebox(session, "get"))
                val ids = state.entry.map { it.id }.toMutableList()
                ids.addAll((state.currentIndex + 1).coerceIn(0, ids.size), command.ids)
                jukebox(session, "set", ids = ids)
            }
        }
    }

    override suspend fun controlDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Transport,
    ) {
        require(deviceId == jukeboxId)
        when (command.action) {
            RemoteTransport.Pause,
            RemoteTransport.Stop -> jukebox(session, "stop")
            RemoteTransport.Unpause -> jukebox(session, "start")
            else -> {
                val state = requireNotNull(jukebox(session, "get"))
                when (command.action) {
                    RemoteTransport.PlayPause ->
                        jukebox(session, if (state.playing) "stop" else "start")
                    RemoteTransport.NextTrack ->
                        if (state.currentIndex + 1 in state.entry.indices)
                            skip(session, state.currentIndex + 1)
                    RemoteTransport.PreviousTrack ->
                        if (state.currentIndex - 1 in state.entry.indices)
                            skip(session, state.currentIndex - 1)
                    RemoteTransport.Seek ->
                        if (state.currentIndex in state.entry.indices)
                            skip(session, state.currentIndex, command.positionMs ?: 0)
                    else -> Unit
                }
            }
        }
    }

    override suspend fun setVolume(session: Session, deviceId: String, percent: Int) {
        require(deviceId == jukeboxId)
        jukebox(
            session,
            "setGain",
            mapOf("gain" to (percent.coerceIn(0, 100) / 100.0).toString()),
        )
    }

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) {
        require(deviceId == jukeboxId)
        val index = entryId.toInt()
        require(index >= 0)
        skip(session, index)
    }

    override suspend fun selectOutput(session: Session, deviceId: String) {
        require(deviceId == jukeboxId)
    }

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) {
        error("Subsonic Jukebox does not support Bell handoff")
    }

    private suspend fun skip(session: Session, index: Int, positionMs: Long = 0) {
        jukebox(
            session,
            "skip",
            mapOf(
                "index" to index.toString(),
                "offset" to (positionMs.coerceAtLeast(0) / 1_000).toString(),
            ),
        )
    }

    private companion object {
        const val jukeboxId = "subsonic-jukebox"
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
