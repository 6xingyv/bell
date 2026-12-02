// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.network.ProtocolRemotePlaybackRepository
import com.mocharealm.bell.data.network.ServerProtocolProbe
import com.mocharealm.bell.data.network.plex.PlexApi
import com.mocharealm.bell.data.network.plex.PlexLibrary
import com.mocharealm.bell.data.network.plex.PlexRemotePlaybackRepository
import com.mocharealm.bell.data.network.readMusicArtwork
import com.mocharealm.bell.data.network.subsonic.SubsonicApi
import com.mocharealm.bell.data.network.subsonic.SubsonicRemotePlaybackRepository
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Authentication
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Items
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicException
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.SearchHints
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayCommandEvent
import com.mocharealm.bell.domain.model.SyncPlayEvent
import com.mocharealm.bell.domain.model.SyncPlayGroupEvent
import com.mocharealm.bell.domain.model.SyncPlayQueue
import com.mocharealm.bell.domain.model.SyncPlayQueueReason
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayResponse
import com.mocharealm.bell.domain.model.SyncPlayServerTime
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LyricsRepository
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.UserDataRepository
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

open class MediaBrowserApi(
    val client: HttpClient,
    private val deviceName: () -> String = { "Bell" },
    private val supportsVolumeControl: Boolean = false,
    private val dialect: MediaBrowserDialect = AutoMediaBrowserDialect,
) :
    AccountRepository,
    CatalogRepository,
    SearchRepository,
    LyricsRepository,
    PlaylistRepository,
    LibraryPreferencesRepository,
    UserDataRepository,
    PlaybackRepository,
    OfflineMediaSource,
    SyncPlayRepository {
    private val subsonic = SubsonicApi(client)
    internal val remotePlayback =
        ProtocolRemotePlaybackRepository(
            mediaBrowser =
                MediaBrowserRemotePlaybackRepository(client) { request, session ->
                    request.authenticate(session)
                },
            plex =
                com.mocharealm.bell.data.network.plex.PlexRemotePlaybackRepository { session ->
                    PlexApi(client, session.deviceId, deviceName = deviceName())
                },
            subsonic = SubsonicRemotePlaybackRepository(subsonic),
        )

    private val Session.isSubsonic
        get() = protocol == ServerProtocol.Subsonic

    private val Session.isPlex
        get() = protocol == ServerProtocol.Plex

    private val Session.isMediaBrowser
        get() = !isPlex && !isSubsonic

    private fun plex(session: Session) = PlexLibrary(PlexApi(client, session.deviceId), session)

    override suspend fun authorizePlex(
        server: String,
        deviceId: String,
        openBrowser: (String) -> Unit,
    ): Session {
        val base = normalizeServer(server)
        val id = ServerProtocolProbe(client).plexId(base)
        musicRequire(!id.isNullOrBlank(), MusicErrorKind.InvalidServer)
        val api = PlexApi(client, deviceId, deviceName = deviceName())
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

    override suspend fun resolveStream(s: Session, id: String, quality: AudioQuality): String =
        if (s.isPlex) plex(s).stream(id) else stream(s, id, quality)

    override suspend fun credits(
        s: Session,
        id: String,
    ): com.mocharealm.bell.domain.model.CreditDocument? =
        if (!s.isMediaBrowser) null
        else
            try {
                val response = client.get("${s.server}/AppleMusic/Credits/$id") { authenticate(s) }
                if (response.status == HttpStatusCode.NoContent) null else response.body()
            } catch (e: ClientRequestException) {
                if (e.response.status == HttpStatusCode.NotFound) null else throw e
            }

    override suspend fun users(s: Session): List<com.mocharealm.bell.domain.model.User> =
        if (supports(s, MediaBrowserFeature.SyncPlay))
            client.get("${s.server}/Users") { authenticate(s) }.body()
        else emptyList()

    override suspend fun groups(s: Session): List<com.mocharealm.bell.domain.model.ListeningGroup> =
        if (supports(s, MediaBrowserFeature.SyncPlay))
            client.get("${s.server}/SyncPlay/List") { authenticate(s) }.body()
        else emptyList()

    override suspend fun serverTime(s: Session): SyncPlayServerTime? {
        if (!supports(s, MediaBrowserFeature.SyncPlay)) return null
        val response: JsonObject = client.get("${s.server}/GetUtcTime") { authenticate(s) }.body()
        fun epoch(name: String) =
            response[name]?.jsonPrimitive?.contentOrNull?.let { value ->
                runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrNull()
            }
        val received = epoch("RequestReceptionTime") ?: return null
        val sent = epoch("ResponseTransmissionTime") ?: return null
        return SyncPlayServerTime(received, sent)
    }

    override suspend fun serverName(s: Session): String =
        if (s.isPlex) plex(s).name()
        else if (s.isSubsonic) subsonic.serverType(s)
        else
            client
                .get("${s.server}/System/Info/Public") { authenticate(s) }
                .body<JsonObject>()["ServerName"]
                ?.jsonPrimitive
                ?.contentOrNull
                .orEmpty()

    override suspend fun request(s: Session, request: SyncPlayRequest): SyncPlayResponse {
        if (!supports(s, MediaBrowserFeature.SyncPlay)) return SyncPlayResponse()
        val response =
            client.post("${s.server}/SyncPlay/${request.action.wireName()}") {
                authenticate(s)
                contentType(ContentType.Application.Json)
                setBody(request.toWireBody())
            }
        if (response.status == HttpStatusCode.NoContent) return SyncPlayResponse()
        val body: JsonObject = response.body()
        val group =
            body
                .takeIf { "GroupId" in it }
                ?.let {
                    wireJson.decodeFromJsonElement<com.mocharealm.bell.domain.model.ListeningGroup>(
                        it
                    )
                }
        return SyncPlayResponse(group)
    }

    override fun events(s: Session) = flow {
        if (!supports(s, MediaBrowserFeature.SyncPlay)) return@flow
        val url =
            URLBuilder(s.server)
                .apply {
                    protocol =
                        if (protocol == URLProtocol.HTTPS) URLProtocol.WSS else URLProtocol.WS
                    appendPathSegments("socket")
                    parameters.append("deviceId", s.deviceId)
                }
                .buildString()
        client.webSocket(urlString = url, request = { authenticate(s) }) {
            try {
                registerPlaybackCapabilities(s)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // SyncPlay and library events remain available if capability registration fails.
            }
            emit(SyncPlayEvent.Connected)
            for (frame in incoming) if (frame is Frame.Text) {
                val message = wireJson.parseToJsonElement(frame.readText()).jsonObject
                when (message["MessageType"]?.jsonPrimitive?.contentOrNull) {
                    "ForceKeepAlive" -> send(Frame.Text("{\"MessageType\":\"KeepAlive\"}"))
                    "LibraryChanged" -> emit(SyncPlayEvent.LibraryChanged)
                    "UserDataChanged" -> emit(SyncPlayEvent.UserDataChanged)
                    "SyncPlayGroupUpdate" -> decodeGroupEvent(message)?.let { emit(it) }
                    "SyncPlayCommand" -> decodeCommandEvent(message)?.let { emit(it) }
                    "Play",
                    "Playstate",
                    "PlayState",
                    "GeneralCommand" ->
                        decodeRemotePlayback(message)?.let {
                            emit(SyncPlayEvent.RemotePlayback(it))
                        }
                }
            }
        }
    }

    private suspend fun registerPlaybackCapabilities(session: Session) {
        client.post("${session.server}/Sessions/Capabilities/Full") {
            authenticate(session)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put(
                        "PlayableMediaTypes",
                        kotlinx.serialization.json.JsonArray(
                            listOf(kotlinx.serialization.json.JsonPrimitive("Audio"))
                        ),
                    )
                    put("SupportsMediaControl", true)
                    put(
                        "SupportedCommands",
                        kotlinx.serialization.json.JsonArray(
                            buildList {
                                add(kotlinx.serialization.json.JsonPrimitive("PlayMediaSource"))
                                if (supportsVolumeControl)
                                    add(kotlinx.serialization.json.JsonPrimitive("SetVolume"))
                            }
                        ),
                    )
                }
            )
        }
    }

    private fun JsonObject.epochMillis(name: String): Long? =
        this[name]?.jsonPrimitive?.contentOrNull?.let { value ->
            runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrNull()
        }

    internal fun decodeGroupEvent(message: JsonObject): SyncPlayEvent.GroupChanged? {
        // Jellyfin sends OutboundWebSocketMessage<GroupUpdate<T>>. GroupUpdate has its own Data.
        val update =
            (message["Data"] as? JsonObject)?.takeIf { it["Type"] is JsonPrimitive } ?: message
        val type = (update["Type"] as? JsonPrimitive)?.contentOrNull ?: return null
        val event =
            when (type) {
                "GroupJoined" -> {
                    val group = update["Data"] as? JsonObject ?: return null
                    SyncPlayGroupEvent.Joined(wireJson.decodeFromJsonElement(group))
                }
                "UserJoined",
                "UserLeft" -> SyncPlayGroupEvent.MembershipChanged
                "GroupLeft",
                "NotInGroup" -> SyncPlayGroupEvent.Left
                "GroupDoesNotExist" -> SyncPlayGroupEvent.GroupUnavailable
                "LibraryAccessDenied" -> SyncPlayGroupEvent.AccessDenied
                "PlayQueue" -> {
                    val data = update["Data"] as? JsonObject ?: return null
                    val playlist = data["Playlist"] as? JsonArray ?: return null
                    val entries = playlist.map {
                        wireJson.decodeFromJsonElement<
                            com.mocharealm.bell.domain.model.ListeningEntry
                        >(
                            it
                        )
                    }
                    val queue =
                        SyncPlayQueue(
                            groupId =
                                (update["GroupId"] as? JsonPrimitive)?.contentOrNull ?: return null,
                            lastUpdateEpochMs = data.epochMillis("LastUpdate"),
                            entries = entries,
                            playingIndex =
                                data["PlayingItemIndex"]?.jsonPrimitive?.int ?: return null,
                            positionMs =
                                (data["StartPositionTicks"]?.jsonPrimitive?.longOrNull ?: 0) /
                                    10_000,
                            isPlaying = data["IsPlaying"]?.jsonPrimitive?.booleanOrNull ?: false,
                            shuffleMode =
                                if (data["ShuffleMode"]?.jsonPrimitive?.contentOrNull == "Shuffle")
                                    SyncPlayShuffleMode.Shuffle
                                else SyncPlayShuffleMode.Sorted,
                            repeatMode =
                                when (data["RepeatMode"]?.jsonPrimitive?.contentOrNull) {
                                    "RepeatAll" -> SyncPlayRepeatMode.RepeatAll
                                    "RepeatOne" -> SyncPlayRepeatMode.RepeatOne
                                    else -> SyncPlayRepeatMode.RepeatNone
                                },
                            reason =
                                when (data["Reason"]?.jsonPrimitive?.contentOrNull) {
                                    "NewPlaylist" -> SyncPlayQueueReason.NewPlaylist
                                    "SetCurrentItem" -> SyncPlayQueueReason.SetCurrentItem
                                    else -> SyncPlayQueueReason.Other
                                },
                        )
                    SyncPlayGroupEvent.QueueChanged(queue)
                }
                else -> return null
            }
        return SyncPlayEvent.GroupChanged(event)
    }

    private fun decodeCommandEvent(message: JsonObject): SyncPlayEvent.CommandScheduled? {
        val data = message["Data"]?.jsonObject ?: return null
        val action =
            data["Command"]?.jsonPrimitive?.contentOrNull?.let(::syncPlayAction) ?: return null
        return SyncPlayEvent.CommandScheduled(
            SyncPlayCommandEvent(
                groupId = data["GroupId"]?.jsonPrimitive?.contentOrNull ?: return null,
                playlistItemId =
                    data["PlaylistItemId"]?.jsonPrimitive?.contentOrNull ?: return null,
                emittedAtEpochMs = data.epochMillis("EmittedAt"),
                whenEpochMs = data.epochMillis("When") ?: return null,
                action = action,
                positionMs = (data["PositionTicks"]?.jsonPrimitive?.longOrNull)?.div(10_000),
            )
        )
    }

    private fun syncPlayAction(value: String): SyncPlayAction? =
        when (value) {
            "Pause" -> SyncPlayAction.Pause
            "Unpause" -> SyncPlayAction.Unpause
            "Seek" -> SyncPlayAction.Seek
            "Stop" -> SyncPlayAction.Stop
            "NextItem" -> SyncPlayAction.NextItem
            "PreviousItem" -> SyncPlayAction.PreviousItem
            else -> null
        }

    private fun SyncPlayAction.wireName(): String =
        when (this) {
            SyncPlayAction.Ping -> "Ping"
            SyncPlayAction.New -> "New"
            SyncPlayAction.Join -> "Join"
            SyncPlayAction.Leave -> "Leave"
            SyncPlayAction.SetNewQueue -> "SetNewQueue"
            SyncPlayAction.SetPlaylistItem -> "SetPlaylistItem"
            SyncPlayAction.Pause -> "Pause"
            SyncPlayAction.Unpause -> "Unpause"
            SyncPlayAction.Seek -> "Seek"
            SyncPlayAction.Correct -> "Correct"
            SyncPlayAction.Stop -> "Stop"
            SyncPlayAction.NextItem -> "NextItem"
            SyncPlayAction.PreviousItem -> "PreviousItem"
            SyncPlayAction.Queue -> "Queue"
            SyncPlayAction.RemoveFromPlaylist -> "RemoveFromPlaylist"
            SyncPlayAction.MovePlaylistItem -> "MovePlaylistItem"
            SyncPlayAction.SetShuffleMode -> "SetShuffleMode"
            SyncPlayAction.SetRepeatMode -> "SetRepeatMode"
            SyncPlayAction.Ready -> "Ready"
            SyncPlayAction.Buffering -> "Buffering"
        }

    private fun SyncPlayRequest.toWireBody() = buildJsonObject {
        groupName?.let { put("GroupName", it) }
        groupId?.let { put("GroupId", it) }
        playlistItemId?.let { put("PlaylistItemId", it) }
        when (action) {
            SyncPlayAction.Ping -> put("Ping", pingMs ?: 0)
            SyncPlayAction.SetNewQueue -> {
                put("PlayingQueue", JsonArray(queueItemIds.map(::JsonPrimitive)))
                put("PlayingItemPosition", index ?: 0)
                put("StartPositionTicks", (positionMs ?: 0) * 10_000)
            }
            SyncPlayAction.Queue -> {
                put("ItemIds", JsonArray(itemIds.map(::JsonPrimitive)))
                put("Mode", if (queueNext) "QueueNext" else "Queue")
            }
            SyncPlayAction.RemoveFromPlaylist -> {
                if (playlistItemIds.isNotEmpty())
                    put("PlaylistItemIds", JsonArray(playlistItemIds.map(::JsonPrimitive)))
                put("ClearPlaylist", clearPlaylist)
                put("ClearPlayingItem", clearPlayingItem)
            }
            SyncPlayAction.SetShuffleMode ->
                put("Mode", if (shuffleMode == SyncPlayShuffleMode.Shuffle) "Shuffle" else "Sorted")
            SyncPlayAction.SetRepeatMode ->
                put("Mode", repeatMode?.name ?: SyncPlayRepeatMode.RepeatNone.name)
            SyncPlayAction.Seek,
            SyncPlayAction.Correct -> positionMs?.let { put("PositionTicks", it * 10_000) }
            SyncPlayAction.NextItem,
            SyncPlayAction.PreviousItem -> Unit
            SyncPlayAction.Ready,
            SyncPlayAction.Buffering -> {
                whenEpochMs?.let {
                    put("When", Instant.fromEpochMilliseconds(it).toString())
                }
                positionMs?.let { put("PositionTicks", it * 10_000) }
                isPlaying?.let { put("IsPlaying", it) }
            }
            SyncPlayAction.MovePlaylistItem -> index?.let { put("NewIndex", it) }
            SyncPlayAction.New,
            SyncPlayAction.Join,
            SyncPlayAction.Leave,
            SyncPlayAction.SetPlaylistItem,
            SyncPlayAction.Pause,
            SyncPlayAction.Unpause -> Unit
            SyncPlayAction.Stop -> Unit
        }
    }

    override suspend fun load(url: String) = readMusicArtwork(url, client)

    private fun auth(
        deviceId: String,
        token: String? = null,
        protocol: ServerProtocol = dialect.protocol,
        userId: String? = null,
    ): String =
        "${when (protocol) {
            ServerProtocol.Emby -> EmbyDialect.authorizationScheme
            ServerProtocol.Jellyfin -> JellyfinDialect.authorizationScheme
            else -> error("${protocol} requires its own network adapter")
        }}" +
            (userId?.let { " UserId=\"$it\"," } ?: "") +
            " Client=\"Bell\", Device=\"${deviceName().encodeURLParameter()}\", DeviceId=\"$deviceId\", Version=\"0.1.0\"" +
            (token?.let { ", Token=\"$it\"" } ?: "")

    fun normalizeServer(value: String): String {
        val url = Url(value.trim().let { if ("://" in it) it else "http://$it" })
        musicRequire(
            url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS,
            MusicErrorKind.InvalidServerScheme,
        )
        musicRequire(
            url.host.isNotBlank() &&
                url.user.isNullOrBlank() &&
                url.password.isNullOrBlank() &&
                url.parameters.isEmpty() &&
                url.fragment.isEmpty(),
            MusicErrorKind.InvalidServer,
        )
        return url.toString().trimEnd('/')
    }

    override suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
    ): Session {
        return login(server, username, password, deviceId, null)
    }

    override suspend fun detectServerProtocol(server: String): ServerProtocol? =
        ServerProtocolProbe(client).detect(normalizeServer(server))

    override suspend fun login(
        server: String,
        username: String,
        password: String,
        deviceId: String,
        protocol: ServerProtocol?,
    ): Session {
        val base = normalizeServer(server)
        val selected =
            protocol
                ?: if (dialect is AutoMediaBrowserDialect)
                    detectServerProtocol(base) ?: dialect.protocol
                else dialect.protocol
        if (selected == ServerProtocol.Subsonic) {
            return subsonic.login(base, username, password, deviceId)
        }
        musicRequire(selected != ServerProtocol.Plex, MusicErrorKind.InvalidArgument)
        val apiBase =
            if (selected == ServerProtocol.Emby) ServerProtocolProbe(client).embyBase(base) ?: base
            else base
        val result =
            client
                .post("$apiBase/Users/AuthenticateByName") {
                    header(
                        HttpHeaders.Authorization,
                        auth(deviceId, protocol = selected),
                    )
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("Username", username)
                            put("Pw", password)
                        }
                    )
                }
                .body<Authentication>()
        return Session(
            apiBase,
            result.token,
            result.user,
            deviceId,
            serverId = result.serverId,
            protocol = selected,
        )
    }

    override suspend fun authorizeQuickConnect(session: Session, code: String): Boolean {
        requireFeature(session, MediaBrowserFeature.QuickConnect)
        return client
            .post("${session.server}/QuickConnect/Authorize") {
                authenticate(session)
                parameter("code", code)
            }
            .body()
    }

    override suspend fun supportsQuickConnect(session: Session): Boolean {
        if (!supports(session, MediaBrowserFeature.QuickConnect)) return false
        return try {
            client
                .get("${session.server}/QuickConnect/Enabled") { authenticate(session) }
                .status
                .value in 200..299
        } catch (error: ResponseException) {
            when (error.response.status) {
                HttpStatusCode.NotFound,
                HttpStatusCode.MethodNotAllowed,
                HttpStatusCode.NotImplemented -> false
                else -> throw error
            }
        }
    }

    override suspend fun quickConnectEnabled(session: Session): Boolean {
        requireFeature(session, MediaBrowserFeature.QuickConnect)
        return client.get("${session.server}/QuickConnect/Enabled") { authenticate(session) }.body()
    }

    @Serializable
    private data class Devices(@SerialName("Items") val items: List<AccountDevice> = emptyList())

    override suspend fun listDevices(session: Session): List<AccountDevice> =
        client
            .get("${session.server}/Devices") {
                authenticate(session)
                parameter("userId", session.user.id)
            }
            .body<Devices>()
            .items

    override suspend fun removeDevice(session: Session, id: String) {
        require(id != session.deviceId)
        client.delete("${session.server}/Devices") {
            authenticate(session)
            parameter("id", id)
        }
    }

    override suspend fun updatePassword(session: Session, current: String, replacement: String) {
        client.post("${session.server}/Users/Password") {
            authenticate(session)
            parameter("userId", session.user.id)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("CurrentPw", current)
                    put("NewPw", replacement)
                }
            )
        }
    }

    override suspend fun updateAvatar(session: Session, jpeg: ByteArray) {
        client.post("${session.server}/Users/${session.user.id}/Images/Primary") {
            authenticate(session)
            contentType(ContentType.Image.JPEG)
            setBody(Base64.encode(jpeg))
        }
    }

    override suspend fun changeServerAddress(session: Session, address: String): Session {
        val entered = normalizeServer(address)
        val candidate =
            if (session.protocol == ServerProtocol.Emby && entered != session.server)
                ServerProtocolProbe(client).embyBase(entered) ?: entered
            else entered
        if (session.isPlex) {
            val id = ServerProtocolProbe(client).plexId(candidate)
            musicRequire(id != null && id == session.serverId, MusicErrorKind.InvalidServer)
            val updated = session.copy(server = candidate)
            return updated.copy(serverName = plex(updated).name())
        }
        if (session.isSubsonic) {
            // The standard protocol has no stable server ID for verifying alternate addresses.
            musicRequire(candidate == session.server, MusicErrorKind.InvalidServer)
            subsonic.validate(session)
            return session
        }
        suspend fun publicInfo(server: String): JsonObject =
            client.get("$server/System/Info/Public").body()
        val replacement = publicInfo(candidate)
        val replacementId = replacement["Id"]?.jsonPrimitive?.contentOrNull
        val originalId =
            session.serverId.takeIf(String::isNotBlank)
                ?: if (candidate == session.server) replacementId
                else publicInfo(session.server)["Id"]?.jsonPrimitive?.contentOrNull
        musicRequire(
            !originalId.isNullOrBlank() && originalId == replacementId,
            MusicErrorKind.InvalidServer,
        )
        val updated =
            session.copy(
                server = candidate,
                serverId = originalId.orEmpty(),
                serverName = replacement["ServerName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        profile(updated)
        return updated
    }

    private fun HttpRequestBuilder.authenticate(s: Session) {
        musicRequire(s.isMediaBrowser, MusicErrorKind.InvalidArgument)
        if (s.protocol == ServerProtocol.Emby) {
            header(
                HttpHeaders.Authorization,
                auth(s.deviceId, protocol = s.protocol, userId = s.user.id),
            )
            header("X-Emby-Token", s.token)
        } else header(HttpHeaders.Authorization, auth(s.deviceId, s.token, s.protocol, s.user.id))
    }

    private fun requireFeature(session: Session, feature: MediaBrowserFeature) {
        musicRequire(supports(session, feature), MusicErrorKind.InvalidArgument)
    }

    private fun supports(session: Session, feature: MediaBrowserFeature) =
        when (session.protocol) {
            ServerProtocol.Jellyfin -> JellyfinDialect.supports(feature)
            ServerProtocol.Emby -> EmbyDialect.supports(feature)
            ServerProtocol.Subsonic,
            ServerProtocol.Plex -> false
        }

    override suspend fun items(
        s: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> {
        if (s.isPlex) return plex(s).items(type, parent, search, favorites)
        if (s.isSubsonic) return subsonic.items(s, type, parent, search, favorites)
        val result = mutableListOf<Item>()
        do {
            val page =
                client
                    .get("${s.server}/Items") {
                        authenticate(s)
                        parameter("UserId", s.user.id)
                        parameter("IncludeItemTypes", type)
                        parameter("Recursive", true)
                        parameter(
                            "Fields",
                            "Genres,DateCreated,CanDelete,Overview,PrimaryImageAspectRatio,SortName" +
                                if (type == "Playlist" || type == "MusicAlbum")
                                    ",DateLastMediaAdded"
                                else "",
                        )
                        parameter(
                            "SortBy",
                            if (parent != null) "ParentIndexNumber,IndexNumber,SortName"
                            else "SortName",
                        )
                        parameter("SortOrder", "Ascending")
                        parameter("StartIndex", result.size)
                        parameter("Limit", 200)
                        parent?.let { parameter("ParentId", it) }
                        search?.takeIf { it.isNotBlank() }?.let { parameter("SearchTerm", it) }
                        if (favorites) parameter("Filters", "IsFavorite")
                    }
                    .body<Items>()
            result += page.items
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result
    }

    override suspend fun lyrics(s: Session, id: String): LyricDocument =
        if (s.isPlex) LyricDocument()
        else if (s.isSubsonic) subsonic.lyricsById(s, id)
        else
            try {
                client.get("${s.server}/Audio/$id/Lyrics") { authenticate(s) }.body()
            } catch (e: ClientRequestException) {
                if (e.response.status == HttpStatusCode.NotFound) LyricDocument() else throw e
            }

    override suspend fun lyricDocument(s: Session, id: String): JsonObject =
        if (!s.isMediaBrowser) wireJson.encodeToJsonElement(lyrics(s, id)).jsonObject
        else
            try {
                client.get("${s.server}/Audio/$id/Lyrics") { authenticate(s) }.body()
            } catch (e: ClientRequestException) {
                if (e.response.status == HttpStatusCode.NotFound) buildJsonObject {} else throw e
            }

    override suspend fun playlistTracks(s: Session, id: String): List<Item> =
        if (s.isPlex) plex(s).playlistTracks(id)
        else if (s.isSubsonic) subsonic.playlist(s, id).entry.map { it.toItem() }
        else
            client
                .get("${s.server}/Playlists/$id/Items") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter("Fields", "PrimaryImageAspectRatio")
                }
                .body<Items>()
                .items

    override suspend fun offlinePlaylistTracks(s: Session, id: String): List<Item> =
        playlistTracks(s, id)

    override suspend fun offlineItems(
        s: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ): List<Item> = items(s, type, parent, search, favorites)

    override suspend fun query(
        s: Session,
        type: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ): List<Item> =
        if (s.isPlex) plex(s).query(type, sort, descending, limit, extra)
        else if (s.isSubsonic) subsonicQuery(s, type, sort, descending, limit, extra)
        else
            client
                .get("${s.server}/Items") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter("Recursive", true)
                    parameter("IncludeItemTypes", type)
                    parameter("SortBy", sort)
                    parameter("SortOrder", if (descending) "Descending" else "Ascending")
                    parameter("Limit", limit)
                    parameter(
                        "Fields",
                        "Genres,DateCreated,CanDelete,Overview,PrimaryImageAspectRatio",
                    )
                    extra.forEach { (key, value) -> parameter(key, value) }
                }
                .body<Items>()
                .items

    private suspend fun subsonicQuery(
        session: Session,
        type: String,
        sort: String,
        descending: Boolean,
        limit: Int,
        extra: Map<String, String>,
    ): List<Item> {
        extra["Ids"]?.let { ids ->
            return ids.split(',').mapNotNull { subsonic.item(session, it) }
        }
        if (type == "MusicAlbum" && sort == "DateCreated" && extra.isEmpty())
            return subsonic.albums(session, "newest", limit.coerceIn(1, 500))
        if (type == "Audio" && sort == "DatePlayed" && extra.isEmpty()) return emptyList()
        val artist = extra["ArtistIds"]
        val items =
            when {
                artist != null && type == "Audio" -> subsonic.artistTracks(session, artist)
                artist != null && type == "MusicAlbum" -> subsonic.artist(session, artist).second
                else ->
                    subsonic.items(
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

    override suspend fun recommendations(s: Session): List<Item> =
        if (s.isPlex) plex(s).items("MusicAlbum").shuffled().take(16)
        else if (s.isSubsonic) subsonic.albums(s, "random", 16)
        else
            client
                .get("${s.server}/Items/Suggestions") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter("Type", "MusicAlbum")
                    parameter("Limit", 16)
                    parameter("Fields", "PrimaryImageAspectRatio")
                }
                .body<Items>()
                .items

    override suspend fun genres(s: Session): List<Item> {
        if (!s.isMediaBrowser) return emptyList()
        val result = mutableListOf<Item>()
        do {
            val page =
                client
                    .get("${s.server}/MusicGenres") {
                        authenticate(s)
                        parameter("UserId", s.user.id)
                        parameter("Fields", "PrimaryImageAspectRatio")
                        parameter("Limit", 200)
                        parameter("StartIndex", result.size)
                        parameter("EnableTotalRecordCount", true)
                        parameter("SortBy", "SortName")
                        parameter("EnableImages", true)
                    }
                    .body<Items>()
            result += page.items
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result.distinctBy { it.id }
    }

    override suspend fun mix(s: Session, seed: String): List<Item> =
        if (!s.isMediaBrowser) emptyList()
        else
            client
                .get("${s.server}/Items/$seed/InstantMix") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter("Limit", 30)
                    parameter("Fields", "Genres,CanDelete,PrimaryImageAspectRatio")
                }
                .body<Items>()
                .items

    override suspend fun search(s: Session, term: String, favorites: Boolean): List<Item> {
        if (s.isPlex) return plex(s).search(term, favorites)
        if (s.isSubsonic)
            return subsonic.search(s, term).filter { !favorites || it.userData.favorite }
        if (favorites)
            return query(
                s,
                "Audio,MusicAlbum,MusicArtist,Playlist",
                limit = 80,
                extra = mapOf("SearchTerm" to term, "Filters" to "IsFavorite"),
            )
        val hints =
            client
                .get("${s.server}/Search/Hints") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter("SearchTerm", term)
                    parameter(
                        "IncludeItemTypes",
                        "Audio,MusicAlbum,MusicArtist,Playlist,MusicGenre",
                    )
                    parameter("IncludePeople", false)
                    parameter("IncludeStudios", false)
                    parameter("IncludeArtists", true)
                    parameter("IncludeGenres", true)
                    parameter("Limit", 80)
                }
                .body<SearchHints>()
                .items
        val items = byIds(s, hints.map { it.id }).associateBy { it.id }
        return hints.map { items[it.id] ?: it }
    }

    override suspend fun byIds(s: Session, ids: List<String>): List<Item> =
        ids.distinct().chunked(80).flatMap { batch ->
            query(
                s,
                "MusicAlbum,Audio,Playlist,MusicArtist,MusicGenre",
                limit = batch.size,
                extra = mapOf("Ids" to batch.joinToString(",")),
            )
        }

    override suspend fun item(s: Session, id: String): Item =
        if (s.isPlex) requireNotNull(plex(s).item(id))
        else if (s.isSubsonic) requireNotNull(subsonic.item(s, id))
        else
            client
                .get("${s.server}/Items/$id") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter(
                        "Fields",
                        "People,Genres,CanDelete,DateCreated,SortName,Overview,MediaSources,MediaStreams,ProviderIds,Tags,Studios,ExternalUrls,PrimaryImageAspectRatio",
                    )
                }
                .body()

    override suspend fun itemDocument(s: Session, id: String): JsonObject =
        if (!s.isMediaBrowser) wireJson.encodeToJsonElement(item(s, id)).jsonObject
        else
            client
                .get("${s.server}/Items/$id") {
                    authenticate(s)
                    parameter("UserId", s.user.id)
                    parameter(
                        "Fields",
                        "People,Genres,CanDelete,DateCreated,SortName,Overview,MediaSources,MediaStreams,ProviderIds,Tags,Studios,ExternalUrls,PrimaryImageAspectRatio",
                    )
                }
                .body()

    override suspend fun artists(s: Session): List<Item> {
        if (s.isPlex) return plex(s).items("MusicArtist")
        if (s.isSubsonic) return subsonic.artists(s)
        val result = mutableListOf<Item>()
        do {
            val page =
                client
                    .get("${s.server}/Artists") {
                        authenticate(s)
                        parameter("UserId", s.user.id)
                        parameter("SortBy", "SortName")
                        parameter("SortOrder", "Ascending")
                        parameter("Fields", "SortName,Genres,PrimaryImageAspectRatio")
                        parameter("StartIndex", result.size)
                        parameter("Limit", 200)
                        parameter("EnableImages", true)
                        parameter("EnableUserData", true)
                    }
                    .body<Items>()
            result += page.items.map { it.copy(type = "MusicArtist") }
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result
    }

    override fun avatar(s: Session, tag: String?): String =
        if (!s.isMediaBrowser) ""
        else
            URLBuilder("${s.server}/UserImage")
                .apply {
                    parameters.append("userId", s.user.id)
                    parameters.append("api_key", s.token)
                    tag?.let { parameters.append("tag", it) }
                }
                .buildString()

    override suspend fun profile(s: Session): UserProfile =
        if (!s.isMediaBrowser) UserProfile()
        else client.get("${s.server}/Users/${s.user.id}") { authenticate(s) }.body()

    override suspend fun playlistInfo(s: Session, id: String): PlaylistInfo =
        if (s.isPlex) PlaylistInfo(canEdit = true)
        else if (s.isSubsonic)
            subsonic.playlist(s, id).let {
                PlaylistInfo(canEdit = it.owner == s.user.name, public = it.public)
            }
        else client.get("${s.server}/Playlists/$id/Users/${s.user.id}") { authenticate(s) }.body()

    private suspend fun preferenceDocument(s: Session): JsonObject =
        client
            .get("${s.server}/DisplayPreferences/jellify.music") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Client", "Jellify")
            }
            .body()

    override suspend fun preferences(s: Session): LibraryPreferences {
        if (!s.isMediaBrowser) return LibraryPreferences()
        val custom = preferenceDocument(s)["CustomPrefs"] as? JsonObject ?: JsonObject(emptyMap())
        fun strings(key: LibraryPreferenceKey): List<String>? =
            custom[key.value]?.jsonPrimitive?.contentOrNull?.let { encoded ->
                runCatching { wireJson.decodeFromString<List<String>>(encoded) }
                    .getOrDefault(emptyList())
            }
        return LibraryPreferences(
            pinIds = strings(LibraryPreferenceKey.Pins).orEmpty(),
            searchHistoryIds = strings(LibraryPreferenceKey.SearchHistory).orEmpty(),
            librarySections = strings(LibraryPreferenceKey.LibrarySections),
        )
    }

    override suspend fun savePreferences(
        s: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    ) {
        val original = preferenceDocument(s)
        val old = original["CustomPrefs"] as? JsonObject ?: JsonObject(emptyMap())
        val custom =
            old.toMutableMap().apply {
                this[key.value] = JsonPrimitive(wireJson.encodeToString(values))
            }
        client.post("${s.server}/DisplayPreferences/jellify.music") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Client", "Jellify")
            contentType(ContentType.Application.Json)
            setBody(
                JsonObject(
                    original.toMutableMap().apply { this["CustomPrefs"] = JsonObject(custom) }
                )
            )
        }
    }

    override suspend fun suggestLess(s: Session, id: String) {
        client.post("${s.server}/UserItems/$id/Rating") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Likes", false)
        }
    }

    override suspend fun addToPlaylist(s: Session, id: String, ids: List<String>) {
        if (s.isPlex) return plex(s).addToPlaylist(id, ids)
        if (s.isSubsonic) return subsonic.addToPlaylist(s, id, ids)
        client.post("${s.server}/Playlists/$id/Items") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Ids", ids.joinToString(","))
        }
    }

    override suspend fun createPlaylist(s: Session, name: String, ids: List<String>): String {
        if (s.isPlex) return plex(s).createPlaylist(name, ids)
        if (s.isSubsonic) return subsonic.createPlaylist(s, name, ids)
        val result =
            client
                .post("${s.server}/Playlists") {
                    authenticate(s)
                    contentType(ContentType.Application.Json)
                    setBody(
                        buildJsonObject {
                            put("Name", name)
                            put("UserId", s.user.id)
                            put("MediaType", "Audio")
                            put("IsPublic", false)
                            put("Ids", JsonArray(ids.map(::JsonPrimitive)))
                        }
                    )
                }
                .body<JsonObject>()
        return result["Id"]!!.jsonPrimitive.content
    }

    override suspend fun setPlaylistCover(s: Session, id: String, jpeg: ByteArray) {
        client.post("${s.server}/Items/$id/Images/Primary") {
            authenticate(s)
            contentType(ContentType.Image.JPEG)
            setBody(kotlin.io.encoding.Base64.encode(jpeg))
        }
    }

    override suspend fun renamePlaylist(s: Session, item: Item, name: String) {
        if (s.isPlex) return plex(s).renamePlaylist(item.id, name)
        if (s.isSubsonic) return subsonic.renamePlaylist(s, item.id, name)
        client.post("${s.server}/Playlists/${item.id}") {
            authenticate(s)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("Name", name) })
        }
    }

    override suspend fun deleteItem(s: Session, id: String) {
        if (s.isPlex && plex(s).item(id)?.type == "Playlist") return plex(s).deletePlaylist(id)
        if (s.isSubsonic && subsonic.item(s, id)?.type == "Playlist")
            return subsonic.deletePlaylist(s, id)
        musicRequire(s.isMediaBrowser, MusicErrorKind.DeleteForbidden)
        client.delete("${s.server}/Items/$id") { authenticate(s) }
    }

    override fun stream(s: Session, id: String, quality: AudioQuality): String =
        if (s.isSubsonic) subsonic.streamUrl(s, id, quality.bitrate?.div(1000))
        else audioStream(s, id, quality, 0)

    override fun timeSeekUrl(s: Session, id: String, quality: AudioQuality): ((Long) -> String)? =
        if (!s.isMediaBrowser || quality.bitrate == null) null
        else { position -> audioStream(s, id, quality, position) }

    private fun audioStream(
        s: Session,
        id: String,
        quality: AudioQuality,
        positionMs: Long,
    ): String {
        val bitrate = quality.bitrate ?: return stream(s, id)
        return URLBuilder("${s.server}/Audio/$id/stream.aac")
            .apply {
                parameters.append("static", "false")
                parameters.append("audioCodec", "aac")
                parameters.append("audioBitRate", bitrate.toString())
                parameters.append("enableAutoStreamCopy", "false")
                parameters.append("enableAudioVbrEncoding", "false")
                if (positionMs > 0)
                    parameters.append(
                        "startTimeTicks",
                        (positionMs.coerceAtMost(Long.MAX_VALUE / 10_000) * 10_000).toString(),
                    )
                parameters.append("api_key", s.token)
                parameters.append("deviceId", s.deviceId)
            }
            .buildString()
    }

    override fun stream(s: Session, id: String): String =
        if (s.isSubsonic) subsonic.streamUrl(s, id)
        else
            URLBuilder("${s.server}/Audio/$id/stream")
                .apply {
                    parameters.append("static", "true")
                    parameters.append("api_key", s.token)
                    parameters.append("deviceId", s.deviceId)
                }
                .buildString()

    override fun image(s: Session, item: Item, width: Int): String {
        if (s.isPlex) return plex(s).artwork(item).orEmpty()
        if (s.isSubsonic) return subsonic.artworkUrl(s, item, width).orEmpty()
        val imageItem =
            if (item.type == "Audio" && item.imageTags["Primary"] == null) item.albumId ?: item.id
            else item.id
        return imageUrl(s, imageItem, "Primary", width)
    }

    override fun image(s: Session, item: Item, type: ArtworkImageType, width: Int): String? {
        if (s.isPlex)
            return if (type == ArtworkImageType.Backdrop) plex(s).artwork(item, true) else null
        val tag =
            when (type) {
                ArtworkImageType.Backdrop -> item.backdropImageTags.firstOrNull()
                ArtworkImageType.Logo -> item.imageTags["Logo"]
            }
        return tag?.takeIf(String::isNotBlank)?.let {
            imageUrl(s, item.id, type.name, width, tag = it)
        }
    }

    private fun imageUrl(
        s: Session,
        itemId: String,
        type: String,
        width: Int,
        tag: String? = null,
    ): String =
        URLBuilder("${s.server}/Items/$itemId/Images/$type")
            .apply {
                parameters.append("maxWidth", width.toString())
                parameters.append("quality", "90")
                if (tag != null) parameters.append("tag", tag)
                if (type == "Logo") parameters.append("format", "Png")
                parameters.append("api_key", s.token)
            }
            .buildString()

    override fun artworkUrl(s: Session, item: Item, width: Int): String = image(s, item, width)

    override suspend fun favorite(s: Session, item: Item, value: Boolean) {
        if (s.isPlex) return plex(s).favorite(item.id, value)
        if (s.isSubsonic) return subsonic.favorite(s, item, value)
        val path = "${s.server}/Users/${s.user.id}/FavoriteItems/${item.id}"
        if (value) client.post(path) { authenticate(s) }
        else client.delete(path) { authenticate(s) }
    }

    override suspend fun report(
        s: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
        queue: List<PlaybackQueueEntry>,
        playingEntryId: String?,
        volume: Int?,
    ) {
        if (s.isPlex) return plex(s).report(event, item, position, paused)
        if (s.isSubsonic) {
            if (event.isEmpty()) subsonic.scrobble(s, item.id, submission = false)
            if (event == "/Stopped" && position >= 30_000)
                subsonic.scrobble(s, item.id, submission = true)
            return
        }
        client.post("${s.server}/Sessions/Playing$event") {
            authenticate(s)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("ItemId", item.id)
                    put("PositionTicks", position * 10_000)
                    put("IsPaused", paused)
                    put("CanSeek", true)
                    put("PlayMethod", "DirectStream")
                    put("NowPlayingQueue", wireJson.encodeToJsonElement(queue))
                    playingEntryId?.let { put("PlaylistItemId", it) }
                    volume?.let { put("VolumeLevel", it) }
                }
            )
        }
    }
}

internal fun MediaBrowserApi.asRepositories() =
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
        remotePlayback = remotePlayback,
    )
