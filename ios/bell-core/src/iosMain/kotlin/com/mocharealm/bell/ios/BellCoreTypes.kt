// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

/** Sanitized operation error; never carries raw Ktor errors or credentials. */
class BellRequestError internal constructor(val failure: BellFailure) : Exception(failure.code)

class BellAccount internal constructor(
    val userName: String, val serverURL: String, val protocolName: String,
    val serverName: String = "",
)

class BellArtistLink internal constructor(val id: String, val title: String)

class BellItem internal constructor(
    val id: String,
    val title: String,
    val artist: String,
    val albumTitle: String?,
    val albumId: String?,
    val kind: String,
    val durationMs: Long,
    val artworkVersion: String?,
    val isFavorite: Boolean,
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val releaseDate: String? = null,
    val sortName: String? = null,
    val createdDate: String? = null,
    val lastPlayed: String? = null,
    val lastMediaAdded: String? = null,
    val mediaType: String? = null,
    val allowsServerActions: Boolean = true,
    val artistLinks: List<BellArtistLink> = emptyList(),
    val logoTag: String? = null,
    val backdropTag: String? = null,
    val canDeleteFromLibrary: Boolean = false,
)

class BellFailure internal constructor(
    val code: String,
    /** 0 means no HTTP status. No endpoint, credentials, response body or exception text. */
    val httpStatus: Int = 0,
)

class BellLibrary internal constructor(
    val songs: List<BellItem> = emptyList(),
    val albums: List<BellItem> = emptyList(),
    val artists: List<BellItem> = emptyList(),
    val playlists: List<BellItem> = emptyList(),
    val latest: List<BellItem> = emptyList(),
    val recentlyPlayed: List<BellItem> = emptyList(),
    val recommendations: List<BellItem> = emptyList(),
    val genres: List<BellItem> = emptyList(),
    val pins: List<BellItem> = emptyList(),
    val isCached: Boolean = false,
    val librarySections: List<String> = emptyList(),
    val mixSeeds: List<BellItem> = emptyList(),
)

class BellQueueEntry internal constructor(val id: Long, val item: BellItem)

enum class BellRepeatMode { None, All, One }

class BellPlaybackHistoryEntry internal constructor(val id: Long, val item: BellItem)

class BellQueue internal constructor(
    val entries: List<BellQueueEntry> = emptyList(),
    val currentIndex: Int = -1,
    val positionMs: Long = 0L,
    val generation: Long = 0L,
    val isPaused: Boolean = true,
    val history: List<BellPlaybackHistoryEntry> = emptyList(),
    val shuffleEnabled: Boolean = false,
    val repeatMode: BellRepeatMode = BellRepeatMode.None,
    val autoPlayEnabled: Boolean = false,
    val canAdvance: Boolean = false,
    val manualUpcomingCount: Int = 0,
    val stationSeed: BellItem? = null,
) {
    /** setQueue/setHistory publish new immutable lists; ticks reuse them. No O(queue size) comparisons. */
    internal fun sameStructure(other: BellQueue): Boolean =
        generation == other.generation && entries === other.entries && history === other.history &&
            currentIndex == other.currentIndex && shuffleEnabled == other.shuffleEnabled &&
            repeatMode == other.repeatMode && autoPlayEnabled == other.autoPlayEnabled &&
            canAdvance == other.canAdvance && manualUpcomingCount == other.manualUpcomingCount &&
            stationSeed?.id == other.stationSeed?.id
}

class BellCoreState internal constructor(
    val account: BellAccount? = null,
    val library: BellLibrary = BellLibrary(),
    val queue: BellQueue = BellQueue(),
    val downloadedItems: List<BellItem> = emptyList(),
    val isLoading: Boolean = false,
    val failure: BellFailure? = null,
    val canStream: Boolean = false,
    val canDownload: Boolean = false,
    /** Changes at the durable account boundary, even when the displayed account is unchanged. */
    val identityRevision: Long = 0L,
    /** In-process content version scoped by identity; not a refresh trigger or persisted value. */
    val catalogRevision: Long = 0L,
    val catalogFetched: Boolean = false,
    /** Monotonic projection edge. Position, pause/heartbeat and unrelated publications do not advance it. */
    val queueRevision: Long = 0L,
)

class BellLyricLine internal constructor(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

class BellLocalSeek internal constructor(
    val positionMs: Long,
    val generation: Long,
    val transportRevision: Long,
    val priorTransportRevision: Long,
    val wasPaused: Boolean,
    private var commit: (() -> Boolean)?,
) {
    /** One use, immediately before submitting the corresponding native seek. */
    fun admit(): Boolean {
        val take = commit ?: return false
        commit = null
        return take()
    }
}

class BellPlaybackLoad internal constructor(
    val item: BellItem,
    val positionMs: Long,
    val generation: Long,
    private var transport: ApplePlaybackRequest?,
    /** The observed pause state at ticket issuance; the Swift player owns the latest intent. */
    val wasPaused: Boolean = true,
    val transportRevision: Long = 0L,
    private val onConsumed: () -> Unit = {},
    private val isCurrent: () -> Boolean,
) {
    val timeOriginMs: Long = transport?.timeOriginMs ?: 0L
    val isLocalFile: Boolean = transport?.localPath != null
    val cacheKey: String? = transport?.cacheKey

    /**
     * One-use private player handoff. Consume from the main actor and pass straight to
     * the audio adapter. Never log any of the arguments. Values never appear in UI state.
     */
    fun withTransport(consumer: (String?, String?, String?, String?) -> Unit): Boolean {
        if (transport?.subsonic != null) return false
        val request = consume() ?: return false
        consumer(request.localPath, request.url.takeUnless { request.localPath != null },
            request.headerName, request.headerValue)
        return true
    }

    /** One-use path for all protocols. Subsonic credentials only belong in its native auth port. */
    fun withTransportV2(consumer: (
        localPath: String?, remoteURL: String?, headerName: String?, headerValue: String?,
        subsonicUser: String?, subsonicSalt: String?, subsonicToken: String?,
    ) -> Unit): Boolean {
        val request = consume() ?: return false
        val auth = request.subsonic
        consumer(request.localPath, request.url.takeUnless { request.localPath != null },
            request.headerName, request.headerValue, auth?.user, auth?.salt, auth?.token)
        return true
    }

    private fun consume(): ApplePlaybackRequest? {
        val request = transport ?: return null
        transport = null
        if (!isCurrent()) return null
        onConsumed()
        return request
    }
}
