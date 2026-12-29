// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.album.composables

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import java.io.StringReader
import javax.swing.text.StyleConstants
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLDocument
import javax.swing.text.html.HTMLEditorKit

private fun overviewDocument(value: String): HTMLDocument {
    val kit = HTMLEditorKit()
    return (kit.createDefaultDocument() as HTMLDocument).also {
        kit.read(StringReader(musicOverviewHtml(value)), it, 0)
    }
}

internal actual fun musicOverviewText(value: String): String =
    overviewDocument(value).let { it.getText(0, it.length).trim() }

internal actual fun overviewAnnotatedText(value: String): AnnotatedString {
    val document = overviewDocument(value)
    val text = document.getText(0, document.length)
    val first = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val last = (text.indexOfLast { !it.isWhitespace() } + 1).coerceAtLeast(first)
    return buildAnnotatedString {
        append(text.substring(first, last))
        var start = first
        while (start < last) {
            val element = document.getCharacterElement(start)
            val attrs = element.attributes
            val end = element.endOffset.coerceIn(start + 1, last)
            val bold = StyleConstants.isBold(attrs) || attrs.isDefined(HTML.Tag.B) || attrs.isDefined(HTML.Tag.STRONG)
            val italic = StyleConstants.isItalic(attrs) || attrs.isDefined(HTML.Tag.I) || attrs.isDefined(HTML.Tag.EM)
            val underline = StyleConstants.isUnderline(attrs) || attrs.isDefined(HTML.Tag.U)
            if (bold || italic || underline)
                addStyle(
                    SpanStyle(
                        fontWeight = if (bold) FontWeight.Bold else null,
                        fontStyle = if (italic) FontStyle.Italic else null,
                        textDecoration = if (underline) TextDecoration.Underline else null,
                    ),
                    start - first,
                    end - first,
                )
            start = end
        }
    }
}
