// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import com.mocharealm.bell.domain.model.DeviceAppearance.Posture
import com.mocharealm.bell.domain.model.DeviceAppearance.Rotation
import com.mocharealm.bell.domain.model.DeviceAppearance.Type
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceAppearanceV1Test {
    @Test fun roundTripsEveryAllowedAppearance() {
        for (type in Type.entries) {
            val rotations = if (type.rotates) listOf(null) + Rotation.entries else listOf(null)
            val postures = if (type.folding) listOf(null) + Posture.entries else listOf(null)
            for (rotation in rotations) for (posture in postures) {
                val appearance = DeviceAppearance(type, rotation, posture)
                val url = assertNotNull(DeviceAppearanceV1.iconUrl(appearance, "<svg/>"))
                assertEquals(appearance, DeviceAppearanceV1.fromIconUrl(url))
            }
        }
    }

    @Test fun parsesOnlyTheBoundedCanonicalFragment() {
        val prefix = "data:image/svg+xml;base64,"
        val malformed = listOf(
            null, "https://example.test/icon.svg#v1:phone-r0", "$prefix#v1:phone-r0",
            "${prefix}AAAA#v2:phone-r0", "${prefix}AAAA#v1:desktop-r90", "${prefix}AAAA#v1:phone-folded_r0",
            "${prefix}AAAA#v1:phone-r360", "${prefix}AAAA#v1:phone-default_r0", "${prefix}AAAA#v1:foldable-r0_r90",
            "${prefix}AAAA#v1:tablet-r0#suffix", "${prefix}${"A".repeat(20_000)}#v1:phone-r0",
        )
        malformed.forEach { assertNull(DeviceAppearanceV1.fromIconUrl(it), it) }
        // A payload that isn't even base64 cannot become an image or any external request.
        // Only its constrained fragment selects a locally trusted glyph.
        assertEquals(DeviceAppearance(Type.Phone, Rotation.R90), DeviceAppearanceV1.fromIconUrl("${prefix}@#v1:phone-r90"))
        assertNull(DeviceAppearanceV1.iconUrl(DeviceAppearance(Type.Phone), "x".repeat(12_001)))
    }

    @Test fun glyphChoicesPreserveAllFourDirectionsAndPostures() {
        val glyphs = Rotation.entries.map { DeviceAppearance(Type.Phone, it).glyph }
        assertEquals(listOf("iphone", "iphone.landscape", "iphone", "iphone.landscape"), glyphs.map { it.name })
        assertEquals(listOf(0, 0, 180, 180), glyphs.map { it.rotateDegrees })
        assertEquals("iphone.duo.open.partial.landscape", DeviceAppearance(Type.FoldableBook, Rotation.R270, Posture.HalfOpened).glyph.name)
        assertEquals("iphone.duo.standing.portrait", DeviceAppearance(Type.FoldableFlip, Rotation.R0, Posture.Standing).glyph.name)
        assertTrue(DeviceAppearance(Type.Foldable, Rotation.R270, Posture.Folded).glyph.rotateDegrees == 270)
    }
}
