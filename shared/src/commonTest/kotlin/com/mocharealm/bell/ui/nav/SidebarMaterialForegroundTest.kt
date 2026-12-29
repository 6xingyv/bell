// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SidebarMaterialForegroundTest {
    @Test
    fun lightPinkSidebarKeepsDarkTextWithVisibleAccent() = verify(Color(0xFFF1A6AD), Color.Black)

    @Test
    fun lightShellSidebarKeepsDarkTextWithVisibleAccent() = verify(Color.White, Color.Black)

    @Test
    fun darkShellSidebarKeepsLightTextWithVisibleAccent() = verify(Color(0xFF1C1C1E), Color.White)

    private fun verify(surface: Color, expected: Color) {
        val red = Color(0xFFFF2D55)
        val palette = sidebarMaterialForeground(surface, red, expected.copy(alpha = .58f))
        assertEquals(expected, palette.content)
        val selected = expected.copy(alpha = .1f).compositeOver(surface)
        for (face in listOf(surface, selected)) {
            assertTrue(sidebarContrast(palette.content, face) >= 4.5f)
            assertTrue(sidebarContrast(palette.secondary, face) >= 4.5f)
            assertTrue(sidebarContrast(palette.accent, face) >= 3f)
        }
    }
}
