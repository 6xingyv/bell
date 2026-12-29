// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import com.mocharealm.bell.ui.screen.home.composables.HomeRailHover
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeRailHoverTest {
    @Test
    fun mouseReturnsWithoutLeavingRail() {
        val hover = HomeRailHover()
        hover.syncPointer(HomeRailPointerSource.Mouse) { true }
        assertTrue(hover.hovering)
        hover.syncPointer(HomeRailPointerSource.NonMouse) { error("Promoted cursor is not a mouse") }
        assertFalse(hover.hovering)
        hover.syncPointer(HomeRailPointerSource.Mouse) { true }
        assertTrue(hover.hovering)
    }

    @Test
    fun mouseReturnRechecksCurrentBoundsInsteadOfRestoringOldHover() {
        val hover = HomeRailHover()
        hover.syncPointer(HomeRailPointerSource.Mouse) { true }
        hover.syncPointer(HomeRailPointerSource.NonMouse) { true }
        hover.syncPointer(HomeRailPointerSource.Mouse) { false }
        assertFalse(hover.hovering)
        hover.syncPointer(HomeRailPointerSource.Unknown) { true }
        assertTrue(hover.hovering)
        hover.clear()
        assertFalse(hover.hovering)
    }
}
