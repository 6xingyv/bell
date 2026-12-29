// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.data.network.ServerApi
import com.mocharealm.bell.data.network.ServerProtocolProbe
import com.mocharealm.bell.data.network.normalizeServerAddress
import com.mocharealm.bell.data.network.readMusicArtwork
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.PlaylistInfo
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
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemoteHandoffOptions
import com.mocharealm.bell.domain.repository.RemoteOverlapMessage
import com.mocharealm.bell.domain.repository.RemoteOutputFollow
import com.mocharealm.bell.domain.repository.RemoteFollowSignal
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.domain.repository.sameRemotePlaybackOwner
import com.mocharealm.bell.domain.time.monotonicMillis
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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

open class MediaBrowserApi(
    val client: HttpClient,
    private val deviceName: () -> String = { "Bell" },
    private val supportsVolumeControl: Boolean = false,
    private val dialect: MediaBrowserDialect = AutoMediaBrowserDialect,
    private val deviceIconUrls: Flow<String> = emptyFlow(),
    private val supportsBellHandoff: () -> Boolean = { true },
    private val handoffState: Flow<Boolean>? = null,
) : ServerApi {
    override suspend fun analysisDocument(session: Session, itemId: String): String? {
        if (session.protocol != ServerProtocol.Jellyfin ||
            !itemId.matches(Regex("[0-9a-fA-F-]{32,36}"))
        ) return null
        return try {
            val response = client.get("${session.server}/MusicAnalysis/Items/$itemId") { authenticate(session) }
            if (response.status != HttpStatusCode.OK) null
            else response.bodyAsText()
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound || error.response.status == HttpStatusCode.Forbidden)
                null
            else throw error
        }
    }
    override suspend fun credits(
        s: Session,
        id: String,
    ): com.mocharealm.bell.domain.model.CreditDocument? =
        try {
            val response = client.get("${s.server}/AppleMusic/Credits/$id") { authenticate(s) }
            if (response.status == HttpStatusCode.NoContent) null
            else response.body<CreditDocumentDto>().toDomain()
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.NotFound) null else throw e
        }

    override suspend fun users(s: Session): List<com.mocharealm.bell.domain.model.User> =
        if (supports(s, MediaBrowserFeature.SyncPlay))
            client
                .get("${s.server}/Users") { authenticate(s) }
                .body<List<UserDto>>()
                .map { it.toDomain() }
        else emptyList()

    override suspend fun groups(s: Session): List<com.mocharealm.bell.domain.model.ListeningGroup> =
        if (supports(s, MediaBrowserFeature.SyncPlay))
            client
                .get("${s.server}/SyncPlay/List") { authenticate(s) }
                .body<List<ListeningGroupDto>>()
                .map { it.toDomain() }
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
                    wireJson.decodeFromJsonElement<ListeningGroupDto>(it).toDomain()
                }
        return SyncPlayResponse(group)
    }

    // Ktor 3.6.1 HttpStatement.body switches to the engine dispatcher on Native.
    // A regular flow collector may only emit from its collecting context.
    // Keep websocket IO on the engine and deliver events through a structured channel.
    override fun events(s: Session) = channelFlow<SyncPlayEvent> {
        if (!supports(s, MediaBrowserFeature.SyncPlay)) return@channelFlow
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
            coroutineScope {
                val initialCapabilities = CompletableDeferred<Unit>()
                val span = launch { publishPlaybackCapabilities(s, initialCapabilities) }
                try {
                    initialCapabilities.await()
                    this@channelFlow.send(SyncPlayEvent.Connected)
                    for (frame in incoming) if (frame is Frame.Text) {
                        val message = wireJson.parseToJsonElement(frame.readText()).jsonObject
                        when (message["MessageType"]?.jsonPrimitive?.contentOrNull) {
                            "ForceKeepAlive" -> this@webSocket.send(Frame.Text("{\"MessageType\":\"KeepAlive\"}"))
                            // Some servers broadcast these events; discovery also has a timed fallback.
                            "Sessions", "SessionEnded", "PlaybackStart", "PlaybackStopped" ->
                                this@channelFlow.send(SyncPlayEvent.PlaybackDevicesChanged)
                            "LibraryChanged" -> this@channelFlow.send(SyncPlayEvent.LibraryChanged)
                            "UserDataChanged" -> this@channelFlow.send(SyncPlayEvent.UserDataChanged)
                            "SyncPlayGroupUpdate" -> decodeGroupEvent(message)?.let { this@channelFlow.send(it) }
                            "SyncPlayCommand" -> decodeCommandEvent(message)?.let { this@channelFlow.send(it) }
                            "Play",
                            "Playstate",
                            "PlayState",
                            "GeneralCommand" -> {
                                // This is the server-authenticated sender, not a sender supplied inside Arguments.
                                val data = message["Data"] as? JsonObject
                                val sender = (data?.get("ControllingUserId") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                                if (sameRemotePlaybackOwner(s.user.id, sender)) {
                                    decodeRemotePlayback(message)?.let { this@channelFlow.send(SyncPlayEvent.RemotePlayback(it)) }
                                }
                            }
                        }
                    }
                } finally {
                    span.cancel()
                }
            }
        }
    }

    private data class CapabilityAdvertisement(val iconUrl: String?, val handoff: Boolean)
    private class PlaybackCapabilityRegistrationFailed : IllegalStateException()

    internal suspend fun publishPlaybackCapabilities(session: Session, initialDone: CompletableDeferred<Unit>) = coroutineScope {
        suspend fun publish(ad: CapabilityAdvertisement): Boolean = try {
            withTimeoutOrNull(5_000) {
                registerPlaybackCapabilities(session, ad.iconUrl, ad.handoff)
                true
            } == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false // Optional icon/connection failures must never leak the URL/token.
        }
        suspend fun publishRetry(ad: CapabilityAdvertisement): Boolean {
            for (pause in listOf(0L, 250L, 750L)) {
                if (pause != 0L) delay(pause)
                if (publish(ad)) return true
            }
            return false
        }
        if (session.protocol != ServerProtocol.Jellyfin) {
            if (!publishRetry(CapabilityAdvertisement(null, supportsBellHandoff())))
                throw PlaybackCapabilityRegistrationFailed()
            initialDone.complete(Unit)
            return@coroutineScope
        }

        // The optional appearance and native action availability can change
        // independently while the same socket remains connected. Only a
        // confirmed advertisement suppresses a later identical update.
        val updates = Channel<CapabilityAdvertisement>(Channel.CONFLATED)
        val producer = launch {
            try {
                val appearances = deviceIconUrls.map<String, String?> { it }
                    .onStart { emit(null) }
                    .catch { e -> if (e is CancellationException) throw e }
                val availability = handoffState ?: flowOf(supportsBellHandoff())
                combine(appearances, availability) { icon, handoff -> CapabilityAdvertisement(icon, handoff) }
                    .distinctUntilChanged().collect { updates.send(it) }
            } finally {
                updates.close()
            }
        }
        try {
            val first = withTimeoutOrNull(650) { updates.receiveCatching().getOrNull() }
                ?: CapabilityAdvertisement(null, supportsBellHandoff())
            val plain = first.copy(iconUrl = null)
            var confirmed =
                if (publish(first)) first
                else if (publishRetry(plain)) plain
                else throw PlaybackCapabilityRegistrationFailed()

            // "Connected" requires a successful capability POST. A connection
            // whose advertisement failed is retried by ListeningSession's
            // existing backoff rather than pretending it is controllable.
            initialDone.complete(Unit)
            // A rejected optional update may be retried even when the pose
            // stays fixed. At most three later single attempts, at increasing
            // intervals; a newer conflated state supersedes the old candidate.
            // After exhaustion a future state change or socket reconnect
            // starts a new attempt, with no permanent polling on success.
            var pending = first.takeIf { it != confirmed }
            var failureRounds = if (pending != null) 1 else 0
            var inputClosed = false
            val retryDelays = longArrayOf(15_000L, 30_000L, 60_000L)
            while (true) {
                val waiting = pending
                val ad =
                    if (waiting == null) {
                        if (inputClosed) break
                        updates.receiveCatching().getOrNull() ?: break
                    } else {
                        val wait = retryDelays[(failureRounds - 1).coerceIn(retryDelays.indices)]
                        val next = if (inputClosed) {
                            delay(wait)
                            null
                        } else withTimeoutOrNull(wait) { updates.receiveCatching() }
                        when {
                            next == null -> waiting
                            next.isClosed -> {
                                inputClosed = true
                                delay(wait)
                                waiting
                            }
                            else -> next.getOrThrow()
                        }
                    }
                val retrying = waiting == ad
                if (!retrying) failureRounds = 0
                pending = null
                if (ad == confirmed) {
                    failureRounds = 0
                    continue
                }
                if (if (retrying) publish(ad) else publishRetry(ad)) {
                    confirmed = ad
                    failureRounds = 0
                    continue
                }
                if (ad.handoff != confirmed.handoff) {
                    // Native action support is not optional. Preserve the old
                    // valid icon when possible, but never silently retain a
                    // stale command advertisement.
                    val oldIcon = ad.copy(iconUrl = confirmed.iconUrl)
                    val safe = ad.copy(iconUrl = null)
                    confirmed = when {
                        oldIcon != ad && publishRetry(oldIcon) -> oldIcon
                        safe != ad && safe != oldIcon && publishRetry(safe) -> safe
                        else -> throw PlaybackCapabilityRegistrationFailed()
                    }
                }
                // A failed icon-only update leaves confirmed fields untouched.
                if (ad != confirmed && ++failureRounds <= retryDelays.size) {
                    pending = ad
                } else failureRounds = 0
            }
        } finally {
            producer.cancel()
        }
    }

    private suspend fun registerPlaybackCapabilities(session: Session, iconUrl: String?, handoff: Boolean) {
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
                    put("SupportsPersistentIdentifier", true)
                    iconUrl?.let { put("IconUrl", it) }
                    put(
                        "SupportedCommands",
                        kotlinx.serialization.json.JsonArray(
                            buildList {
                                if (handoff)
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
                    SyncPlayGroupEvent.Joined(
                        wireJson.decodeFromJsonElement<ListeningGroupDto>(group).toDomain()
                    )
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
                        wireJson.decodeFromJsonElement<ListeningEntryDto>(it).toDomain()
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

    fun normalizeServer(value: String): String = normalizeServerAddress(value)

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
        musicRequire(
            selected == ServerProtocol.Jellyfin || selected == ServerProtocol.Emby,
            MusicErrorKind.InvalidArgument,
        )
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
            result.user.toDomain(),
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

    override suspend fun listDevices(session: Session): List<AccountDevice> =
        client
            .get("${session.server}/Devices") {
                authenticate(session)
                parameter("userId", session.user.id)
            }
            .body<Devices>()
            .items
            .map { it.toDomain() }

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
        musicRequire(
            s.protocol == ServerProtocol.Jellyfin || s.protocol == ServerProtocol.Emby,
            MusicErrorKind.InvalidArgument,
        )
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
                    .body<ItemPage>()
            result += page.items.map { it.toDomain() }
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result
    }

    override suspend fun lyrics(s: Session, id: String): LyricDocument =
        lyricResponse(s, id)?.body<LyricDocumentDto>()?.toDomain() ?: LyricDocument()

    override suspend fun lyricDocument(s: Session, id: String): JsonObject =
        lyricResponse(s, id)?.body<JsonObject>() ?: JsonObject(emptyMap())

    private suspend fun lyricResponse(s: Session, id: String) =
        try {
            client.get("${s.server}/Audio/$id/Lyrics") { authenticate(s) }
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.NotFound) null else throw e
        }

    override suspend fun playlistTracks(s: Session, id: String): List<Item> =
        client
            .get("${s.server}/Playlists/$id/Items") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Fields", "PrimaryImageAspectRatio")
            }
            .body<ItemPage>()
            .items
            .map { it.toDomain() }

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
            .body<ItemPage>()
            .items
            .map { it.toDomain() }

    override suspend fun recommendations(s: Session): List<Item> =
        client
            .get("${s.server}/Items/Suggestions") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Type", "MusicAlbum")
                parameter("Limit", 16)
                parameter("Fields", "PrimaryImageAspectRatio")
            }
            .body<ItemPage>()
            .items
            .map { it.toDomain() }

    override suspend fun genres(s: Session): List<Item> {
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
                    .body<ItemPage>()
            result += page.items.map { it.toDomain() }
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result.distinctBy { it.id }
    }

    override suspend fun mix(s: Session, seed: String): List<Item> =
        client
            .get("${s.server}/Items/$seed/InstantMix") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Limit", 30)
                parameter("Fields", "Genres,CanDelete,PrimaryImageAspectRatio")
            }
            .body<ItemPage>()
            .items
            .map { it.toDomain() }

    override suspend fun search(s: Session, term: String, favorites: Boolean): List<Item> {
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
                .map { it.toDomain() }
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
        itemResponse(s, id).body<ItemDto>().toDomain()

    override suspend fun itemDocument(s: Session, id: String): JsonObject = itemResponse(s, id).body()

    override suspend fun itemDocuments(s: Session, ids: List<String>): Map<String, JsonObject> {
        val requested = ids.filter { !it.startsWith("jellify-") }.toSet()
        if (requested.isEmpty()) return emptyMap()
        require(requested.size <= 32)
        val page = try {
            client.get("${s.server}/Items") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Recursive", true)
                parameter("EnableUserData", true)
                parameter("Ids", requested.joinToString(","))
                parameter("Limit", requested.size)
                parameter("Fields", offlineItemFields)
            }.body<JsonObject>()
        } catch (e: ClientRequestException) {
            if (e.response.status == HttpStatusCode.BadRequest ||
                e.response.status == HttpStatusCode.NotFound
            ) return emptyMap()
            throw e
        }
        val items = page["Items"] as? JsonArray ?: return emptyMap()
        return buildMap {
            for (element in items) {
                val item = element as? JsonObject ?: continue
                val id = (item["Id"] as? JsonPrimitive)?.contentOrNull ?: continue
                if (id in requested) put(id, item)
            }
        }
    }

    private val offlineItemFields =
        "People,Genres,CanDelete,DateCreated,SortName,Overview,MediaSources,MediaStreams,ProviderIds,Tags,Studios,ExternalUrls,PrimaryImageAspectRatio"

    private suspend fun itemResponse(s: Session, id: String) =
        client
            .get("${s.server}/Items/$id") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter(
                    "Fields",
                    offlineItemFields,
                )
            }

    override suspend fun artists(s: Session): List<Item> {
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
                    .body<ItemPage>()
            result += page.items.map { it.toDomain().copy(type = "MusicArtist") }
        } while (page.items.isNotEmpty() && result.size < page.total)
        return result
    }

    override fun avatar(s: Session, tag: String?): String =
        URLBuilder("${s.server}/UserImage")
            .apply {
                parameters.append("userId", s.user.id)
                parameters.append("api_key", s.token)
                tag?.let { parameters.append("tag", it) }
            }
            .buildString()

    override suspend fun profile(s: Session): UserProfile =
        client
            .get("${s.server}/Users/${s.user.id}") { authenticate(s) }
            .body<UserProfileDto>()
            .toDomain()

    override suspend fun playlistInfo(s: Session, id: String): PlaylistInfo =
        client
            .get("${s.server}/Playlists/$id/Users/${s.user.id}") { authenticate(s) }
            .body<PlaylistInfoDto>()
            .toDomain()

    private suspend fun preferenceDocument(s: Session): JsonObject =
        client
            .get("${s.server}/DisplayPreferences/jellify.music") {
                authenticate(s)
                parameter("UserId", s.user.id)
                parameter("Client", "Jellify")
            }
            .body()

    override suspend fun preferences(s: Session): LibraryPreferences {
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
        client.post("${s.server}/Playlists/$id/Items") {
            authenticate(s)
            parameter("UserId", s.user.id)
            parameter("Ids", ids.joinToString(","))
        }
    }

    override suspend fun createPlaylist(s: Session, name: String, ids: List<String>): String {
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
        client.post("${s.server}/Playlists/${item.id}") {
            authenticate(s)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("Name", name) })
        }
    }

    override suspend fun deleteItem(s: Session, id: String) {
        client.delete("${s.server}/Items/$id") { authenticate(s) }
    }

    override suspend fun stream(s: Session, id: String, quality: AudioQuality): String =
        audioStream(s, id, quality, 0)

    override fun timeSeekUrl(s: Session, id: String, quality: AudioQuality): ((Long) -> String)? =
        if (quality.bitrate == null) null else { position -> audioStream(s, id, quality, position) }

    private fun audioStream(
        s: Session,
        id: String,
        quality: AudioQuality,
        positionMs: Long,
    ): String {
        val bitrate = quality.bitrate ?: return originalStream(s, id)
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

    private fun originalStream(s: Session, id: String): String =
        URLBuilder("${s.server}/Audio/$id/stream")
            .apply {
                parameters.append("static", "true")
                parameters.append("api_key", s.token)
                parameters.append("deviceId", s.deviceId)
            }
            .buildString()

    override fun image(s: Session, item: Item, width: Int): String {
        val primaryTag = item.imageTags["Primary"]?.takeIf(String::isNotBlank)
        val inheritedAlbum = item.albumId.takeIf { item.type == "Audio" && primaryTag == null }
        return imageUrl(
            s, inheritedAlbum ?: item.id, "Primary", width,
            tag = if (inheritedAlbum == null) primaryTag else item.albumPrimaryImageTag?.takeIf(String::isNotBlank),
        )
    }

    override fun image(s: Session, item: Item, type: ArtworkImageType, width: Int): String? {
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
                    put(
                        "NowPlayingQueue",
                        wireJson.encodeToJsonElement(
                            queue.map { PlaybackQueueEntryDto(it.id, it.entryId) }
                        ),
                    )
                    playingEntryId?.let { put("PlaylistItemId", it) }
                    volume?.let { put("VolumeLevel", it) }
                }
            )
        }
    }

    private data class RemoteTargets(val account: Session, val ids: Set<String>, val checkedAt: Long)

    private val remoteTargets = MutableStateFlow<RemoteTargets?>(null)

    private fun JsonObject.stringValue(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun primaryRemoteOwner(session: Session, row: JsonObject): String? {
        val owner = row["UserId"] as? JsonPrimitive ?: return null
        val id = owner.contentOrNull ?: return null
        // Emby can express IDs in numeric form. Compare only the exact decimal
        // representation; do not accept a user name or a secondary session user.
        if (!owner.isString &&
            (session.protocol != ServerProtocol.Emby || owner.longOrNull?.toString() != id)
        ) return null
        return id.takeIf { sameRemotePlaybackOwner(session.user.id, it) }
    }

    private suspend fun stockPlaybackSessions(session: Session, deviceId: String? = null): JsonArray {
        if (session.protocol !in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby) ||
            !sameRemotePlaybackOwner(session.user.id, session.user.id)
        ) return JsonArray(emptyList())
        return client.get("${session.server}/Sessions") {
            authenticate(session)
            parameter("controllableByUserId", session.user.id)
            deviceId?.let { parameter("deviceId", it) }
        }.body<JsonArray>()
    }

    override suspend fun playbackDevices(session: Session): List<RemotePlaybackDevice> {
        val devices = try {
            // Stock /Sessions can include other users. Inspect only the envelope and
            // primary owner first; decode playback/queue metadata only for our devices.
            stockPlaybackSessions(session).mapNotNull { value ->
                val row = value as? JsonObject ?: return@mapNotNull null
                val owner = primaryRemoteOwner(session, row) ?: return@mapNotNull null
                if (row.stringValue("Id").isNullOrBlank() ||
                    row.stringValue("DeviceId") == session.deviceId
                ) return@mapNotNull null
                val device = try {
                    wireJson.decodeFromJsonElement<RemotePlaybackDeviceDto>(
                        if (row.stringValue("UserId") != null) row
                        else JsonObject(row + ("UserId" to JsonPrimitive(owner))),
                    )
                } catch (_: SerializationException) {
                    return@mapNotNull null
                }
                val controllable = device.controllable
                    ?: (session.protocol == ServerProtocol.Emby && device.reachable == true)
                device.takeIf {
                    it.active && it.reachable != false && controllable &&
                        it.mediaTypes.any { type -> type.equals("Audio", ignoreCase = true) }
                }?.toDomain(controllable = controllable, jellyfinAppearance = session.protocol == ServerProtocol.Jellyfin)
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            remoteTargets.value?.takeIf { it.account == session }?.let {
                remoteTargets.compareAndSet(it, null)
            }
            throw error
        }
        remoteTargets.value = RemoteTargets(session, devices.mapTo(mutableSetOf()) { it.id }, monotonicMillis())
        return devices
    }

    override suspend fun overlapSelfSessionId(session: Session): String? {
        if (session.protocol != ServerProtocol.Jellyfin || session.deviceId.isBlank()) return null
        return stockPlaybackSessions(session, deviceId = session.deviceId).mapNotNull { value ->
            val row = value as? JsonObject ?: return@mapNotNull null
            if (primaryRemoteOwner(session, row) == null || row.stringValue("DeviceId") != session.deviceId)
                return@mapNotNull null
            row.stringValue("Id")?.takeIf(String::isNotBlank)
        }.distinct().singleOrNull()
    }

    private suspend fun ownedPlaybackUrl(session: Session, targetSessionId: String, vararg path: String): String {
        require(targetSessionId.isNotBlank())
        val confirmedTargets = remoteTargets.value?.takeIf {
            it.account == session && monotonicMillis() - it.checkedAt in 0L..5_000L
        }?.ids ?: playbackDevices(session).mapTo(mutableSetOf()) { it.id }
        check(targetSessionId in confirmedTargets) { "Remote playback target is not owned by this account" }
        return URLBuilder(session.server).apply {
            appendPathSegments("Sessions", targetSessionId, *path)
        }.buildString()
    }

    override suspend fun sendOverlap(session: Session, deviceId: String, message: RemoteOverlapMessage) {
        require(session.protocol == ServerProtocol.Jellyfin && message.isWellFormed())
        require(deviceId == if (message.kind in setOf(
                RemoteOverlapMessage.Kind.Request, RemoteOverlapMessage.Kind.Accept, RemoteOverlapMessage.Kind.Leave,
            )) message.source else message.receiver)
        generalPlaybackCommand(
            session, deviceId, "PlayMediaSource",
            buildJsonObject { put("BellOverlapV1", wireJson.encodeToString(message)) },
        )
    }

    override suspend fun playOnDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Play,
    ) {
        client.post(
            ownedPlaybackUrl(session, deviceId, "Playing")
        ) {
            authenticate(session)
            parameter("playCommand", command.mode.name)
            parameter("itemIds", command.ids.joinToString(","))
            if (command.mode == RemoteQueueMode.PlayNow) {
                parameter("startIndex", command.index)
                parameter("startPositionTicks", command.positionMs.toRemoteTicks())
            }
        }
    }

    override suspend fun controlDevice(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Transport,
    ) {
        client.post(
            ownedPlaybackUrl(session, deviceId, "Playing", command.action.name)
        ) {
            authenticate(session)
            command.positionMs?.let { parameter("seekPositionTicks", it.toRemoteTicks()) }
        }
    }

    override suspend fun handoff(
        session: Session,
        deviceId: String,
        command: RemotePlaybackCommand.Handoff,
    ) {
        generalPlaybackCommand(
            session,
            deviceId,
            "PlayMediaSource",
            buildJsonObject {
                put("BellHandoffId", command.id)
                put("BellHandoffAction", if (command.restore) "Restore" else "Begin")
                command.follow?.let {
                    require(!command.restore && it.isWellFormed() && it.proof == command.id && it.to == deviceId)
                    put("BellFollowPrepareV1", wireJson.encodeToString(it))
                }
                command.play?.let {
                    put("BellQueue", it.ids.joinToString(","))
                    put("BellIndex", it.index.toString())
                    put("BellPositionMs", it.positionMs.toString())
                }
                command.options?.let {
                    put("BellAutoPlay", it.autoPlay.toString())
                    put("BellRepeat", it.repeat.toString())
                    put("BellRepeatOne", it.repeatOne.toString())
                }
            },
        )
    }

    override suspend fun setVolume(session: Session, deviceId: String, percent: Int) {
        generalPlaybackCommand(
            session,
            deviceId,
            "SetVolume",
            buildJsonObject {
                put("Volume", percent.coerceIn(0, 100).toString())
            },
        )
    }

    override suspend fun jumpToQueueEntry(session: Session, deviceId: String, entryId: String) {
        generalPlaybackCommand(
            session,
            deviceId,
            "PlayMediaSource",
            buildJsonObject {
                put("BellQueueEntryId", entryId)
            },
        )
    }

    override suspend fun selectOutput(session: Session, deviceId: String) {
        generalPlaybackCommand(
            session,
            deviceId,
            "PlayMediaSource",
            buildJsonObject {
                put("BellSelectOutput", "true")
            },
        )
    }

    override suspend fun followHandoff(session: Session, signal: RemoteFollowSignal) {
        require(session.protocol == ServerProtocol.Jellyfin && signal.isWellFormed())
        generalPlaybackCommand(
            session, signal.recipient, "PlayMediaSource",
            buildJsonObject { put("BellFollowHandoffV1", wireJson.encodeToString(signal)) },
        )
    }

    private suspend fun generalPlaybackCommand(
        session: Session,
        deviceId: String,
        name: String,
        args: JsonObject,
    ) {
        client.post(
            ownedPlaybackUrl(session, deviceId, "Command")
        ) {
            authenticate(session)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("Name", name)
                    put("Arguments", args)
                }
            )
        }
    }
}

