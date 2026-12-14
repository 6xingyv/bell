// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.NamedItem
import com.mocharealm.bell.domain.model.UserData
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SubsonicEnvelope(@SerialName("subsonic-response") val response: SubsonicResponse)

@Serializable
data class SubsonicResponse(
    val status: String = "",
    val version: String = "",
    val type: String = "",
    val serverVersion: String = "",
    val error: SubsonicError? = null,
    val musicFolders: SubsonicMusicFolders? = null,
    val artists: SubsonicArtistIndexes? = null,
    val artist: SubsonicArtist? = null,
    val albumList2: SubsonicAlbumList? = null,
    val album: SubsonicAlbum? = null,
    val song: SubsonicSong? = null,
    val searchResult3: SubsonicSearchResult? = null,
    val lyrics: SubsonicLyrics? = null,
    val playlist: SubsonicPlaylist? = null,
    val playlists: SubsonicPlaylists? = null,
    val starred2: SubsonicStarred? = null,
    val openSubsonicExtensions: List<SubsonicExtension> = emptyList(),
    val genres: SubsonicGenres? = null,
    val songsByGenre: SubsonicSongs? = null,
    val similarSongs2: SubsonicSongs? = null,
    val lyricsList: SubsonicLyricsList? = null,
    val jukeboxPlaylist: SubsonicJukebox? = null,
    val jukeboxStatus: SubsonicJukebox? = null,
)

@Serializable data class SubsonicError(val code: Int = 0, val message: String = "")

@Serializable
data class SubsonicMusicFolders(val musicFolder: List<SubsonicMusicFolder> = emptyList())

@Serializable data class SubsonicMusicFolder(val id: String = "", val name: String = "")

@Serializable data class SubsonicArtistIndexes(val index: List<SubsonicArtistIndex> = emptyList())

@Serializable
data class SubsonicArtistIndex(
    val name: String = "",
    val artist: List<SubsonicArtist> = emptyList(),
)

@Serializable
data class SubsonicArtist(
    val id: String = "",
    val name: String = "",
    val coverArt: String? = null,
    val albumCount: Int? = null,
    val starred: String? = null,
    val album: List<SubsonicAlbum> = emptyList(),
) {
    fun toItem() =
        Item(
            id = id,
            name = name,
            type = "MusicArtist",
            imageTags = coverArt?.let { mapOf("SubsonicCoverArtId" to it) }.orEmpty(),
            userData = UserData(favorite = starred != null),
        )
}

@Serializable data class SubsonicAlbumList(val album: List<SubsonicAlbum> = emptyList())

@Serializable
data class SubsonicAlbum(
    val id: String = "",
    val name: String = "",
    val artist: String? = null,
    val artistId: String? = null,
    val coverArt: String? = null,
    val songCount: Int? = null,
    val duration: Double? = null,
    val year: Int? = null,
    val genre: String? = null,
    val starred: String? = null,
    val song: List<SubsonicSong> = emptyList(),
) {
    fun toItem() =
        Item(
            id = id,
            name = name,
            type = "MusicAlbum",
            albumArtist = artist,
            artists = listOfNotNull(artist),
            ticks = duration.toTicks(),
            year = year,
            genres = listOfNotNull(genre),
            imageTags = coverArt?.let { mapOf("SubsonicCoverArtId" to it) }.orEmpty(),
            artistItems = listOfNotNull(artistId?.let { NamedItem(it, artist.orEmpty()) }),
            userData = UserData(favorite = starred != null),
        )
}

