// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.platform.desktopOutputInfo
import com.mocharealm.bell.domain.playback.OutputPcm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopOutputInfoTest {
    @Test
    fun unavailableOrUnconfirmedFactsAreNotFilledFromTheCallback() {
        assertNull(desktopOutputInfo { 0 })
        val output = assertNotNull(desktopOutputInfo { data ->
            data.clear(3840)
            data.setLong(0, -1)
            data.setInt(32, 48000)
            data.setInt(36, 2)
            data.setInt(40, 5)
            data.setInt(80, 44100)
            data.setInt(84, 6)
            data.setInt(88, 2)
            1
        })
        assertEquals(OutputPcm(48000, 2, "F32"), output.callback)
        assertEquals(OutputPcm(44100, 6, "S16"), output.stream)
        assertNull(output.systemMix)
        assertNull(output.endpoint)
        assertNull(output.device)
        assertNull(output.presentationDelayNs)
    }

    @Test
    fun readsConfirmedMixAndEndpointSeparately() {
        val output = assertNotNull(desktopOutputInfo { data ->
            data.clear(3840)
            data.setLong(0, 12_500_000)
            data.setInt(20, 3)
            data.setInt(128, 48000)
            data.setInt(132, 2)
            data.setInt(136, 5)
            data.setInt(176, 96000)
            data.setInt(180, 8)
            data.setInt(184, 3)
            data.setString(3552, "WASAPI", "UTF-8")
            data.setString(3584, "音箱", "UTF-8")
            1
        })
        assertEquals(OutputPcm(48000, 2, "F32"), output.systemMix)
        assertEquals(OutputPcm(96000, 8, "S24"), output.endpoint)
        assertEquals("音箱", output.device)
        assertEquals("WASAPI", output.backend)
        assertEquals(12_500_000L, output.presentationDelayNs)
    }
}