internal fun Long.toRemoteTicks() = coerceIn(0, Long.MAX_VALUE / 10_000) * 10_000

internal fun decodeRemotePlayback(message: JsonObject): RemotePlaybackCommand? {
    val data = message["Data"] as? JsonObject ?: return null
    fun text(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull
    fun millis(key: String) =
        (data[key] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0)?.div(10_000)
    return when ((message["MessageType"] as? JsonPrimitive)?.contentOrNull) {
        "GeneralCommand" -> {
            val args = data["Arguments"] as? JsonObject ?: return null
            if (text("Name") == "SetVolume") {
                return (args["Volume"] as? JsonPrimitive)
                    ?.intOrNull
                    ?.takeIf { it in 0..100 }
                    ?.let { RemotePlaybackCommand.SetVolume(it) }
            }
            if (text("Name") != "PlayMediaSource") return null
            if ("BellFollowHandoffV1" in args) {
                val user = text("ControllingUserId")?.takeIf { it.length in 1..80 } ?: return null
                val encoded = (args["BellFollowHandoffV1"] as? JsonPrimitive)?.takeIf { it.isString }
                    ?.contentOrNull?.takeIf { it.length in 2..1024 } ?: return null
                return runCatching { wireJson.decodeFromString<RemoteFollowSignal>(encoded) }
                    .getOrNull()?.takeIf(RemoteFollowSignal::isWellFormed)
                    ?.let { RemotePlaybackCommand.FollowHandoff(user, it) }
            }
            if ("BellOverlapV1" in args) {
                val user = text("ControllingUserId")?.takeIf { it.length in 1..80 } ?: return null
                val encoded = (args["BellOverlapV1"] as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.length in 2..2048 } ?: return null
                return runCatching { wireJson.decodeFromString<RemoteOverlapMessage>(encoded) }
                    .getOrNull()?.takeIf(RemoteOverlapMessage::isWellFormed)
                    ?.let { RemotePlaybackCommand.Overlap(user, it) }
            }
            if ((args["BellSelectOutput"] as? JsonPrimitive)?.contentOrNull == "true")
                return RemotePlaybackCommand.SelectOutput
            (args["BellQueueEntryId"] as? JsonPrimitive)
                ?.contentOrNull
                ?.takeIf { it.length in 1..100 }
                ?.let {
                    return RemotePlaybackCommand.JumpToQueueEntry(it)
                }
            val id =
                (args["BellHandoffId"] as? JsonPrimitive)?.contentOrNull?.takeIf {
                    it.length in 1..64
                } ?: return null
            // Only the server's outer envelope identifies the caller. Never trust an argument or infer the current user.
            val sender = (data["ControllingUserId"] as? JsonPrimitive)?.takeIf { it.isString }
                ?.contentOrNull?.takeIf { it.length in 1..80 && it.isNotBlank() } ?: return null
            when ((args["BellHandoffAction"] as? JsonPrimitive)?.contentOrNull) {
                "Begin" -> {
                    val ids =
                        (args["BellQueue"] as? JsonPrimitive)
                            ?.contentOrNull
                            ?.split(',')
                            ?.filter(String::isNotBlank)
                            .orEmpty()
                    val index = (args["BellIndex"] as? JsonPrimitive)?.intOrNull ?: return null
                    if (index !in ids.indices) return null
                    val position =
                        (args["BellPositionMs"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L)
                            ?: 0L
                    val follow = if ("BellFollowPrepareV1" in args) {
                        val encoded = (args["BellFollowPrepareV1"] as? JsonPrimitive)?.takeIf { it.isString }
                            ?.contentOrNull?.takeIf { it.length in 2..1024 } ?: return null
                        runCatching { wireJson.decodeFromString<RemoteOutputFollow>(encoded) }
                            .getOrNull()?.takeIf { it.isWellFormed() && it.proof == id } ?: return null
                    } else null
                    RemotePlaybackCommand.Handoff(
                        id,
                        restore = false,
                        RemotePlaybackCommand.Play(ids, RemoteQueueMode.PlayNow, index, position),
                        follow = follow,
                        controllingUserId = sender,
                        options =
                            (args["BellAutoPlay"] as? JsonPrimitive)?.booleanOrNull?.let { autoPlay
                                ->
                                RemoteHandoffOptions(
                                    autoPlay,
                                    (args["BellRepeat"] as? JsonPrimitive)?.booleanOrNull == true,
                                    (args["BellRepeatOne"] as? JsonPrimitive)?.booleanOrNull ==
                                        true,
                                )
                            },
                    )
                }
                "Restore" -> RemotePlaybackCommand.Handoff(id, restore = true, controllingUserId = sender)
                else -> null
            }
        }
        "Play" -> {
            val ids =
                (data["ItemIds"] as? JsonArray)
                    ?.mapNotNull {
                        (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                    }
                    .orEmpty()
            if (ids.isEmpty()) return null
            val mode =
                RemoteQueueMode.entries.find { it.name == text("PlayCommand") } ?: return null
            RemotePlaybackCommand.Play(
                ids,
                mode,
                (data["StartIndex"] as? JsonPrimitive)?.intOrNull?.coerceIn(ids.indices) ?: 0,
                millis("StartPositionTicks") ?: 0,
            )
        }
        "Playstate",
        "PlayState" -> {
            val action = RemoteTransport.entries.find { it.name == text("Command") } ?: return null
            val position = millis("SeekPositionTicks")
            if (action == RemoteTransport.Seek && position == null) return null
            RemotePlaybackCommand.Transport(action, position)
        }
        else -> null
    }
}
