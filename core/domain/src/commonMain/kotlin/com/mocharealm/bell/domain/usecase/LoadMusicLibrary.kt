// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.MusicMix
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.UserProfile
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.SavedLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

data class MusicLibrarySnapshot(
    val albums: List<Item>,
    val songs: List<Item>,
    val playlists: List<Item>,
    val latest: List<Item>,
    val recentlyPlayed: List<Item>,
    val recommendations: List<Item>,
    val genres: List<Item>,
    val pins: List<Item>,
    val searchHistory: List<Item>,
    val profile: UserProfile,
    val artists: List<Item>,
    val mixSeeds: List<Item>,
    val librarySections: List<String>? = null,
)

class LoadMusicLibrary(
    private val catalog: CatalogRepository,
    private val libraryPreferences: LibraryPreferencesRepository,
    private val accounts: AccountRepository,
    private val media: LocalMediaLibrary,
) {
    private suspend fun <T> optional(fallback: T, block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallback
        }

    suspend fun load(
        session: Session,
        previousRecommendations: List<Item> = emptyList(),
        refreshRecommendations: Boolean = true,
    ): MusicLibrarySnapshot = coroutineScope {
        val albums = async { catalog.items(session, "MusicAlbum") }
        val songs = async { catalog.items(session, "Audio") }
        val playlists = async { catalog.items(session, "Playlist") }
        val latest = async {
            optional(emptyList<Item>()) {
                catalog.query(session, "MusicAlbum", "DateCreated", true)
            }
        }
        val recent = async {
            optional(emptyList<Item>()) {
                catalog.query(session, "Audio", "DatePlayed", true, 120).filter {
                    it.userData.lastPlayed != null || it.userData.playCount > 0
                }
            }
        }
        val picks =
            if (refreshRecommendations) {
                async { optional<List<Item>?>(null) { catalog.recommendations(session) } }
            } else null
        val genres = async { optional(emptyList<Item>()) { catalog.genres(session) } }
        val preferences = async {
            optional(LibraryPreferences()) { libraryPreferences.preferences(session) }
        }
        val profile = async { optional(UserProfile()) { accounts.profile(session) } }
        val artists = async { optional(emptyList<Item>()) { catalog.artists(session) } }
        val a = albums.await()
        val s = songs.await()
        val p = playlists.await()
        val albumIndex = a.associateBy { it.id }
        fun List<Item>.asAlbums() = mapNotNull { item ->
            when (item.type) {
                "MusicAlbum" -> albumIndex[item.id] ?: item
                "Audio" -> item.albumId?.let(albumIndex::get)
                else -> null
            }
        }
            .distinctBy { it.id }
        val l = latest.await().asAlbums().ifEmpty { a.sortedByDescending { it.created }.take(24) }
        val r = recent.await()
        val g = genres.await()
        val recommendations =
            picks?.await()?.filter { it.userData.likes != false }?.asAlbums()
                ?: previousRecommendations
        val prefs = preferences.await()
        val savedIds = (prefs.pinIds + prefs.searchHistoryIds).distinct()
        val saved = if (savedIds.isEmpty()) emptyMap() else
            optional(emptyList<Item>()) { catalog.byIds(session, savedIds) }.associateBy { it.id }
        val pins = prefs.pinIds.mapNotNull { saved[it] }
        val history = prefs.searchHistoryIds.mapNotNull { saved[it] }
        val userProfile = profile.await()
        val ar = artists.await()

        media.saveLibrary(session, SavedLibrary(a, s, p, ar, pins, l))
        MusicLibrarySnapshot(
            a,
            s,
            p,
            l,
            r.asAlbums().take(24),
            recommendations,
            g,
            pins,
            history,
            userProfile,
            ar,
            (r + s.filter { it.userData.favorite }).distinctBy { it.id }.take(3),
            librarySections = prefs.librarySections,
        )
    }

    suspend fun mixes(session: Session, seeds: List<Item>): List<MusicMix> = coroutineScope {
        seeds
            .map { seed ->
                async {
                    optional<MusicMix?>(null) {
                        catalog
                            .mix(session, seed.id)
                            .takeIf { it.isNotEmpty() }
                            ?.let { MusicMix(seed, it) }
                    }
                }
            }
            .mapNotNull { it.await() }
    }
}
