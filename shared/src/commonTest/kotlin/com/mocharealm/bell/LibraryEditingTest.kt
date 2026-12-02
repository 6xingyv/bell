// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.library.LibraryEditing
import com.mocharealm.bell.ui.screen.library.LibrarySection
import com.mocharealm.bell.ui.screen.library.LibrarySectionOption
import com.mocharealm.bell.ui.screen.library.librarySectionOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class LibraryEditingTest {
    @Test
    fun finishingPinEditsCallsTheFeatureActionAndClosesEditing() {
        val editing = LibraryEditing()
        val persisted = mutableListOf<Pair<List<String>, Set<String>>>()
        editing.editPins(listOf("one", "two"))
        editing.removePin("two")

        editing.finish(actions(editPins = { order, removed -> persisted += order to removed }))

        assertEquals(listOf(listOf("one", "two") to setOf("two")), persisted)
        assertNull(editing.mode)
    }

    @Test
    fun finishingSectionEditsPersistsOrderAndVisibility() {
        val editing = LibraryEditing()
        var persisted: List<String>? = null
        editing.editSections(emptyList())
        editing.sections =
            listOf(
                LibrarySectionOption(LibrarySection.Playlists, shown = false),
                LibrarySectionOption(LibrarySection.Albums, shown = true),
            )

        editing.finish(actions(setSections = { persisted = it }))

        assertEquals(
            listOf("-${LibrarySection.Playlists.route}", LibrarySection.Albums.route),
            persisted,
        )
        assertNull(editing.mode)
    }

    @Test
    fun recentlyAddedKeepsItsSidebarVisibilityWhenOtherSectionsAreEdited() {
        val recent = LibrarySection.RecentlyAdded
        val albums = LibrarySection.Albums
        val artists = LibrarySection.Artists
        val editing = LibraryEditing()
        editing.editSidebar(emptyList(), listOf(albums.route, artists.route))
        assertEquals(LibrarySectionOption(recent), editing.sections.first())
        editing.setSectionShown(recent, false)

        var saved = emptyList<String>()
        editing.finish(actions(setSections = { saved = it }))
        editing.editSections(saved)
        editing.moveSection(artists.route, albums.route)
        editing.finish(actions(setSections = { saved = it }))

        val restored = librarySectionOptions(saved)
        assertFalse(restored.first { it.section == recent }.shown)
        assertEquals(
            listOf(artists, albums),
            restored.map { it.section }.filter { it == artists || it == albums },
        )
    }

    private fun actions(
        editPins: (List<String>, Set<String>) -> Unit = { _, _ -> },
        setSections: (List<String>) -> Unit = {},
    ) =
        LibraryActions(
            editPins = editPins,
            setSections = setSections,
            openItem = { _, _ -> },
            loadArtwork = { _, _, _ -> null },
        )
}
