// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.plex

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.encodeURLParameter

private const val PLEX_ACCOUNT_API = "https://plex.tv/api/v2"
private const val PLEX_RESOURCES_API = "https://clients.plex.tv/api/v2/resources"

class PlexApi(
    private val client: HttpClient,
    private val clientIdentifier: String,
    private val productName: String = "Bell",
    private val productVersion: String = "0.2.0",
    private val platformName: String = "Android",
    private val deviceName: String = "Bell",
) {
    init {
        require(clientIdentifier.isNotBlank()) {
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
            add("clientID=${clientIdentifier.encodeURLParameter()}")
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

    suspend fun item(session: Session, ratingKey: String): PlexMetadata? =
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
        val metadata = item(session, ratingKey) ?: error("Plex item not found: $ratingKey")
        val part =
            metadata.Media.firstNotNullOfOrNull {
                it.Part.firstOrNull { part -> part.key.isNotBlank() }
            } ?: error("Plex item has no playable media part: $ratingKey")
        return authenticatedMediaUrl(session, part.key)
    }

    fun artworkUrl(session: Session, path: String): String = authenticatedMediaUrl(session, path)

    fun artworkUrl(session: Session, item: Item, backdrop: Boolean = false): String? =
        item.imageTags[if (backdrop) "PlexArt" else "PlexThumb"]?.let { artworkUrl(session, it) }

    private suspend fun request(
        session: Session,
        path: String,
        parameters: Map<String, String> = emptyMap(),
    ) =
        client.get(resolve(session.server, path)) {
            requirePlexSession(session)
            header(HttpHeaders.Accept, "application/json")
            plexHeaders()
            header("X-Plex-Token", session.token)
            parameters.forEach { (key, value) -> parameter(key, value) }
        }

    private fun authenticatedMediaUrl(session: Session, path: String): String {
        requirePlexSession(session)
        val url =
            if (path.startsWith("http://") || path.startsWith("https://")) URLBuilder(path)
            else
                URLBuilder(session.server).apply {
                    val segments = path.trimStart('/').split('/')
                    appendPathSegments(*segments.toTypedArray())
                }
        return url.apply { parameters.append("X-Plex-Token", session.token) }.buildString()
    }

    private fun resolve(server: String, path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        return URLBuilder(server)
            .apply {
                appendPathSegments(*path.trimStart('/').split('/').toTypedArray())
            }
            .buildString()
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

    private fun io.ktor.client.request.HttpRequestBuilder.plexHeaders() {
        header("X-Plex-Product", productName)
        header("X-Plex-Version", productVersion)
        header("X-Plex-Client-Identifier", clientIdentifier)
        header("X-Plex-Platform", platformName)
        header("X-Plex-Device", deviceName)
    }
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
