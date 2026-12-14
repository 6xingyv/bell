// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SingingKeyTest {
    @Test
    fun shiftsWrapAtOctavesAndPreserveMode() {
        assertEquals("C", singingKeyName("B:major", 1))
        assertEquals("Bm", singingKeyName("C:minor", -1))
        assertEquals("F♯m", singingKeyName("C#:minor", 5))
        assertEquals("B♭", singingKeyName("Db major", -3))
        assertEquals("Am", singingKeyName("Am", 0))
    }

    @Test
    fun missingOrUnknownEstimatesUseTheArrows() {
        assertNull(singingKeyName(null, 2))
        assertNull(singingKeyName("unknown", 0))
        assertNull(singingKeyName("N", 0))
    }
}
