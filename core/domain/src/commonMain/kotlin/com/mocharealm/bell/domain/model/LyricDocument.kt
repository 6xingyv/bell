// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LyricDocument(
    @SerialName("Tracks") val tracks: List<LyricTrack> = emptyList(),
    @SerialName("Lyrics") val legacy: List<LyricLine> = emptyList(),
    @SerialName("Metadata") val metadata: LyricMetadata = LyricMetadata(),
)

@Serializable
data class LyricMetadata(@SerialName("Artists") val artists: List<LyricArtist> = emptyList())

@Serializable
data class LyricArtist(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String? = null,
    @SerialName("Type") val type: String? = null,
)

@Serializable
data class LyricTrack(
    @SerialName("Type") val type: String = "Main",
    @SerialName("Language") val language: String? = null,
    @SerialName("Lines") val lines: List<LyricLine> = emptyList(),
)

@Serializable
data class LyricLine(
    @SerialName("Text") val text: String = "",
    @SerialName("Start") val start: Long? = null,
    @SerialName("End") val end: Long? = null,
    @SerialName("Syllables") val syllables: List<LyricSyllable> = emptyList(),
    @SerialName("ArtistIds") val artistIds: List<String> = emptyList(),
    @SerialName("SourceKey") val sourceKey: String? = null,
    @SerialName("ParentKey") val parentKey: String? = null,
)

@Serializable
data class LyricSyllable(
    @SerialName("Text") val text: String = "",
    @SerialName("Start") val start: Long? = null,
    @SerialName("End") val end: Long? = null,
    @SerialName("Phonetic") val phonetic: String? = null,
)

enum class LyricKind {
    Karaoke,
    Synced,
    Unsynced,
}
