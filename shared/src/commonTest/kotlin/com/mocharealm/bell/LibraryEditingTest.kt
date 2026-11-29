// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.library.LibraryEditing
import com.mocharealm.bell.ui.screen.library.LibrarySection
import com.mocharealm.bell.ui.screen.library.LibrarySectionOption
import kotlin.test.Test
import kotlin.test.assertEquals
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