@Serializable
data class SubsonicSong(
    val id: String = "",
    val parent: String? = null,
    val title: String = "",
    val album: String? = null,
    val artist: String? = null,
    val track: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val coverArt: String? = null,
    val size: Long? = null,
    val contentType: String? = null,
    val suffix: String? = null,
    val duration: Double? = null,
    val bitRate: Int? = null,
    val path: String? = null,
    val isVideo: Boolean? = null,
    val discNumber: Int? = null,
    val created: String? = null,
    val albumId: String? = null,
    val artistId: String? = null,
    val starred: String? = null,
    val userRating: Int? = null,
    val playCount: Int? = null,
    val played: String? = null,
) {
    fun toItem() =
        Item(
            id = id,
            name = title,
            type = "Audio",
            album = album,
            albumId = albumId ?: parent,
            albumArtist = artist,
            artists = listOfNotNull(artist),
            artistItems = listOfNotNull(artistId?.let { NamedItem(it, artist.orEmpty()) }),
            ticks = duration.toTicks(),
            number = track,
            container = suffix,
            year = year,
            genres = listOfNotNull(genre),
            created = created,
            imageTags = coverArt?.let { mapOf("SubsonicCoverArtId" to it) }.orEmpty(),
            discNumber = discNumber,
            userData =
                UserData(
                    favorite = starred != null,
                    playCount = playCount ?: 0,
                    lastPlayed = played,
                ),
        )
}

@Serializable
data class SubsonicSearchResult(
    val artist: List<SubsonicArtist> = emptyList(),
    val album: List<SubsonicAlbum> = emptyList(),
    val song: List<SubsonicSong> = emptyList(),
)

@Serializable
data class SubsonicLyrics(
    val artist: String? = null,
    val title: String? = null,
    val value: String? = null,
    val line: List<SubsonicLyricLine> = emptyList(),
)

@Serializable data class SubsonicLyricLine(val value: String = "")

private fun Double?.toTicks(): Long = ((this ?: 0.0) * 10_000_000.0).toLong()

@Serializable data class SubsonicPlaylists(val playlist: List<SubsonicPlaylist> = emptyList())

@Serializable
data class SubsonicPlaylist(
    val id: String,
    val name: String,
    val coverArt: String? = null,
    val public: Boolean = false,
    val owner: String? = null,
    val entry: List<SubsonicSong> = emptyList(),
) {
    fun toItem() =
        Item(
            id = id,
            name = name,
            type = "Playlist",
            imageTags = coverArt?.let { mapOf("SubsonicCoverArtId" to it) }.orEmpty(),
        )
}

@Serializable
data class SubsonicStarred(
    val artist: List<SubsonicArtist> = emptyList(),
    val album: List<SubsonicAlbum> = emptyList(),
    val song: List<SubsonicSong> = emptyList(),
)

@Serializable
data class SubsonicJukebox(
    val currentIndex: Int = -1,
    val playing: Boolean = false,
    val position: Long = 0,
    val gain: Double? = null,
    val entry: List<SubsonicSong> = emptyList(),
)

@Serializable
data class SubsonicLyricsList(val structuredLyrics: List<SubsonicStructuredLyrics> = emptyList())

@Serializable
data class SubsonicStructuredLyrics(
    val displayArtist: String? = null,
    val lang: String? = null,
    val synced: Boolean = false,
    val kind: String? = null,
    val cueLine: List<SubsonicCueLine> = emptyList(),
    val offset: Long = 0,
    val line: List<SubsonicTimedLine> = emptyList(),
)

@Serializable
data class SubsonicTimedLine(val start: Long? = null, val end: Long? = null, val value: String = "")

@Serializable
data class SubsonicCueLine(
    val index: Int = -1,
    val value: String = "",
    val cue: List<SubsonicCue> = emptyList(),
)

@Serializable
data class SubsonicCue(
    val start: Long,
    val end: Long? = null,
    val byteStart: Int,
    val byteEnd: Int,
)

@Serializable data class SubsonicGenres(val genre: List<SubsonicGenre> = emptyList())

@Serializable data class SubsonicGenre(val value: String = "")

@Serializable data class SubsonicSongs(val song: List<SubsonicSong> = emptyList())

@Serializable
data class SubsonicExtension(val name: String = "", val versions: List<Int> = emptyList())
