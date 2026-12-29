// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.ui.screen.home.HomeDiscoverySnapshot
import com.mocharealm.bell.ui.screen.home.discoverHome
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class BellCreditPerson internal constructor(
    val name: String,
    val roles: List<String>,
    val personId: String? = null,
    val artworkKey: String? = null,
)
class BellCreditsGroup internal constructor(val kind: String, val title: String, val people: List<BellCreditPerson>)
class BellOverviewRun internal constructor(val text:String,val style:Int)
class BellCatalogDetails internal constructor(
    val item: BellItem,
    val overview: String?,
    val overviewRuns: List<BellOverviewRun>,
    val year: Int?,
    val genres: List<String>,
    val tracks: List<BellItem>,
    val albums: List<BellItem>,
    val credits: List<BellCreditsGroup>,
    val canEditPlaylist: Boolean,
    val playlistPublic: Boolean,
    val canDeleteCollection: Boolean,
    val artistTracksCapped: Boolean,
    val artistTracksCached: Boolean,
    val artistPagingAvailable: Boolean,
)

class BellArtistSongPage internal constructor(val items: List<BellItem>, val hasNextPage: Boolean)

internal data class AppleCatalogDetails(
    val item: Item, val tracks: List<Item>, val albums: List<Item>,
    val credits: List<BellCreditsGroup>, val canEditPlaylist: Boolean, val playlistPublic: Boolean,
    val canDeleteCollection: Boolean = false,
    val artistTracksCapped: Boolean = false,
    val artistTracksCached: Boolean = false,
    val artistPagingAvailable: Boolean = false,
) {
    fun bridge(items: (List<Item>) -> List<BellItem>): BellCatalogDetails {
        val runs=item.overview?.let(::catalogOverviewText).orEmpty()
        return BellCatalogDetails(
        items(listOf(item)).single(), runs.joinToString("") { it.text }.takeIf(String::isNotBlank), runs, item.year,
        item.genres.filter(String::isNotBlank).distinct(), items(tracks), items(albums),
        credits, canEditPlaylist, playlistPublic, canDeleteCollection,
        artistTracksCapped, artistTracksCached, artistPagingAvailable,
        )
    }
}

private suspend fun <T> catalogOptional(or: T, f: suspend () -> T): T = try {
    f()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    or
}

private fun artistOn(id: String, item: Item): Boolean =
    item.artistItems.any { it.id == id } || item.albumArtists.any { it.id == id }

private data class AppleArtistSample(val tracks: List<Item>, val capped: Boolean, val cached: Boolean)

internal fun Session.supportsArtistSongPages() = protocol == ServerProtocol.Jellyfin || protocol == ServerProtocol.Emby

