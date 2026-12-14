// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.CreditArtist
import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.CreditGroup
import com.mocharealm.bell.domain.model.LyricArtist
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.LyricLine
import com.mocharealm.bell.domain.model.LyricMetadata
import com.mocharealm.bell.domain.model.LyricSyllable
import com.mocharealm.bell.domain.model.LyricTrack
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class LyricDocumentDto(
    @SerialName("Tracks") val tracks: List<LyricTrackDto> = emptyList(),
    @SerialName("Lyrics") val legacy: List<LyricLineDto> = emptyList(),
    @SerialName("Metadata") val metadata: LyricMetadataDto = LyricMetadataDto(),
) {
    fun toDomain(): LyricDocument =
        LyricDocument(
            tracks = tracks.map { it.toDomain() },
            legacy = legacy.map { it.toDomain() },
            metadata = metadata.toDomain(),
        )
}

@Serializable
internal data class LyricTrackDto(
    @SerialName("Type") val type: String = "Main",
    @SerialName("Language") val language: String? = null,
    @SerialName("Lines") val lines: List<LyricLineDto> = emptyList(),
) {
    fun toDomain(): LyricTrack =
        LyricTrack(
            type = type,
            language = language,
            lines = lines.map { it.toDomain() },
        )
}

@Serializable
internal data class LyricLineDto(
    @SerialName("Text") val text: String = "",
    @SerialName("Start") val start: Long? = null,
    @SerialName("End") val end: Long? = null,
    @SerialName("Syllables") val syllables: List<LyricSyllableDto> = emptyList(),
    @SerialName("ArtistIds") val artistIds: List<String> = emptyList(),
    @SerialName("SourceKey") val sourceKey: String? = null,
    @SerialName("ParentKey") val parentKey: String? = null,
) {
    fun toDomain(): LyricLine =
        LyricLine(
            text = text,
            start = start,
            end = end,
            syllables = syllables.map { it.toDomain() },
            artistIds = artistIds,
            sourceKey = sourceKey,
            parentKey = parentKey,
        )
}

@Serializable
internal data class LyricMetadataDto(
    @SerialName("Artists") val artists: List<LyricArtistDto> = emptyList()
) {
    fun toDomain(): LyricMetadata = LyricMetadata(artists = artists.map { it.toDomain() })
}

@Serializable
internal data class LyricArtistDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String? = null,
    @SerialName("Type") val type: String? = null,
) {
    fun toDomain(): LyricArtist =
        LyricArtist(
            id = id,
            name = name,
            type = type,
        )
}

@Serializable
internal data class LyricSyllableDto(
    @SerialName("Text") val text: String = "",
    @SerialName("Start") val start: Long? = null,
    @SerialName("End") val end: Long? = null,
    @SerialName("Phonetic") val phonetic: String? = null,
) {
    fun toDomain(): LyricSyllable =
        LyricSyllable(
            text = text,
            start = start,
            end = end,
            phonetic = phonetic,
        )
}

@Serializable
internal data class CreditDocumentDto(
    @SerialName("SongId") val songId: String = "",
    @SerialName("Groups") val groups: List<CreditGroupDto> = emptyList(),
) {
    fun toDomain(): CreditDocument =
        CreditDocument(
            songId = songId,
            groups = groups.map { it.toDomain() },
        )
}

@Serializable
internal data class CreditGroupDto(
    @SerialName("Kind") val kind: String = "other",
    @SerialName("Title") val title: String = "",
    @SerialName("People") val people: List<CreditArtistDto> = emptyList(),
) {
    fun toDomain(): CreditGroup =
        CreditGroup(
            kind = kind,
            title = title,
            people = people.map { it.toDomain() },
        )
}

@Serializable
internal data class CreditArtistDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("Roles") val roles: List<String> = emptyList(),
    @SerialName("ArtworkUrl") val artworkUrl: String? = null,
) {
    fun toDomain(): CreditArtist =
        CreditArtist(
            id = id,
            name = name,
            roles = roles,
            artworkUrl = artworkUrl,
        )
}
