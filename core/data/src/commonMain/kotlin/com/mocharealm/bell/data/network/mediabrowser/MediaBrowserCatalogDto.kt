// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.AccountDevice
import com.mocharealm.bell.domain.model.CreditPerson
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.NamedItem
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.model.UserData
import com.mocharealm.bell.domain.model.UserPolicy
import com.mocharealm.bell.domain.model.UserProfile
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class ItemDto(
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
    @SerialName("ArtistItems") val artistItems: List<NamedItemDto> = emptyList(),
    @SerialName("People") val people: List<CreditPersonDto> = emptyList(),
    @SerialName("AlbumArtists") val albumArtists: List<NamedItemDto> = emptyList(),
    @SerialName("ParentIndexNumber") val discNumber: Int? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("UserData") val userData: UserDataDto = UserDataDto(),
    @SerialName("PrimaryImageAspectRatio") val primaryImageAspectRatio: Float? = null,
    @SerialName("DateLastMediaAdded") val lastMediaAdded: String? = null,
    @SerialName("MediaType") val mediaType: String? = null,
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("AlbumPrimaryImageTag") val albumPrimaryImageTag: String? = null,
) {
    fun toDomain(): Item =
        Item(
            id = id,
            name = name,
            type = type,
            album = album,
            albumId = albumId,
            albumArtist = albumArtist,
            artists = artists,
            ticks = ticks,
            number = number,
            container = container,
            year = year,
            genres = genres,
            created = created,
            released = released,
            canDelete = canDelete,
            imageTags = imageTags,
            sortName = sortName,
            artistItems = artistItems.map { it.toDomain() },
            people = people.map { it.toDomain() },
            albumArtists = albumArtists.map { it.toDomain() },
            discNumber = discNumber,
            overview = overview,
            userData = userData.toDomain(),
            primaryImageAspectRatio = primaryImageAspectRatio,
            lastMediaAdded = lastMediaAdded,
            mediaType = mediaType,
            backdropImageTags = backdropImageTags,
            albumPrimaryImageTag = albumPrimaryImageTag,
        )
}

@Serializable
internal data class NamedItemDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
) {
    fun toDomain(): NamedItem =
        NamedItem(
            id = id,
            name = name,
        )
}

@Serializable
internal data class CreditPersonDto(
    @SerialName("Name") val name: String = "",
    @SerialName("Role") val role: String? = null,
    @SerialName("Type") val type: String? = null,
    @SerialName("Id") val id: String? = null,
    @SerialName("PrimaryImageTag") val imageTag: String? = null,
) {
    fun toDomain(): CreditPerson =
        CreditPerson(
            name = name,
            role = role,
            type = type,
            id = id,
            imageTag = imageTag,
        )
}

@Serializable
internal data class UserDataDto(
    @SerialName("IsFavorite") val favorite: Boolean = false,
    @SerialName("LastPlayedDate") val lastPlayed: String? = null,
    @SerialName("PlayCount") val playCount: Int = 0,
    @SerialName("Likes") val likes: Boolean? = null,
) {
    fun toDomain(): UserData =
        UserData(
            favorite = favorite,
            lastPlayed = lastPlayed,
            playCount = playCount,
            likes = likes,
        )
}

@Serializable
internal data class UserDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
) {
    fun toDomain(): User =
        User(
            id = id,
            name = name,
        )
}

@Serializable
internal data class AccountDeviceDto(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String = "",
    @SerialName("AppName") val appName: String = "",
) {
    fun toDomain(): AccountDevice =
        AccountDevice(
            id = id,
            name = name,
            appName = appName,
        )
}

@Serializable
internal data class PlaylistInfoDto(
    @SerialName("Name") val name: String = "",
    @SerialName("OwnerUserId") val owner: String = "",
    @SerialName("CanEdit") val canEdit: Boolean = false,
    @SerialName("IsPublic") val public: Boolean = false,
) {
    fun toDomain(): PlaylistInfo =
        PlaylistInfo(
            name = name,
            owner = owner,
            canEdit = canEdit,
            public = public,
        )
}

@Serializable
internal data class UserPolicyDto(
    @SerialName("EnableContentDeletion") val delete: Boolean = false,
    @SerialName("IsAdministrator") val admin: Boolean = false,
) {
    fun toDomain(): UserPolicy =
        UserPolicy(
            delete = delete,
            admin = admin,
        )
}

@Serializable
internal data class UserProfileDto(
    @SerialName("Policy") val policy: UserPolicyDto = UserPolicyDto(),
    @SerialName("PrimaryImageTag") val imageTag: String? = null,
) {
    fun toDomain(): UserProfile =
        UserProfile(
            policy = policy.toDomain(),
            imageTag = imageTag,
        )
}