internal suspend fun loadAppleCatalogDetails(
    owner: Session, selected: Item, known: List<Item>, catalog: CatalogRepository, playlists: PlaylistRepository,
    accounts: AccountRepository, offlineOnly: Boolean = false,
    cachedTracks: List<Item>? = null,
): AppleCatalogDetails = coroutineScope {
    val local = selected.id.startsWith("apple-local:") || selected.id.startsWith("offline-artist:") ||
        selected.id.startsWith("jellify-")
    val online = !local && !offlineOnly
    val target = if (!online) selected else catalogOptional(selected) { catalog.item(owner, selected.id) }
    val canPageArtist = online && target.type in setOf("MusicArtist", "Artist") && owner.supportsArtistSongPages()
    val artistSample = async {
        if (target.type !in setOf("MusicArtist", "Artist")) return@async null
        val indexed = cachedTracks ?: known.filter { song ->
            song.type == "Audio" && (artistOn(target.id, song) ||
                (local && song.artists.any { it.equals(target.name, true) }))
        }
        if (!online) return@async AppleArtistSample(indexed.take(10_000), indexed.size > 10_000, true)
        val limit = if (canPageArtist) 40 else 500
        try {
            val values = catalog.query(owner, "Audio", "PlayCount", true, limit, mapOf("ArtistIds" to target.id))
            AppleArtistSample(values.take(limit), values.size >= limit, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (indexed.isEmpty()) throw e
            AppleArtistSample(indexed.take(limit), indexed.size > limit, true)
        }
    }
    val tracks = async {
        when (target.type) {
            "Audio" -> listOf(target)
            "MusicAlbum" -> {
                val indexed = cachedTracks ?: known.filter { it.type == "Audio" && it.albumId == target.id }
                val all = if (!online) indexed
                    else catalogOptional(indexed) { catalog.items(owner, "Audio", parent = target.id) }
                all.sortedWith(compareBy({ (it.discNumber ?: 1).coerceAtLeast(1) }, { it.number ?: Int.MAX_VALUE }))
            }
            "MusicArtist", "Artist" -> artistSample.await()?.tracks.orEmpty()
            "MusicGenre", "Genre" -> {
                val indexed = known.filter { it.type == "Audio" && it.genres.any { g -> g.equals(target.name, true) } }
                if (!online) indexed else catalogOptional(indexed) {
                    catalog.query(owner, "Audio", limit = 500, extra = mapOf("GenreIds" to target.id))
                }
            }
            "Playlist" -> if (!online) cachedTracks.orEmpty() else
                catalogOptional(cachedTracks.orEmpty()) { playlists.playlistTracks(owner, target.id) }
            else -> emptyList()
        }
    }
    val albums = async {
        when (target.type) {
            "Audio" -> known.filter { it.type == "MusicAlbum" && it.id == target.albumId }
            "MusicArtist", "Artist" -> {
                val indexed = known.filter { it.type == "MusicAlbum" && artistOn(target.id, it) }
                    .sortedByDescending { it.released ?: it.created.orEmpty() }
                if (!online) indexed else catalogOptional(indexed) {
                    catalog.query(owner, "MusicAlbum", "PremiereDate", true, 500, mapOf("ArtistIds" to target.id))
                }
            }
            "MusicGenre", "Genre" -> known.filter { it.type == "MusicAlbum" && it.genres.any { g -> g.equals(target.name, true) } }
            else -> emptyList()
        }
    }
    val credits = async {
        val document = if (target.type == "Audio" && online)
            catalogOptional(null) { catalog.credits(owner, target.id) }
        else null
        // Preserve contributor identity and evidence of an image, but never
        // export the document's artwork URL (which may contain credentials).
        // The native page uses the account-scoped artwork endpoint and cache.
        fun safeArtworkId(id: String?): Boolean {
            if (id.isNullOrBlank() || id.length > 1024) return false
            if (id.startsWith("apple-local:") || id.startsWith("offline-artist:") || id.startsWith("jellify-")) return false
            return if (owner.protocol == ServerProtocol.Jellyfin || owner.protocol == ServerProtocol.Emby)
                id.matches(Regex("[0-9a-fA-F-]{32,36}"))
            else id.none { it in "?#/\\" }
        }
        val groups = document?.groups.orEmpty().mapNotNull { group ->
            // Same contributor may occur multiple times within a role group.
            // Keep distinct real IDs even when names happen to match, and
            // preserve the original role order and server group order.
            val people = group.people.filter { it.name.isNotBlank() }
                .groupBy { person -> person.id.takeIf(String::isNotBlank)?.let { "id:$it" } ?: "name:${person.name}" }
                .values.map { credits ->
                    val person = credits.firstOrNull { !it.artworkUrl.isNullOrBlank() } ?: credits.first()
                    val id = person.id.takeIf { safeArtworkId(it) }
                    val matchingTag = target.people.firstOrNull { id != null && it.id == id && !it.imageTag.isNullOrBlank() }?.imageTag
                    val artworkKey = if (id != null) {
                        matchingTag ?: if (!person.artworkUrl.isNullOrBlank()) "credit-artwork" else null
                    } else null
                    BellCreditPerson(person.name, credits.flatMap { it.roles }.filter(String::isNotBlank).distinct(), id, artworkKey)
                }
            people.takeIf { it.isNotEmpty() }?.let { BellCreditsGroup(group.kind, group.title, it) }
        }
        if (groups.isNotEmpty()) groups
        else target.people.filter { it.name.isNotBlank() }.groupBy { person ->
            when (person.type) {
                "Artist", "AlbumArtist", "GuestStar", "Conductor" -> "performer"
                "Composer", "Writer", "Lyricist", "Arranger" -> "composer-and-lyrics"
                "Producer", "Engineer", "Mixer", "Remixer" -> "production-and-engineering"
                else -> "other"
            }
        }.map { (kind, people) ->
            BellCreditsGroup(kind, "", people.groupBy { it.name }.map { (name, credits) ->
                val person = credits.firstOrNull { !it.imageTag.isNullOrBlank() && safeArtworkId(it.id) } ?: credits.first()
                val id = person.id?.takeIf { safeArtworkId(it) }
                BellCreditPerson(name, credits.mapNotNull { it.role?.takeIf(String::isNotBlank) }.distinct(), id,
                    person.imageTag?.takeIf { it.isNotBlank() && safeArtworkId(id) })
            })
        }
    }
    val info = async {
        if (target.type == "Playlist" && online) catalogOptional(null) { playlists.playlistInfo(owner, target.id) } else null
    }
    val permissions = info.await()
    val mayDelete = online && when (target.type) {
        "MusicAlbum" -> catalogOptional(false) { mayDeleteAppleAlbum(owner, target, accounts) }
        "Playlist" -> catalogOptional(false) { mayDeleteApplePlaylist(owner, target, permissions, accounts) }
        else -> false
    }
    val artist = artistSample.await()
    val displayItem = if (target.type == "MusicAlbum" && target.albumArtists.isEmpty()) {
        val artists = known.filter { it.type == "MusicArtist" || it.type == "Artist" }
        target.copy(albumArtists = target.albumArtistNames.map { name ->
            com.mocharealm.bell.domain.model.NamedItem(artists.firstOrNull { it.name.equals(name, true) }?.id.orEmpty(), name)
        })
    } else target
    AppleCatalogDetails(displayItem, tracks.await(), albums.await(), credits.await(), permissions?.canEdit == true,
        permissions?.public == true, mayDelete, artist?.capped == true, artist?.cached == true, canPageArtist)
}

internal suspend fun mayDeleteAppleAlbum(owner: Session, target: Item, accounts: AccountRepository): Boolean {
    if (target.type != "MusicAlbum" || target.id.startsWith("apple-local:") || target.id.startsWith("jellify-")) return false
    if (owner.protocol != ServerProtocol.Jellyfin && owner.protocol != ServerProtocol.Emby) return false
    return target.canDelete ?: accounts.profile(owner).policy.delete
}

internal suspend fun mayDeleteApplePlaylist(
    owner: Session, target: Item, permissions: PlaylistInfo?, accounts: AccountRepository,
): Boolean {
    if (target.type != "Playlist" || target.id.startsWith("apple-local:") || target.id.startsWith("jellify-")) return false
    return target.canDelete ?: when (owner.protocol) {
        ServerProtocol.Jellyfin, ServerProtocol.Emby -> accounts.profile(owner).policy.delete
        ServerProtocol.Subsonic -> permissions?.canEdit == true // Canonical adapter verifies Playlist.owner.
        ServerProtocol.Plex -> false // The adapter's unconditional canEdit isn't deletion authorization.
    }
}

internal class AppleLibraryChoices(
    private val repository: LibraryPreferencesRepository,
    private val gate: Mutex,
) {

    suspend fun pin(owner: Session, id: String, pinned: Boolean, requireCurrent: () -> Unit): List<String> =
        gate.withLock {
            val current = repository.preferences(owner).pinIds
            requireCurrent()
            val next = if (pinned && id !in current) current + id else if (!pinned) current.filterNot { it == id } else current
            if (next != current) repository.savePreferences(owner, LibraryPreferenceKey.Pins, next)
            requireCurrent()
            next
        }

    suspend fun editPins(
        owner: Session, order: List<String>, removing: Set<String>, expected: List<String>,
        requireCurrent: () -> Unit,
    ): List<String> = gate.withLock {
        val editable = expected.toSet()
        require(expected.size <= 10_000 && expected.size == editable.size)
        require(expected.all { it.isNotBlank() && it.length <= 1024 })
        val surviving = editable - removing
        require(removing.all(editable::contains) && order.size == surviving.size && order.toSet() == surviving)
        requireCurrent()
        val current = repository.preferences(owner).pinIds
        requireCurrent()
        // Unmaterialized, recently added, or externally managed pin IDs must not be removed
        // by an editor that never displayed them. Conflicts among edited IDs need a new preview.
        if (current.filter(editable::contains).distinct() != expected) throw CoreError("PinOrderChanged")
        val ordered = order.iterator()
        val placed = mutableSetOf<String>()
        val next = current.mapNotNull { id ->
            when {
                id in removing -> null
                id !in editable -> id
                placed.add(id) -> ordered.next()
                else -> null
            }
        }
        if (next != current) repository.savePreferences(owner, LibraryPreferenceKey.Pins, next)
        requireCurrent()
        next
    }

    suspend fun saveSections(owner: Session, sections: List<String>, requireCurrent: () -> Unit) =
        gate.withLock {
            require(sections.size <= 32 && sections.distinct().size == sections.size)
            require(sections.all { token ->
                val name = token.removePrefix("-").removePrefix("route:")
                token.length in 1..64 && name.isNotEmpty() && name.all { c -> c.isLetterOrDigit() || c in "-_" }
            })
            requireCurrent()
            repository.savePreferences(owner, LibraryPreferenceKey.LibrarySections, sections)
            requireCurrent()
        }
}

class BellBrowseMix internal constructor(val seed: BellItem, val tracks: List<BellItem>)
class BellBrowseArtist internal constructor(val seed: BellItem, val companions: List<BellItem>)
class BellBrowseRelated internal constructor(val seed: BellItem, val albums: List<BellItem>)
class BellBrowseGenre internal constructor(val key: String, val title: String, val albums: List<BellItem>)
class BellBrowseGenreCover internal constructor(val genreId: String, val item: BellItem)
class BellBrowseDiscovery internal constructor(val station: BellBrowseArtist?, val related: List<BellBrowseRelated>,
    val genres: List<BellBrowseGenre>, val genreCovers: List<BellBrowseGenreCover>)

internal suspend fun projectBrowseDiscovery(shelves: BellLibrary, index: Map<String, Item>): BellBrowseDiscovery {
    fun List<BellItem>.domain(): List<Item> = mapNotNull { index[it.id] }
    val snapshot = HomeDiscoverySnapshot(shelves.albums.domain(), shelves.artists.domain(), shelves.songs.domain(),
        shelves.genres.domain(), shelves.recentlyPlayed.domain())
    val discovery = discoverHome(snapshot, shelves.recommendations.domain())
    val wanted = snapshot.genres.groupBy { it.name.trim().lowercase() }.toMutableMap()
    val art = buildList {
        val candidates = snapshot.albums.asSequence() + snapshot.songs.asSequence()
        // An unillustrated first album must not hide a later real cover for the same genre.
        for (item in candidates.filterNot { it.artworkVersion.isNullOrBlank() } +
                     candidates.filter { it.artworkVersion.isNullOrBlank() }) {
            currentCoroutineContext().ensureActive()
            if (wanted.isEmpty()) break
            for (genre in item.genres) for (match in wanted.remove(genre.trim().lowercase()).orEmpty()) {
                add(BellBrowseGenreCover(match.id, item.bellItem()))
            }
        }
    }
    return BellBrowseDiscovery(
        discovery.artists.firstOrNull()?.let { BellBrowseArtist(it.artist.bellItem(), it.companions.map(Item::bellItem)) },
        discovery.albums.map { BellBrowseRelated(it.seed.bellItem(), it.albums.map(Item::bellItem)) },
        discovery.genres.map { BellBrowseGenre(it.key, it.title, it.albums.map(Item::bellItem)) }, art)
}

// Match Android musicOverviewHtml + Html.FROM_HTML_MODE_LEGACY for plain display.
// No WebView/HTML importer. Tags, links, style rules and image resources are never loaded.
private val catalogTags = Regex("""<!--[sS]*?-->|</?([a-zA-Z][a-zA-Z0-9:-]*)[^>]*>""")
private val catalogEntities = Regex("""&(#(?:[xX][a-fA-F0-9]+|[0-9]+)|[a-zA-Z][a-zA-Z0-9]+);""")
private val catalogBlock = setOf("p","div","ul","ol","li","blockquote","h1","h2","h3","h4","h5","h6")
private val catalogHtml4 by lazy {
    "AElig=198 Aacute=193 Acirc=194 Agrave=192 Alpha=913 Aring=197 Atilde=195 Auml=196 Beta=914 Ccedil=199 Chi=935 Dagger=8225 Delta=916 ETH=208 Eacute=201 Ecirc=202 Egrave=200 Epsilon=917 Eta=919 Euml=203 Gamma=915 Iacute=205 Icirc=206 Igrave=204 Iota=921 Iuml=207 Kappa=922 Lambda=923 Mu=924 Ntilde=209 Nu=925 OElig=338 Oacute=211 Ocirc=212 Ograve=210 Omega=937 Omicron=927 Oslash=216 Otilde=213 Ouml=214 Phi=934 Pi=928 Prime=8243 Psi=936 Rho=929 Scaron=352 Sigma=931 THORN=222 Tau=932 Theta=920 Uacute=218 Ucirc=219 Ugrave=217 Upsilon=933 Uuml=220 Xi=926 Yacute=221 Yuml=376 Zeta=918 aacute=225 acirc=226 acute=180 aelig=230 agrave=224 alefsym=8501 alpha=945 amp=38 and=8743 ang=8736 apos=39 aring=229 asymp=8776 atilde=227 auml=228 bdquo=8222 beta=946 brvbar=166 bull=8226 cap=8745 ccedil=231 cedil=184 cent=162 chi=967 circ=710 clubs=9827 cong=8773 copy=169 crarr=8629 cup=8746 curren=164 dArr=8659 dagger=8224 darr=8595 deg=176 delta=948 diams=9830 divide=247 eacute=233 ecirc=234 egrave=232 empty=8709 emsp=8195 ensp=8194 epsilon=949 equiv=8801 eta=951 eth=240 euml=235 euro=8364 exist=8707 fnof=402 forall=8704 frac12=189 frac14=188 frac34=190 frasl=8260 gamma=947 ge=8805 gt=62 hArr=8660 harr=8596 hearts=9829 hellip=8230 iacute=237 icirc=238 iexcl=161 igrave=236 image=8465 infin=8734 int=8747 iota=953 iquest=191 isin=8712 iuml=239 kappa=954 lArr=8656 lambda=955 lang=9001 laquo=171 larr=8592 lceil=8968 ldquo=8220 le=8804 lfloor=8970 lowast=8727 loz=9674 lrm=8206 lsaquo=8249 lsquo=8216 lt=60 macr=175 mdash=8212 micro=181 middot=183 minus=8722 mu=956 nabla=8711 nbsp=160 ndash=8211 ne=8800 ni=8715 not=172 notin=8713 nsub=8836 ntilde=241 nu=957 oacute=243 ocirc=244 oelig=339 ograve=242 oline=8254 omega=969 omicron=959 oplus=8853 or=8744 ordf=170 ordm=186 oslash=248 otilde=245 otimes=8855 ouml=246 para=182 part=8706 permil=8240 perp=8869 phi=966 pi=960 piv=982 plusmn=177 pound=163 prime=8242 prod=8719 prop=8733 psi=968 quot=34 rArr=8658 radic=8730 rang=9002 raquo=187 rarr=8594 rceil=8969 rdquo=8221 real=8476 reg=174 rfloor=8971 rho=961 rlm=8207 rsaquo=8250 rsquo=8217 sbquo=8218 scaron=353 sdot=8901 sect=167 shy=173 sigma=963 sigmaf=962 sim=8764 spades=9824 sub=8834 sube=8838 sum=8721 sup=8835 sup1=185 sup2=178 sup3=179 supe=8839 szlig=223 tau=964 there4=8756 theta=952 thetasym=977 thinsp=8201 thorn=254 tilde=732 times=215 trade=8482 uArr=8657 uacute=250 uarr=8593 ucirc=251 ugrave=249 uml=168 upsih=978 upsilon=965 uuml=252 weierp=8472 xi=958 yacute=253 yen=165 yuml=255 zeta=950 zwj=8205 zwnj=8204".split(' ').associate { it.substringBefore('=') to it.substringAfter('=').toInt() }
}
private fun catalogUnescape(value:String):String = catalogEntities.replace(value) { match ->
    val name=match.groupValues[1]
    val n=when {
        name.startsWith("#x",ignoreCase=true) -> name.substring(2).toIntOrNull(16)
        name.startsWith('#') -> name.substring(1).toIntOrNull()
        else -> catalogHtml4[name]
    }
    when {
        n == null -> match.value
        n <= 0 || n in 0xd800..0xdfff || n > 0x10ffff -> "\uFFFD"
        n <= 0xffff -> n.toChar().toString()
        else -> ((0xd800 + ((n-0x10000) shr 10)).toChar().toString() +
            (0xdc00 + ((n-0x10000) and 1023)).toChar())
    }
}
private fun catalogOverviewText(raw:String):List<BellOverviewRun> {
    val text=raw.replace("\r\n","\n").replace('\r','\n')
    val matches=catalogTags.findAll(text).toList()
    if(matches.isEmpty()) return listOf(BellOverviewRun(text.trim(),0))
    val out=StringBuilder()
    var offset=0
    var ignored:String?=null
    var bold=0; var italic=0; var underline=0; var styleStart=0; var style=0
    val spans=mutableListOf<Triple<Int,Int,Int>>()
    fun flush() {
        if(out.length>styleStart) spans.add(Triple(styleStart,out.length,style))
        styleStart=out.length
    }

    var afterBlock=false
    fun appendText(input:String,beforeBlock:Boolean) {
        if(input.isEmpty() || ignored!=null)return
        var part=input
        if(afterBlock)part=part.trimStart(' ','\t','\n')
        if(beforeBlock)part=part.trimEnd(' ','\t','\n')
        out.append(catalogUnescape(part.replace(Regex("[ \\t]+")," ")))
    }
    fun paragraph() {
        if(out.isEmpty())return
        if(out.last()!='\n')out.append('\n')
        if(out.length==1 || out[out.length-2]!='\n')out.append('\n')
    }
    for(m in matches) {
        val tag=m.groupValues[1].lowercase()
        val block=tag in catalogBlock
        appendText(text.substring(offset,m.range.first),block || tag=="br")
        val close=m.value.startsWith("</")
        when {
            ignored != null -> if (close && tag==ignored)ignored=null
            (tag=="script" || tag=="style") && !close -> ignored=tag
            tag=="br" && !close -> out.append('\n')
            block -> paragraph()
            tag in setOf("b","strong","i","em","u") -> {
                val delta=if(close)-1 else 1
                when(tag) {
                    "b","strong" -> bold=(bold+delta).coerceAtLeast(0)
                    "i","em" -> italic=(italic+delta).coerceAtLeast(0)
                    else -> underline=(underline+delta).coerceAtLeast(0)
                }
                val next=(if(bold>0)1 else 0) or (if(italic>0)2 else 0) or (if(underline>0)4 else 0)
                if(style!=next){flush();style=next}
            }
        }
        afterBlock=block || tag=="br"
        offset=m.range.last+1
    }
    appendText(text.substring(offset),false)
    flush()
    val lo=out.indexOfFirst { !it.isWhitespace() }; if(lo<0)return emptyList()
    val hi=out.indexOfLast { !it.isWhitespace() }+1
    return spans.mapNotNull { (a,b,mask) ->
        val start=maxOf(a,lo); val end=minOf(b,hi)
        if(end<=start)null else BellOverviewRun(out.substring(start,end),mask)
    }
}
