// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import com.mocharealm.bell.domain.model.Item
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Recommendation inputs sampled on an account's first load or an explicit Home refresh. */
data class HomeDiscoverySnapshot(
    val albums: List<Item>,
    val artists: List<Item>,
    val songs: List<Item>,
    val genres: List<Item>,
    val recentlyPlayed: List<Item>,
)

internal data class HomeArtistDiscovery(val artist: Item, val companions: List<Item>)

internal data class HomeAlbumDiscovery(val seed: Item, val albums: List<Item>)

internal data class HomeGenreDiscovery(val key: String, val title: String, val albums: List<Item>)

internal data class HomeDiscovery(
    val artists: List<HomeArtistDiscovery> = emptyList(),
    val albums: List<HomeAlbumDiscovery> = emptyList(),
    val genres: List<HomeGenreDiscovery> = emptyList(),
)

private data class DiscoveryAlbum(
    val item: Item,
    val primaryArtists: Set<String>,
    val trackArtists: Set<String>,
    val genres: Set<String>,
)

/** Relatedness is based on actual catalog credits and genres, not independent synthetic picks. */
internal suspend fun discoverHome(
    snapshot: HomeDiscoverySnapshot,
    recommendations: List<Item>,
): HomeDiscovery {
    val coroutine = currentCoroutineContext()
    val catalog = snapshot.albums.asSequence()
        .filter { it.type == "MusicAlbum" && it.id.isNotBlank() && it.name.isNotBlank() }
        .distinctBy { it.id }
        .associateBy { it.id }
    if (catalog.isEmpty()) return HomeDiscovery()
    val heard = snapshot.recentlyPlayed.asSequence()
        .mapNotNull { recent ->
            when (recent.type) {
                "MusicAlbum" -> catalog[recent.id]
                "Audio" -> recent.albumId?.let(catalog::get)
                else -> null
            }
        }
        .distinctBy { it.id }
        .take(12)
        .toList()

    val artistById = snapshot.artists.asSequence()
        .filter { it.type == "MusicArtist" && it.id.isNotBlank() && it.name.isNotBlank() }
        .associateBy { it.id }
    val artistsByName = artistById.values.groupBy { it.name.discoveryKey() }
    val uniqueArtistIdsByName = buildMap {
        for ((name, artists) in artistsByName) {
            artists.singleOrNull()?.let { put(name, it.id) }
        }
    }
    fun artistKey(id: String, name: String): String? {
        if (id.isNotBlank() && id in artistById) return id
        if (name.isNotBlank()) {
            val normalized = name.discoveryKey()
            uniqueArtistIdsByName[normalized]?.let { return it }
            // If the name is ambiguous, keep a real ID rather than linking different artists.
            if (normalized in artistsByName) {
                return id.takeIf { it.isNotBlank() }?.let { "id:$it" }
            }
            return if (id.isNotBlank()) "id:$id" else "name:$normalized"
        }
        return id.takeIf { it.isNotBlank() }?.let { "id:$it" }
    }
    fun Item.artistKeys(preferAlbumArtists: Boolean): Set<String> {
        val named = if (preferAlbumArtists) albumArtists.ifEmpty { artistItems } else artistItems
        val result = named.mapNotNull { artistKey(it.id, it.name) }.toSet()
        if (result.isNotEmpty()) return result
        val names = if (preferAlbumArtists) albumArtistNames else artists
        return names.mapNotNull { artistKey("", it) }.toSet()
    }
    fun genres(item: Item): Set<String> =
        item.genres.asSequence().map { it.discoveryKey() }.filter { it.isNotBlank() }.toSet()

    val genreByArtist = mutableMapOf<String, MutableSet<String>>()
    val trackArtistsByAlbum = mutableMapOf<String, MutableSet<String>>()
    val playableArtists = mutableSetOf<String>()
    val shareTrack = mutableMapOf<String, MutableMap<String, Int>>()
    fun addArtistRelation(credits: Set<String>) {
        val known = credits.filter { it in artistById }
        // Limit group credits: compilations and bulk credits are not collaborations.
        if (known.size !in 2..6) return
        for (primary in known) {
            val neighbors = shareTrack.getOrPut(primary) { mutableMapOf() }
            for (other in known) {
                if (other != primary) neighbors[other] = (neighbors[other] ?: 0) + 1
            }
        }
    }
    fun addPlayableArtists(track: Item) {
        if (track.type != "Audio" || track.id.isBlank()) return
        val credits = track.artistItems
        for (credit in credits) {
            if (credit.id.isNotBlank()) {
                if (credit.id in artistById) playableArtists.add(credit.id)
            } else {
                uniqueArtistIdsByName[credit.name.discoveryKey()]?.let(playableArtists::add)
            }
        }
        if (credits.none { it.id.isNotBlank() }) {
            track.artists.mapNotNullTo(playableArtists) { uniqueArtistIdsByName[it.discoveryKey()] }
        }
    }
    for (track in snapshot.songs) {
        coroutine.ensureActive()
        addPlayableArtists(track)
        val albumId = track.albumId ?: continue
        if (albumId !in catalog) continue
        val artists = track.artistKeys(preferAlbumArtists = false)
        if (artists.isEmpty()) continue
        trackArtistsByAlbum.getOrPut(albumId) { mutableSetOf() }.addAll(artists)
        addArtistRelation(artists)
    }
    snapshot.recentlyPlayed.forEach(::addPlayableArtists)

    val genreLabels = snapshot.genres.associate { it.name.discoveryKey() to it.name }.toMutableMap()
    val genreCount = mutableMapOf<String, Int>()
    val byId = buildMap {
        for (album in catalog.values) {
            coroutine.ensureActive()
            val primary = album.artistKeys(preferAlbumArtists = true)
            val tracks = trackArtistsByAlbum[album.id].orEmpty()
            val tags = genres(album)
            for (label in album.genres) {
                val key = label.discoveryKey()
                if (key.isNotEmpty() && key !in genreLabels) genreLabels[key] = label.trim()
            }
            for (genre in tags) genreCount[genre] = (genreCount[genre] ?: 0) + 1
            for (id in primary) {
                if (id in artistById && tags.isNotEmpty()) {
                    genreByArtist.getOrPut(id) { mutableSetOf() }.addAll(tags)
                }
            }
            addArtistRelation(primary)
            put(album.id, DiscoveryAlbum(album, primary, tracks, tags))
        }
    }

    // Do not use a catch-all tag as the sole reason for an album recommendation.
    fun genreScore(first: Set<String>, second: Set<String>): Int =
        first.asSequence().filter { it in second }.sumOf {
            val count = genreCount[it] ?: 0
            if (count < 2) 0 else if (catalog.size < 18 || count * 4 <= catalog.size) 4
            else if (count * 2 <= catalog.size) 2 else 0
        }.coerceAtMost(9)

    fun similarity(seed: DiscoveryAlbum, candidate: DiscoveryAlbum): Int {
        val direct = seed.primaryArtists.any { it in candidate.primaryArtists }
        val credit = !direct && (
            seed.primaryArtists.any { it in candidate.trackArtists } ||
                candidate.primaryArtists.any { it in seed.trackArtists }
            )
        val shared = genreScore(seed.genres, candidate.genres)
        if (!direct && !credit && shared == 0) return 0
        return (if (direct) 18 else if (credit) 11 else 0) + shared
    }

    val usedAlbums = (recommendations.asSequence() + snapshot.recentlyPlayed.asSequence())
        .mapNotNull { if (it.type == "MusicAlbum") it.id else it.albumId }
        .toMutableSet()
    val albumRows = buildList {
        for (item in heard) {
            coroutine.ensureActive()
            val seed = byId[item.id] ?: continue
            val candidates = byId.values.asSequence()
                .filter { it.item.id !in usedAlbums && it.item.userData.likes != false }
                .mapNotNull { candidate ->
                    val score = similarity(seed, candidate)
                    if (score > 0) candidate.item to score else null
                }
                .sortedWith(compareByDescending<Pair<Item, Int>> { it.second }.thenBy { it.first.id })
                .take(12)
                .map { it.first }
                .toList()
            if (candidates.size < 2) continue
            usedAlbums.addAll(candidates.map { it.id })
            add(HomeAlbumDiscovery(item, candidates))
            if (size == 3) break
        }
    }

    val artistRows = buildList {
        val chosen = mutableSetOf<String>()
        val photographedArtists = artistById.values.filter { it.id in playableArtists && it.hasPortrait() }
        if (photographedArtists.size < 3) return@buildList
        val playedArtists = buildList {
            for (recent in snapshot.recentlyPlayed.take(12)) {
                if (recent.type == "Audio") addAll(recent.artistKeys(preferAlbumArtists = false))
                val albumId = if (recent.type == "MusicAlbum") recent.id else recent.albumId
                addAll(albumId?.let(byId::get)?.primaryArtists.orEmpty())
            }
        }
        for (id in playedArtists) {
            coroutine.ensureActive()
            if (!chosen.add(id)) continue
            val seed = artistById[id]?.takeIf { id in playableArtists && it.hasPortrait() } ?: continue
            val seedGenres = genreByArtist[id].orEmpty()
            val neighbors = shareTrack[id].orEmpty()
            val related = photographedArtists.asSequence()
                .filter { it.id != id && it.userData.likes != false }
                .mapNotNull { candidate ->
                    val matchingGenres = genreScore(seedGenres, genreByArtist[candidate.id].orEmpty())
                    val tracks = neighbors[candidate.id] ?: 0
                    val score = tracks.coerceAtMost(3) * 6 + matchingGenres
                    if (score > 0) candidate to score else null
                }
                .sortedWith(compareByDescending<Pair<Item, Int>> { it.second }.thenBy { it.first.id })
                .take(2)
                .map { it.first }
                .toList()
            if (related.size != 2) continue
            add(HomeArtistDiscovery(seed, related))
            break
        }
    }

    val genreRowsByKey = mutableMapOf<String, MutableSet<String>>()
    for ((id, album) in byId) {
        coroutine.ensureActive()
        if (album.item.userData.likes == false) continue
        for (genre in album.genres) genreRowsByKey.getOrPut(genre) { mutableSetOf() }.add(id)
    }
    val relevance = mutableMapOf<String, Int>()
    for ((index, seed) in heard.withIndex()) {
        for (genre in byId[seed.id]?.genres.orEmpty()) {
            relevance[genre] = (relevance[genre] ?: 0) + (12 - index)
        }
    }
    val readyGenres = genreRowsByKey.keys
        .filter { genreRowsByKey.getValue(it).size >= 2 }
        .sortedWith(
            compareByDescending<String> {
                relevance.getOrElse(it) { 0 } * 2 + genreRowsByKey.getValue(it).size.coerceAtMost(12)
            }.thenByDescending { genreRowsByKey.getValue(it).size }.thenBy { it }
        )
        .take(48)
    fun words(name: String) = name.replace('-', ' ').split(' ').filter(String::isNotBlank).toSet()
    fun groupsOverlap(first: String, second: String): Boolean {
        val a = genreRowsByKey.getValue(first)
        val b = genreRowsByKey.getValue(second)
        val shared = a.count { it in b }
        val fewer = minOf(a.size, b.size)
        // Merge real overlap or a qualified family name that shares most of its actual albums.
        // Equal names have already been folded; semantically different orphan rows stay omitted.
        val aName = words(first)
        val bName = words(second)
        val relatedName = aName.all { it in bName } || bName.all { it in aName }
        val union = a.size + b.size - shared
        return (shared >= 2 && shared * 3 >= union) ||
            (relatedName && shared >= 1 && shared * 4 >= fewer * 3)
    }
    val assigned = mutableSetOf<String>()
    val genreUsed = (recommendations.asSequence().map { it.id } +
        albumRows.asSequence().flatMap { row -> row.albums.asSequence().map { it.id } }).toMutableSet()
    val genreShelves = buildList {
        for (anchor in readyGenres) {
            coroutine.ensureActive()
            if (anchor in assigned) continue
            val family = readyGenres.filter { it !in assigned && (it == anchor || groupsOverlap(anchor, it)) }
            val albums = family.asSequence()
                .flatMap { genreRowsByKey.getValue(it).asSequence() }
                .distinct()
                .filterNot { it in genreUsed }
                .mapNotNull { byId[it]?.item }
                .take(12)
                .toList()
            if (albums.size < 3) continue
            val title = family.firstOrNull { parent ->
                val parentWords = words(parent)
                family.all { variant -> words(variant).containsAll(parentWords) }
            } ?: anchor
            add(HomeGenreDiscovery(title, genreLabels.getValue(title), albums))
            assigned.addAll(family)
            genreUsed.addAll(albums.map { it.id })
            if (size == 4) break
        }
    }
    return HomeDiscovery(artists = artistRows, albums = albumRows, genres = genreShelves)
}

