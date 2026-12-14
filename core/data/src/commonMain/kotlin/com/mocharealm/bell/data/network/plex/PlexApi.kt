// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.plex

import com.mocharealm.bell.data.network.ServerApi
import com.mocharealm.bell.data.network.ServerProtocolProbe
import com.mocharealm.bell.data.network.normalizeServerAddress
import com.mocharealm.bell.data.network.readMusicArtwork
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.storage.ClientPreferencesStorage
import com.mocharealm.bell.data.storage.ServerLibraryState
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicException
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.Session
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
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

private const val PLEX_ACCOUNT_API = "https://plex.tv/api/v2"
private const val PLEX_RESOURCES_API = "https://clients.plex.tv/api/v2/resources"

class PlexApi(
    private val client: HttpClient,
    private val clientIdentifier: String? = null,
    private val productName: String = "Bell",
    private val productVersion: String = "0.2.0",
    private val platformName: String = "Android",
    private val deviceName: () -> String = { "Bell" },
    preferencesStorage: ClientPreferencesStorage? = null,
) : ServerApi {
    private val libraryState = ServerLibraryState(preferencesStorage)

    private fun library(session: Session) = PlexLibrary(this, session)

    init {
        require(clientIdentifier == null || clientIdentifier.isNotBlank()) {
            "Plex client identifier must be stable and non-empty"
        }
    }

    suspend fun createPin(): PlexPin =
        client
            .post("$PLEX_ACCOUNT_API/pins") {
                parameter("strong", "true")
                header(HttpHeaders.Accept, "application/json")
                plexHeaders()
            }
            .body()

    fun authenticationUrl(pin: PlexPin, forwardUrl: String? = null): String {
        val query = buildList {
            add("clientID=${requireNotNull(clientIdentifier).encodeURLParameter()}")
            add("code=${pin.code.encodeURLParameter()}")
            add("context%5Bdevice%5D%5Bproduct%5D=${productName.encodeURLParameter()}")
            forwardUrl?.let { add("forwardUrl=${it.encodeURLParameter()}") }
        }
            .joinToString("&")
        return "https://app.plex.tv/auth#?$query"
    }

    suspend fun pollPin(pinId: Long): PlexPin =
        client
            .get("$PLEX_ACCOUNT_API/pins/$pinId") {
                header(HttpHeaders.Accept, "application/json")
                plexHeaders()
            }
            .body()

    suspend fun account(userToken: String): PlexAccount =
        client
            .get("$PLEX_ACCOUNT_API/user") {
                header(HttpHeaders.Accept, "application/json")
                plexHeaders()
                header("X-Plex-Token", userToken)
            }
            .body()

    suspend fun servers(userToken: String): List<PlexServerResource> =
        client
            .get(PLEX_RESOURCES_API) {
                parameter("includeHttps", "1")
                parameter("includeRelay", "1")
                parameter("includeIPv6", "1")
                header(HttpHeaders.Accept, "application/json")
                plexHeaders()
                header("X-Plex-Token", userToken)
            }
            .body()

    suspend fun sessions(userToken: String, deviceId: String): List<Session> {
        val account = account(userToken)
        return servers(userToken).mapNotNull { it.toSession(account, deviceId) }
    }

    suspend fun sections(session: Session): List<PlexLibrarySection> =
        request(session, "/library/sections").body<PlexSectionsResponse>().mediaContainer.Directory

    suspend fun items(session: Session, sectionId: String, metadataType: Int? = null): List<Item> =
        request(
                session,
                "/library/sections/$sectionId/all",
                mapOf("type" to metadataType?.toString()).mapNotNull(),
            )
            .body<PlexItemsResponse>()
            .mediaContainer
            .let { it.Metadata.ifEmpty { it.Directory } }
            .map(PlexMetadata::toItem)

    suspend fun metadata(session: Session, ratingKey: String): PlexMetadata? =
        request(session, "/library/metadata/$ratingKey")
            .body<PlexItemsResponse>()
            .mediaContainer
            .Metadata
            .firstOrNull()

    suspend fun search(session: Session, query: String): List<Item> =
        request(session, "/hubs/search", mapOf("query" to query))
            .body<PlexSearchResponse>()
            .mediaContainer
            .Hub
            .flatMap { it.Metadata }
            .map(PlexMetadata::toItem)

    suspend fun streamUrl(session: Session, ratingKey: String): String {
        val metadata = metadata(session, ratingKey) ?: error("Plex item not found: $ratingKey")
        val part =
            metadata.Media.firstNotNullOfOrNull {
                it.Part.firstOrNull { part -> part.key.isNotBlank() }
            } ?: error("Plex item has no playable media part: $ratingKey")
        return authenticatedMediaUrl(session, part.key)
    }

    internal fun transcodeUrl(
        session: Session,
        id: String,
        bitrate: Int,
        positionMs: Long,
    ): String =
        URLBuilder(authenticatedMediaUrl(session, "/music/:/transcode/universal/start.mp3"))
            .apply {
                parameters["path"] = "/library/metadata/${id.encodeURLPathPart()}"
                parameters["protocol"] = "http"
                parameters["directPlay"] = "0"
                parameters["directStream"] = "0"
                parameters["musicBitrate"] = (bitrate / 1_000).toString()
                parameters["offset"] = (positionMs.coerceAtLeast(0) / 1000.0).toString()
                parameters["X-Plex-Client-Identifier"] = session.deviceId
                parameters["X-Plex-Client-Profile-Name"] = "Generic"
                parameters["X-Plex-Client-Profile-Extra"] =
                    "add-transcode-target(type=musicProfile&context=streaming&protocol=http&container=mp3&audioCodec=mp3)"
            }
            .buildString()

    internal suspend fun uploadPoster(session: Session, id: String, jpeg: ByteArray) {
        client.post(
            resolve(session.server, "/library/metadata/${id.encodeURLPathPart()}/posters")
        ) {
            requirePlexSession(session)
            plexHeaders(session.deviceId)
            header("X-Plex-Token", session.token)
            contentType(ContentType.Image.JPEG)
            setBody(jpeg)
        }
    }

    fun artworkUrl(session: Session, path: String): String = authenticatedMediaUrl(session, path)

    fun artworkUrl(session: Session, item: Item, backdrop: Boolean = false): String? =
        item.imageTags[if (backdrop) "PlexArt" else "PlexThumb"]?.let { artworkUrl(session, it) }

    internal suspend fun request(
        session: Session,
        path: String,
        parameters: Map<String, String> = emptyMap(),
        method: HttpMethod = HttpMethod.Get,
        headers: Map<String, String> = emptyMap(),
    ) =
        client.request(resolve(session.server, path)) {
            this.method = method
            headers.forEach { (key, value) -> header(key, value) }
            requirePlexSession(session)
            header(HttpHeaders.Accept, "application/json")
            plexHeaders(session.deviceId)
            header("X-Plex-Token", session.token)
            parameters.forEach { (key, value) -> parameter(key, value) }
        }

    private fun authenticatedMediaUrl(session: Session, path: String): String {
        requirePlexSession(session)
        return URLBuilder(resolve(session.server, path))
            .apply {
                parameters["X-Plex-Token"] = session.token
            }
            .buildString()
    }

    private fun resolve(server: String, path: String): String {
        require(path.startsWith('/') && !path.startsWith("//"))
        return server.trimEnd('/') + path
    }

    private fun requirePlexSession(session: Session) {
        require(session.protocol == com.mocharealm.bell.domain.model.ServerProtocol.Plex) {
            "Session is not a Plex session"
        }
    }

    private fun Map<String, String?>.mapNotNull(): Map<String, String> =
        mapNotNull { (key, value) ->
            value?.let { key to it }
        }
        .toMap()

    private fun io.ktor.client.request.HttpRequestBuilder.plexHeaders(
        id: String = requireNotNull(clientIdentifier)
    ) {
        header("X-Plex-Product", productName)
        header("X-Plex-Version", productVersion)
        header("X-Plex-Client-Identifier", id)
        header("X-Plex-Platform", platformName)
        header("X-Plex-Device", deviceName())
    }

    override suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session = throw MusicException(MusicError(MusicErrorKind.InvalidArgument))

    override suspend fun authorizePlex(
        server: String,
        deviceId: String,
        openBrowser: (String) -> Unit,
    ): Session {
        val base = normalizeServerAddress(server)
        val id = ServerProtocolProbe(client).plexId(base)
        musicRequire(!id.isNullOrBlank(), MusicErrorKind.InvalidServer)
        val api = PlexApi(client, deviceId, deviceName = deviceName)
        val pin = api.createPin()
        openBrowser(api.authenticationUrl(pin))
        val token =
            withTimeoutOrNull(180_000) {
                var approved: String? = null
                while (approved == null) {
                    delay(1_000)
                    approved = api.pollPin(pin.id).authToken?.takeIf(String::isNotBlank)
                }
                approved
            } ?: throw MusicException(MusicError(MusicErrorKind.Timeout))
        val authorized = api.sessions(token, deviceId).firstOrNull { it.serverId == id }
        musicRequire(authorized != null, MusicErrorKind.Unauthorized)
        val session =
            requireNotNull(authorized)
                .copy(
                    server = base,
                    storageServer = base,
                    addresses =
                        (listOf(base) + authorized.addresses).map { it.trimEnd('/') }.distinct(),
                )
        api.sections(session)
        return session
    }

    override suspend fun serverName(session: Session): String = library(session).name()

    override suspend fun profile(session: Session) = UserProfile()

    override fun avatar(session: Session, tag: String?): String = session.accountAvatar.orEmpty()

    override suspend fun changeServerAddress(session: Session, address: String): Session {
        val candidate = normalizeServerAddress(address)
        val id = ServerProtocolProbe(client).plexId(candidate)
        musicRequire(id != null && id == session.serverId, MusicErrorKind.InvalidServer)
        val updated = session.copy(server = candidate)
        return updated.copy(serverName = serverName(updated))
    }

    override suspend fun credits(
        session: Session,
        id: String,
    ): CreditDocument? = null

    override suspend fun items(
        session: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ) = library(session).items(type, parent, search, favorites)

    override suspend fun query(
        session: Session,
        type: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ) = library(session).query(type, sort, descending, limit, extra)

    override suspend fun recommendations(session: Session): List<Item> {
        val dismissed = libraryState.dismissed(session)
        return items(session, "MusicAlbum").filterNot { it.id in dismissed }.shuffled().take(16)
    }

    override suspend fun genres(session: Session) = library(session).genres()

    override suspend fun mix(session: Session, seed: String) = library(session).mix(seed)

    override suspend fun byIds(session: Session, ids: List<String>) =
        ids.distinct().mapNotNull { library(session).item(it) }

    override suspend fun item(session: Session, id: String): Item =
        requireNotNull(library(session).item(id))

    override suspend fun artists(session: Session) = items(session, "MusicArtist")

    override fun image(session: Session, item: Item, width: Int): String =
        library(session).artwork(item).orEmpty()

    override fun image(session: Session, item: Item, type: ArtworkImageType, width: Int): String? =
        if (type == ArtworkImageType.Backdrop) library(session).artwork(item, true) else null

    override suspend fun search(session: Session, term: String, favorites: Boolean) =
        library(session).search(term, favorites)

    override suspend fun lyrics(session: Session, id: String) = library(session).lyrics(id)

    override suspend fun playlistTracks(session: Session, id: String) =
        library(session).playlistTracks(id)

    override suspend fun playlistInfo(session: Session, id: String) = PlaylistInfo(canEdit = true)

    override suspend fun addToPlaylist(session: Session, id: String, ids: List<String>) =
        library(session).addToPlaylist(id, ids)

    override suspend fun createPlaylist(session: Session, name: String, ids: List<String>) =
        library(session).createPlaylist(name, ids)

    override suspend fun setPlaylistCover(session: Session, id: String, jpeg: ByteArray) =
        library(session).setPlaylistCover(id, jpeg)

    override suspend fun renamePlaylist(session: Session, item: Item, name: String) =
        library(session).renamePlaylist(item.id, name)

    override suspend fun deleteItem(session: Session, id: String) {
        musicRequire(library(session).item(id)?.type == "Playlist", MusicErrorKind.DeleteForbidden)
        library(session).deletePlaylist(id)
    }

    override suspend fun preferences(session: Session) = libraryState.preferences(session)

    override suspend fun savePreferences(
        session: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    ) = libraryState.save(session, key, values)

    override suspend fun suggestLess(session: Session, id: String) =
        libraryState.dismiss(session, id)

    override suspend fun favorite(session: Session, item: Item, value: Boolean) =
        library(session).favorite(item.id, value)

    override suspend fun report(
        session: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
        queue: List<PlaybackQueueEntry>,
        playingEntryId: String?,
        volume: Int?,
    ) = library(session).report(event, item, position, paused)

    override suspend fun stream(session: Session, id: String, quality: AudioQuality): String {
        val bitrate = quality.bitrate
        return if (bitrate == null) library(session).stream(id)
        else transcodeUrl(session, id, bitrate, 0)
    }

    override fun timeSeekUrl(
        session: Session,
        id: String,
        quality: AudioQuality,
    ): ((Long) -> String)? {
        val bitrate = quality.bitrate ?: return null
        return { position -> transcodeUrl(session, id, bitrate, position) }
    }

    override suspend fun load(url: String) = readMusicArtwork(url, client)

    private val commandId = MutableStateFlow(0L)

    override suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> {
        val clients = container(session, "/clients").objects("Server")
        val observed = sessions(session)
        return clients.mapNotNull { client ->
            val id =
                client.text("machineIdentifier")?.takeIf(String::isNotBlank)
                    ?: return@mapNotNull null
            if (
                id == session.deviceId ||
                    client.text("protocolCapabilities")?.split(',')?.none {
                        it.trim() == "playback"
                    } != false
            )
                return@mapNotNull null
            val active = observed.firstOrNull {
                it.text("type") == "track" &&
                    (it["Player"] as? JsonObject)?.text("machineIdentifier") == id
            }
            val player = active?.get("Player") as? JsonObject
            val queueId = active?.text("playQueueID")
            val queue = if (queueId == null) emptyList() else queue(session, queueId)
            RemotePlaybackDevice(
                id = id,
                deviceId = id,
                name = client.text("name").orEmpty(),
                client = client.text("product").orEmpty(),
                controllable = true,
                mediaTypes = listOf("Audio"),
                item = active?.let { wireItem(it) },
                playback =
                    active?.let {
                        RemotePlaybackPosition(
                            ticks = (it["viewOffset"] as? JsonPrimitive)?.longOrNull?.times(10_000),
                            paused = player?.text("state") == "paused",
                            canSeek = true,
                            volume = player?.text("volume")?.toIntOrNull(),
                        )
                    },
                queue = queue,
                playingEntryId = active?.text("playQueueItemID"),
                commands = listOf("SetVolume"),
            )
        }
    }

    override suspend fun playOnDevice(
        session: Session,
        device: String,
        request: RemotePlaybackCommand.Play,
    ) {
        if (request.ids.isEmpty()) return
        val uri = library(session).mediaUri(request.ids)
        if (request.mode != RemoteQueueMode.PlayNow) {
            val queueId =
                sessions(session)
                    .firstOrNull {
                        (it["Player"] as? JsonObject)?.text("machineIdentifier") == device &&
                            it.text("type") == "track"
                    }
                    ?.text("playQueueID")
            requireNotNull(queueId)
            this.request(
                session,
                "/playQueues/${queueId.encodeURLPathPart()}",
                mapOf(
                    "uri" to uri,
                    "next" to if (request.mode == RemoteQueueMode.PlayNext) "1" else "0",
                ),
                HttpMethod.Put,
            )
            return
        }
        val chosen = request.ids.getOrNull(request.index) ?: return
        val key = "/library/metadata/${chosen.encodeURLPathPart()}"
        val credential =
            this.request(
                    session,
                    "/security/token",
                    mapOf("type" to "delegation", "scope" to "all"),
                    HttpMethod.Post,
                )
                .body<JsonObject>()["MediaContainer"]
                as? JsonObject
        val token = requireNotNull(credential?.text("token"))
        val queue =
            this.request(
                    session,
                    "/playQueues",
                    mapOf(
                        "type" to "audio",
                        "uri" to uri,
                        "key" to key,
                    ),
                    HttpMethod.Post,
                )
                .body<JsonObject>()["MediaContainer"]
                as? JsonObject
        val queueId = requireNotNull(queue?.text("playQueueID"))
        val address = Url(session.server)
        command(
            session,
            device,
            "playMedia",
            mapOf(
                "key" to key,
                "offset" to request.positionMs.coerceAtLeast(0).toString(),
                "machineIdentifier" to session.serverId,
                "address" to address.host,
                "port" to address.port.toString(),
                "protocol" to address.protocol.name,
                "containerKey" to "/playQueues/$queueId",
                "token" to token,
            ),
        )
    }

    override suspend fun controlDevice(
        session: Session,
        device: String,
        request: RemotePlaybackCommand.Transport,
    ) {
        val action =
            when (request.action) {
                RemoteTransport.Pause -> "pause"
                RemoteTransport.Unpause -> "play"
                RemoteTransport.PlayPause -> {
                    val current = playbackDevices(session).firstOrNull { it.id == device }
                    if (current?.playback?.paused == true) "play" else "pause"
                }
                RemoteTransport.Stop -> "stop"
                RemoteTransport.NextTrack -> "skipNext"
                RemoteTransport.PreviousTrack -> "skipPrevious"
                RemoteTransport.Seek -> "seekTo"
            }
        val params =
            if (request.action == RemoteTransport.Seek)
                mapOf("offset" to (request.positionMs ?: 0).coerceAtLeast(0).toString())
            else emptyMap()
        command(session, device, action, params)
    }

    override suspend fun setVolume(session: Session, device: String, percent: Int) {
        command(
            session,
            device,
            "setParameters",
            mapOf("volume" to percent.coerceIn(0, 100).toString()),
        )
    }

    override suspend fun selectOutput(session: Session, deviceId: String) = Unit

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) {
        error("Plex Companion does not support Bell handoff")
    }

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) {
        val queue = playbackDevices(session).firstOrNull { it.id == deviceId }?.queue.orEmpty()
        val track = requireNotNull(queue.firstOrNull { it.entryId == entryId })
        command(
            session,
            deviceId,
            "skipTo",
            mapOf("key" to "/library/metadata/${track.id.encodeURLPathPart()}"),
        )
    }

    private suspend fun sessions(session: Session): List<JsonObject> =
        try {
            container(session, "/status/sessions").objects("Metadata").filter {
                val user = it["User"] as? JsonObject
                user?.text("id") == session.user.id
            }
        } catch (error: ClientRequestException) {
            if (
                error.response.status !in
                    listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)
            )
                throw error
            emptyList()
        }

    private suspend fun command(
        session: Session,
        device: String,
        action: String,
        params: Map<String, String>,
    ) {
        this.request(
            session,
            "/player/playback/$action",
            params +
                mapOf(
                    "type" to "music",
                    "commandID" to commandId.updateAndGet { it + 1 }.toString(),
                ),
            headers = mapOf("X-Plex-Target-Client-Identifier" to device),
        )
    }

    private suspend fun queue(session: Session, id: String): List<PlaybackQueueEntry> =
        try {
            container(session, "/playQueues/${id.encodeURLPathPart()}")
                .objects("Metadata")
                .mapNotNull {
                    val ratingKey = it.text("ratingKey") ?: return@mapNotNull null
                    PlaybackQueueEntry(ratingKey, it.text("playQueueItemID"))
                }
        } catch (error: ClientRequestException) {
            if (error.response.status != HttpStatusCode.NotFound) throw error
            emptyList()
        }

    private suspend fun container(session: Session, path: String): JsonObject =
        request(session, path).body<JsonObject>()["MediaContainer"] as? JsonObject
            ?: JsonObject(emptyMap())

    private fun wireItem(value: JsonObject) =
        com.mocharealm.bell.data.network.wireJson
            .decodeFromJsonElement(PlexMetadata.serializer(), value)
            .toItem()

    private fun JsonObject.objects(key: String) =
        (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
}

@kotlinx.serialization.Serializable
data class PlexSearchResponse(
    @kotlinx.serialization.SerialName("MediaContainer")
    val mediaContainer: PlexSearchContainer = PlexSearchContainer()
)

@kotlinx.serialization.Serializable
data class PlexSearchContainer(val Hub: List<PlexSearchHub> = emptyList())

@kotlinx.serialization.Serializable
data class PlexSearchHub(val Metadata: List<PlexMetadata> = emptyList())
