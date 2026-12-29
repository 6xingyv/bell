// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

internal data class SidebarMaterialForeground(
    val isDark: Boolean,
    val content: Color,
    val secondary: Color,
    val accent: Color,
)

internal fun sidebarContrast(foreground: Color, background: Color): Float {
    val effective = foreground.compositeOver(background).luminance()
    val surface = background.luminance()
    return (maxOf(effective, surface) + .05f) / (minOf(effective, surface) + .05f)
}

internal fun sidebarMaterialForeground(material: Color, accent: Color, secondary: Color): SidebarMaterialForeground {
    val base = material.copy(alpha = 1f)
    val dark = sidebarContrast(Color.White, base) > sidebarContrast(Color.Black, base)
    val primary = if (dark) Color.White else Color.Black
    // Include a saturated material tint and the selected row's 10% fill. This protects
    // accent visibility without replacing or reading back the live glass backdrop.
    val tint = accent.copy(alpha = if (dark) .24f else .42f).compositeOver(base)
    val surfaces = listOf(base, tint) + listOf(base, tint).map { primary.copy(alpha = .1f).compositeOver(it) }
    fun legible(preferred: Color, minimum: Float): Color {
        fun passes(color: Color): Boolean = surfaces.all { sidebarContrast(color, it) >= minimum }
        if (passes(preferred)) return preferred
        if (!passes(primary)) return primary
        var low = 0f
        var high = 1f
        repeat(10) {
            val mid = (low + high) / 2f
            if (passes(lerp(preferred, primary, mid))) high = mid else low = mid
        }
        return lerp(preferred, primary, high)
    }
    return SidebarMaterialForeground(dark, primary, legible(secondary, 4.5f), legible(accent, 3f))
}
