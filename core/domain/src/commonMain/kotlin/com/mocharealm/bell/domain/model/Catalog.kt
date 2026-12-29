// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Item(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String = "Audio",
    @SerialName("Album") val album: String? = null,
    @SerialName("AlbumId") val albumId: String? = null,
    @SerialName("AlbumArtist") val albumArtist: String? = null,
    @SerialName("Artists") val artists: List<String> = emptyList(),
    @SerialName("RunTimeTicks") val ticks: Long = 0,
    @SerialName("IndexNumber") val number: Int? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("DateCreated") val created: String? = null,
    @SerialName("PremiereDate") val released: String? = null,
    @SerialName("CanDelete") val canDelete: Boolean? = null,
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("SortName") val sortName: String? = null,
    @SerialName("ArtistItems") val artistItems: List<NamedItem> = emptyList(),
    @SerialName("People") val people: List<CreditPerson> = emptyList(),
    @SerialName("AlbumArtists") val albumArtists: List<NamedItem> = emptyList(),
    @SerialName("ParentIndexNumber") val discNumber: Int? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("UserData") val userData: UserData = UserData(),
    @SerialName("PrimaryImageAspectRatio") val primaryImageAspectRatio: Float? = null,
    @SerialName("DateLastMediaAdded") val lastMediaAdded: String? = null,
    @SerialName("MediaType") val mediaType: String? = null,
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
) {
    val artworkVersion: String?
        get() = imageTags["Primary"]?.takeIf(String::isNotBlank)
            ?: albumPrimaryImageTag?.takeIf { type == "Audio" && albumId != null && it.isNotBlank() }
            ?: imageTags["PlexThumb"]
            ?: imageTags["SubsonicCoverArtId"]

    val durationMs
        get() = ticks / 10_000

    val albumArtistNames
        get() =
            albumArtists
                .map { it.name }
                .filter { it.isNotBlank() }
                .ifEmpty { listOfNotNull(albumArtist?.takeIf { it.isNotBlank() }) }
                .ifEmpty { artists.filter { it.isNotBlank() } }

    val artist
        get() =
            if (type == "MusicAlbum")
                albumArtistNames.let { names ->
                    if (names.size > 1) names.dropLast(1).joinToString(", ") + " & " + names.last()
                    else names.firstOrNull().orEmpty()
                }
            else artists.joinToString(" / ").ifBlank { albumArtist.orEmpty() }

    val genre
        get() = genres.firstOrNull()
}

enum class ArtworkImageType {
    Backdrop,
    Logo,
}

@Serializable
data class NamedItem(@SerialName("Id") val id: String, @SerialName("Name") val name: String = "")

@Serializable
data class CreditPerson(
    @SerialName("Name") val name: String = "",
    @SerialName("Role") val role: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("Id") val id: String? = null,
    @SerialName("PrimaryImageTag") val imageTag: String? = null,
)

@Serializable
data class UserData(
    @SerialName("IsFavorite") val favorite: Boolean = false,
    @SerialName("LastPlayedDate") val lastPlayed: String? = null,
    @SerialName("PlayCount") val playCount: Int = 0,
    @SerialName("Likes") val likes: Boolean? = null,
)