// Match the real primary artwork route on MediaBrowser, Plex and Subsonic.
private fun Item.hasPortrait(): Boolean =
    portraitTags.any { imageTags[it]?.isNotBlank() == true }

private val portraitTags = listOf("Primary", "PlexThumb", "SubsonicCoverArtId")

private fun String.discoveryKey() = trim().lowercase()

/** A bounded station made only from existing media credited to the displayed artists. */
internal fun artistDiscoveryStation(
    cluster: HomeArtistDiscovery,
    artists: List<Item>,
    tracks: List<Item>,
): List<Item> {
    val members = (listOf(cluster.artist) + cluster.companions).distinctBy { it.id }
    val memberById = members.withIndex().associate { it.value.id to it.index }
    val ambiguousNames = artists.distinctBy { it.id }.groupingBy { it.name.discoveryKey() }
        .eachCount().filterValues { it > 1 }.keys
    val memberByName = members.withIndex()
        .filter { it.value.name.discoveryKey() !in ambiguousNames }
        .associate { it.value.name.discoveryKey() to it.index }
    val pools = List(members.size) { ArrayList<Item>() }
    for (track in tracks.asSequence().filter { it.type == "Audio" && it.id.isNotBlank() }.distinctBy { it.id }) {
        val credits = track.artistItems
        val member = credits.mapNotNull { credit ->
            if (credit.id.isNotBlank()) memberById[credit.id]
            else memberByName[credit.name.discoveryKey()]
        }.minOrNull() ?: if (credits.none { it.id.isNotBlank() }) {
            track.artists.mapNotNull { memberByName[it.discoveryKey()] }.minOrNull()
        } else null
        if (member != null) pools[member].add(track)
    }
    val queues = pools.map { ArrayDeque(it.shuffled().take(30)) }
    return buildList {
        while (size < 30 && queues.any { it.isNotEmpty() }) {
            // Put the leading artist first when present, then rotate through the collaborators.
            for (queue in queues) {
                if (size >= 30) break
                queue.removeFirstOrNull()?.let(::add)
            }
            if (size < 30) queues.first().removeFirstOrNull()?.let(::add)
        }
    }
}
