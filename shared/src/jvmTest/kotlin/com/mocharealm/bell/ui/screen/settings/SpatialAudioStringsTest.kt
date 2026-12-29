// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

class SpatialAudioStringsTest {
    @Test
    fun spatialAudioStringsAreTranslatedInEveryLocale() {
        val resourcePath = "src/commonMain/composeResources"
        val resources =
            listOf(File(resourcePath), File("shared/$resourcePath")).firstOrNull { it.isDirectory }
                ?: error("Could not find the shared Compose resources")
        val keys =
            setOf(
                "settings_spatial_audio",
                "settings_spatial_audio_description",
                "settings_spatial_audio_android_only",
                "settings_spatial_room_strength",
                "settings_spatial_room_strength_description",
                "settings_spatial_head_tracking",
                "settings_spatial_head_tracking_description",
            )
        val defaultStrings = readStrings(File(resources, "values"), keys)
        val locales =
            resources.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("values-") }
        assertTrue(locales.isNotEmpty())
        val percentKey = "settings_spatial_room_strength_percent"
        for (locale in locales + File(resources, "values")) {
            val format = readStrings(locale, setOf(percentKey)).getValue(percentKey)
            val display = format.replace("%1\$d", "42")
            assertTrue(display == "42%" || display == "42 %", "${locale.name}/$percentKey")
        }
        for (locale in locales) {
            val localized = readStrings(locale, keys)
            for (key in keys) {
                assertNotEquals(defaultStrings[key], localized[key], "${locale.name}/$key")
            }
        }
    }

    private fun readStrings(directory: File, keys: Set<String>): Map<String, String> {
        val xml = File(directory, "strings.xml")
        val parser =
            DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
        val nodes = parser.newDocumentBuilder().parse(xml).getElementsByTagName("string")
        val strings = mutableMapOf<String, String>()
        for (index in 0 until nodes.length) {
            val entry = nodes.item(index) as Element
            val key = entry.getAttribute("name")
            if (key !in keys) continue
            val value = entry.textContent.trim()
            assertFalse(value.isEmpty(), "$xml/$key is empty")
            assertEquals(null, strings.put(key, value), "$xml/$key is defined twice")
        }
        assertEquals(keys, strings.keys, xml.path)
        return strings
    }
}
