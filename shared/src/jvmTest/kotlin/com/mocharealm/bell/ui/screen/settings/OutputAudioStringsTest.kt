// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

class OutputAudioStringsTest {
    @Test
    fun everyLocaleHasTheSameOutputLabelsAndFormatArguments() {
        val path = "src/commonMain/composeResources"
        val resources = listOf(File(path), File("shared/$path")).first { it.isDirectory }
        val parser = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        fun labels(folder: File): Map<String, List<String>> {
            val nodes = parser.parse(File(folder, "strings.xml")).getElementsByTagName("string")
            val result = mutableMapOf<String, List<String>>()
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as Element
                val key = element.getAttribute("name")
                if (!key.startsWith("settings_output_")) continue
                assertTrue(element.textContent.isNotBlank(), key)
                val args = Regex("""%[0-9]+[$][ds]""").findAll(element.textContent).map { it.value }
                assertEquals(null, result.put(key, args.sorted().toList()), key)
            }
            return result
        }
        val expected = labels(File(resources, "values"))
        assertTrue(expected.isNotEmpty())
        assertEquals(listOf("%1\$d", "%2\$d"), expected["settings_output_format"])
        assertEquals(listOf("%1\$s"), expected["settings_output_rejected"])
        for (folder in resources.listFiles().orEmpty().filter { it.name.startsWith("values-") }) {
            assertEquals(expected, labels(folder), folder.name)
        }
    }
}
