// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.domain.model.LyricArtist
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.LyricLine
import com.mocharealm.bell.domain.model.LyricMetadata
import com.mocharealm.bell.domain.model.LyricTrack

fun SubsonicLyrics.toLyricDocument(): LyricDocument {
    val text = value?.takeIf(String::isNotBlank) ?: line.joinToString("\n") { it.value }
    val lines = text.lineSequence().filter(String::isNotBlank).map { LyricLine(text = it) }.toList()
    val artists =
        artist?.takeIf(String::isNotBlank)?.let { listOf(LyricArtist(name = it)) }.orEmpty()
    return LyricDocument(
        tracks = listOf(LyricTrack(type = "Main", lines = lines)),
        metadata = LyricMetadata(artists = artists),
    )
}

internal fun List<SubsonicStructuredLyrics>.toLyricDocument(): LyricDocument =
    LyricDocument(
        tracks =
            filter { it.line.isNotEmpty() }
                .map { track ->
                    LyricTrack(
                        language = track.lang,
                        lines =
                            track.line.map { line ->
                                val time =
                                    if (track.synced)
                                        line.start?.let { start ->
                                            val limit = Long.MAX_VALUE / 10_000
                                            (start.coerceIn(0, limit) +
                                                    track.offset.coerceIn(-limit, limit))
                                                .coerceIn(0, limit) * 10_000
                                        }
                                    else null
                                LyricLine(text = line.value, start = time)
                            },
                    )
                },
        metadata =
            LyricMetadata(
                artists =
                    mapNotNull { it.displayArtist }
                        .distinct()
                        .map {
                            LyricArtist(name = it)
                        }
            ),
    )
