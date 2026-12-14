// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.plex

import com.mocharealm.bell.domain.model.LyricLine
import com.mocharealm.bell.domain.model.LyricTrack

private val lrcTime = Regex("""\[(\d{1,5}):(\d{2})(?:[.:](\d{1,3}))?\]""")
private val lrcOffset = Regex("""(?im)^\s*\[offset:([+-]?\d{1,9})\]\s*$""")
private val lrcMetadata = Regex("""^\s*\[[a-zA-Z]+:.*]\s*$""")

internal fun parsePlexLyrics(raw: String, language: String?): LyricTrack {
    val text = raw.removePrefix("\uFEFF")
    val offset = lrcOffset.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val lines =
        text
            .lineSequence()
            .flatMap { line ->
                val timestamps = lrcTime.findAll(line).toList()
                if (timestamps.isEmpty()) return@flatMap emptySequence()
                val value = line.substring(timestamps.last().range.last + 1).trim()
                timestamps.asSequence().map { stamp ->
                    val minutes = stamp.groupValues[1].toLong()
                    val seconds = stamp.groupValues[2].toLong()
                    val fraction = stamp.groupValues[3].padEnd(3, '0').toLong()
                    LyricLine(
                        value,
                        ((minutes * 60 + seconds) * 1000 + fraction + offset).coerceAtLeast(0) *
                            10_000,
                    )
                }
            }
            .sortedBy { it.start }
            .toList()
    return LyricTrack(
        language = language,
        lines =
            lines.ifEmpty {
                text
                    .lineSequence()
                    .map(String::trim)
                    .filter { it.isNotBlank() && !lrcMetadata.matches(it) }
                    .map { LyricLine(text = it) }
                    .toList()
            },
    )
}
