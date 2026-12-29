// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BellNavigationPolicyTest {
    @Test
    fun albumCardAnimationOnlyUsesTheActualContainerAndSource() {
        val from = Routes.Home
        val to = "album:124:offline"
        fun container(route: Any?) = bellAlbumContainer(route) { id ->
            "container:$id".takeIf { id == "124" }
        }
        val history = BellCardNavigation(listOf(from))
        assertNull(container("artist:124"))
        assertNull(container("album:missing"))
        assertEquals("container:124", container(to))
        history.update(listOf(from, to), ::container)
        assertTrue(history.changes(from, to, ::container))
        assertTrue(history.changes(to, from, ::container))
        assertFalse(history.changes(to, Routes.Library, ::container))
    }

    @Test
    fun fastBackRepeatsDoNotPopASecondPageWhileAnimationIsInFlight() {
        val back = BellNavigationBack()
        val stack = listOf(Routes.Home, "album:1", "artist:2")
        val shorter = stack.dropLast(1)
        assertEquals("album:1", back.request(stack, 3))
        assertNull(back.request(stack, 3))
        back.onRoute("album:1")
        back.onTransition(4, idle = false)
        assertNull(back.request(shorter, 4))
        back.onTransition(4, idle = true)
        assertEquals(Routes.Home, back.request(shorter, 4))
    }

    @Test
    fun tabsSearchAndGridUseTheSameCommonPolicyAtBothWindowSizes() {
        assertTrue(bellChangesRootTab(Routes.Home, Routes.Library, false))
        assertTrue(bellChangesRootTab("album:1", Routes.Search, false))
        assertTrue(bellChangesRootTab(Routes.Search, "album:1", true))
        assertFalse(bellChangesRootTab(Routes.Search, "album:1", false))
        assertEquals(2, bellMusicGridColumns(390.dp))
        assertEquals(6, bellMusicGridColumns(1100.dp))
    }
}
