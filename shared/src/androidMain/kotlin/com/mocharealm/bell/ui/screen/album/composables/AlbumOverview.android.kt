// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.album.composables

import android.graphics.Typeface
import android.text.Html
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.coerceIn
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn

internal actual fun musicOverviewText(value: String): String =
    Html.fromHtml(musicOverviewHtml(value), Html.FROM_HTML_MODE_LEGACY).toString().trim()

internal actual fun overviewAnnotatedText(value: String): AnnotatedString {
    val html = Html.fromHtml(musicOverviewHtml(value), Html.FROM_HTML_MODE_LEGACY)
    val first = html.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val last = (html.indexOfLast { !it.isWhitespace() } + 1).coerceAtLeast(first)
    return buildAnnotatedString {
        append(html.subSequence(first, last).toString())
        html.getSpans(0, html.length, Any::class.java).forEach { span ->
            val start = (html.getSpanStart(span) - first).coerceIn(0, length)
            val end = (html.getSpanEnd(span) - first).coerceIn(start, length)
            val style =
                when (span) {
                    is StyleSpan ->
                        SpanStyle(
                            fontWeight =
                                if (span.style and Typeface.BOLD != 0) FontWeight.Bold else null,
                            fontStyle =
                                if (span.style and Typeface.ITALIC != 0) FontStyle.Italic else null,
                        )
                    is UnderlineSpan -> SpanStyle(textDecoration = TextDecoration.Underline)
                    else -> null
                }
            if (style != null && end > start) addStyle(style, start, end)
        }
    }
}
