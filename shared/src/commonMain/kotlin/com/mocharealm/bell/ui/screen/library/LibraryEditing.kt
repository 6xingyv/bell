// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.albums
import com.mocharealm.bell.resources.artists
import com.mocharealm.bell.resources.downloaded
import com.mocharealm.bell.resources.playlists
import com.mocharealm.bell.resources.recently_added
import com.mocharealm.bell.resources.songs
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.StringResource

internal enum class LibrarySection(
    val route: String,
    val title: StringResource,
    val icon: String,
    val sidebarOnly: Boolean = false,
) {
    RecentlyAdded(Routes.Recent, Res.string.recently_added, "clock", sidebarOnly = true),
    Playlists(Routes.Playlists, Res.string.playlists, "playlist"),
    Artists(Routes.Artists, Res.string.artists, "microphone"),
    Albums(Routes.Albums, Res.string.albums, "albums"),
    Songs(Routes.Songs, Res.string.songs, "songs"),
    Downloaded(Routes.Downloaded, Res.string.downloaded, "downloadOutline"),
}

internal data class LibrarySectionOption(val section: LibrarySection, val shown: Boolean = true)

data class LibraryScreenState(
    val pins: List<Item>,
    val latest: List<Item>,
    val error: MusicError?,
    val librarySections: List<String>,
    val artwork: MusicArtworkState,
)

internal data class LibraryActions(
    val editPins: (List<String>, Set<String>) -> Unit,
    val setSections: (List<String>) -> Unit,
    val openItem: (Item, Boolean) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val refresh: (Boolean) -> Unit = {},
    val clearError: () -> Unit = {},
)

internal fun librarySectionOptions(saved: List<String>): List<LibrarySectionOption> {
    val entries = LibrarySection.entries.associateBy { it.route }
    val configured =
        saved
            .mapNotNull { value ->
                entries[value.removePrefix("-")]?.let {
                    LibrarySectionOption(it, !value.startsWith("-"))
                }
            }
            .distinctBy { it.section }
    val (sidebarDefaults, otherDefaults) =
        LibrarySection.entries
            .filter { section -> configured.none { it.section == section } }
            .map { LibrarySectionOption(it, shown = it != LibrarySection.Songs) }
            .partition { it.section.sidebarOnly }
    return sidebarDefaults + configured + otherDefaults
}

internal enum class LibraryEditMode {
    Pins,
    Sections,
    Sidebar,
}

internal class LibraryEditing {
    var mode by mutableStateOf<LibraryEditMode?>(null)
        private set

    var removedPins by mutableStateOf(emptySet<String>())
        private set

    var pinOrder by mutableStateOf(emptyList<String>())
        private set

    var sections by mutableStateOf(emptyList<LibrarySectionOption>())

    private val editsPins: Boolean
        get() = mode == LibraryEditMode.Pins || mode == LibraryEditMode.Sidebar

    fun editSidebar(order: List<String>, saved: List<String>) {
        editPins(order)
        sections = librarySectionOptions(saved)
        mode = LibraryEditMode.Sidebar
    }

    fun editPins(order: List<String>) {
        pinOrder = order
        removedPins = emptySet()
        mode = LibraryEditMode.Pins
    }

    fun editSections(saved: List<String>) {
        sections = librarySectionOptions(saved)
        mode = LibraryEditMode.Sections
    }

    fun removePin(id: String) {
        setPinShown(id, false)
    }

    fun setPinShown(id: String, shown: Boolean) {
        removedPins = if (shown) removedPins - id else removedPins + id
    }

    fun setSectionShown(section: LibrarySection, shown: Boolean) {
        sections = sections.map { if (it.section == section) it.copy(shown = shown) else it }
    }

    fun moveSection(fromRoute: String, toRoute: String): Boolean {
        val from = sections.indexOfFirst { it.section.route == fromRoute }
        val to = sections.indexOfFirst { it.section.route == toRoute }
        if (from == -1 || to == -1 || from == to) return false
        sections = sections.toMutableList().apply { add(to, removeAt(from)) }
        return true
    }

    fun movePin(ids: List<String>, from: Int, to: Int): Boolean {
        if (from !in ids.indices || to !in ids.indices || from == to) return false
        pinOrder = ids.toMutableList().apply { add(to, removeAt(from)) }
        return true
    }

    fun finish(actions: LibraryActions) {
        if (editsPins) actions.editPins(pinOrder, removedPins)
        if (mode == LibraryEditMode.Sections || mode == LibraryEditMode.Sidebar) {
            actions.setSections(
                sections.map {
                    if (it.shown) it.section.route else "-${it.section.route}"
                }
            )
        }
        close()
    }

    fun close() {
        mode = null
        removedPins = emptySet()
        pinOrder = emptyList()
    }
}
