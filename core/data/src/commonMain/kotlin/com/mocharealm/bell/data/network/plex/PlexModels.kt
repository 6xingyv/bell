// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.plex

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import kotlin.time.ExperimentalTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PlexPin(
    val id: Long,
    val code: String,
    val authToken: String? = null,
    val expiresAt: String? = null,
)

@Serializable
data class PlexAccount(
    val id: Long? = null,
    val uuid: String? = null,
    val username: String? = null,
    val title: String? = null,
    val email: String? = null,
    val thumb: String? = null,
)

@Serializable
data class PlexServerResource(
    val name: String = "",
    val product: String = "",
    val productVersion: String = "",
    val platform: String = "",
    val clientIdentifier: String = "",
    val provides: String = "",
    val owned: Boolean = false,
    val accessToken: String = "",
    val connections: List<PlexConnection> = emptyList(),
) {
    fun toSession(account: PlexAccount, deviceId: String): Session? {
        if ("server" !in provides.split(',') || accessToken.isBlank()) return null
        val orderedConnections =
            connections
                .filter { it.uri.isNotBlank() || it.address.isNotBlank() }
                .sortedWith(
                    compareByDescending<PlexConnection> { it.local }
                        .thenBy(PlexConnection::relay)
                        .thenByDescending { it.protocol == "https" }
                )
        val connection = orderedConnections.firstOrNull() ?: return null
        val userId = account.id?.toString() ?: account.uuid ?: account.username ?: return null
        val server = connection.endpointUri.trimEnd('/')
        return Session(
            server = server,
            token = accessToken,
            user = User(id = userId, name = account.title ?: account.username.orEmpty()),
            deviceId = deviceId,
            serverName = name,
            serverId = clientIdentifier,
            addresses = orderedConnections.map(PlexConnection::endpointUri).distinct(),
            protocol = ServerProtocol.Plex,
            accountAvatar = account.thumb?.takeIf { it.startsWith("https://") },
        )
    }
}

@Serializable
data class PlexConnection(
    val protocol: String = "http",
    val address: String = "",
    val port: Int = 32400,
    val uri: String = "",
    val local: Boolean = false,
    val relay: Boolean = false,
) {
    val endpointUri: String
        get() = uri.ifBlank { "$protocol://$address:$port" }
}

@Serializable
data class PlexSectionsResponse(
    @SerialName("MediaContainer")
    val mediaContainer: PlexSectionsContainer = PlexSectionsContainer()
)

@Serializable
data class PlexSectionsContainer(val Directory: List<PlexLibrarySection> = emptyList())

@Serializable
data class PlexLibrarySection(
    val key: String = "",
    val title: String = "",
    val type: String = "",
    val uuid: String? = null,
)

@Serializable
data class PlexItemsResponse(
    @SerialName("MediaContainer") val mediaContainer: PlexItemsContainer = PlexItemsContainer()
)

@Serializable
data class PlexItemsContainer(
    val Metadata: List<PlexMetadata> = emptyList(),
    val Directory: List<PlexMetadata> = emptyList(),
    val totalSize: Int? = null,
)

@Serializable
data class PlexMetadata(
    val ratingKey: String = "",
    val key: String = "",
    val type: String = "",
    val title: String = "",
    val summary: String? = null,
    val thumb: String? = null,
    val composite: String? = null,
    val art: String? = null,
    val year: Int? = null,
    val index: Int? = null,
    val parentRatingKey: String? = null,
    val parentTitle: String? = null,
    val grandparentRatingKey: String? = null,
    val grandparentTitle: String? = null,
    val duration: Long? = null,
    val playlistType: String? = null,
    val addedAt: Long? = null,
    val lastViewedAt: Long? = null,
    val viewCount: Int? = null,
    val userRating: Double? = null,
    val Genre: List<PlexGenre> = emptyList(),
    val Media: List<PlexMedia> = emptyList(),
) {
    @OptIn(ExperimentalTime::class)
    fun toItem(): Item {
        val normalizedType = type.lowercase()
        val itemType =
            when (normalizedType) {
                "artist" -> "MusicArtist"
                "album" -> "MusicAlbum"
                "track" -> "Audio"
                "playlist" -> "Playlist"
                else -> type
            }
        val artistName = grandparentTitle ?: if (normalizedType == "album") parentTitle else null
        return Item(
            id = ratingKey.ifBlank { key },
            name = title,
            type = itemType,
            album = parentTitle.takeIf { normalizedType == "track" },
            albumId = parentRatingKey.takeIf { normalizedType == "track" },
            albumArtist = artistName,
            artists = listOfNotNull(artistName),
            ticks = (duration ?: 0L) * 10_000L,
            number = index,
            year = year,
            genres = Genre.map(PlexGenre::tag),
            artistItems =
                listOfNotNull(
                    parentRatingKey
                        .takeIf { normalizedType == "album" }
                        ?.let {
                            com.mocharealm.bell.domain.model.NamedItem(it, parentTitle.orEmpty())
                        }
                ),
            imageTags =
                buildMap {
                    (thumb ?: composite)?.let { put("PlexThumb", it) }
                    art?.let { put("PlexArt", it) }
                },
            overview = summary,
            created = addedAt?.let { kotlin.time.Instant.fromEpochSeconds(it).toString() },
            userData =
                com.mocharealm.bell.domain.model.UserData(
                    favorite = (userRating ?: 0.0) >= 10.0,
                    playCount = viewCount ?: 0,
                    lastPlayed =
                        lastViewedAt?.let { kotlin.time.Instant.fromEpochSeconds(it).toString() },
                ),
        )
    }
}

@Serializable data class PlexGenre(val tag: String = "")

@Serializable
data class PlexMedia(val duration: Long? = null, val Part: List<PlexPart> = emptyList())

@Serializable
data class PlexPart(
    val id: Long? = null,
    val key: String = "",
    val duration: Long? = null,
    val file: String? = null,
    val Stream: List<PlexStream> = emptyList(),
)

@Serializable
data class PlexStream(
    val streamType: Int = 0,
    val key: String? = null,
    val codec: String? = null,
    val format: String? = null,
    val languageCode: String? = null,
)
