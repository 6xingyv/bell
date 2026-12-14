// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import com.mocharealm.bell.domain.model.LyricArtist
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.LyricLine
import com.mocharealm.bell.domain.model.LyricMetadata
import com.mocharealm.bell.domain.model.LyricSyllable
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
                    val cues =
                        if (track.synced) track.cueLine.groupBy(SubsonicCueLine::index)
                        else emptyMap()
                    LyricTrack(
                        type =
                            when (track.kind) {
                                "translation" -> "Translation"
                                "pronunciation" -> "Phonetic"
                                else -> "Main"
                            },
                        language = track.lang,
                        lines =
                            track.line.mapIndexed { index, line ->
                                // A single Bell lyric line can represent one timed voice.
                                val cueLine =
                                    cues[index]?.singleOrNull()?.takeIf { it.value == line.value }
                                LyricLine(
                                    text = line.value,
                                    start = track.ticks(line.start),
                                    end = track.ticks(line.end),
                                    syllables = cueLine?.let { track.syllables(it) }.orEmpty(),
                                )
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

private fun SubsonicStructuredLyrics.ticks(value: Long?): Long? =
    value
        ?.takeIf { synced }
        ?.let {
            val limit = Long.MAX_VALUE / 10_000
            (it.coerceIn(0, limit) + offset.coerceIn(-limit, limit)).coerceIn(0, limit) * 10_000
        }

private fun SubsonicStructuredLyrics.syllables(line: SubsonicCueLine): List<LyricSyllable> {
    val bytes = line.value.encodeToByteArray()
    return line.cue.mapNotNull { cue ->
        if (cue.byteStart !in bytes.indices || cue.byteEnd !in cue.byteStart..bytes.lastIndex)
            return@mapNotNull null
        LyricSyllable(
            text = bytes.decodeToString(cue.byteStart, cue.byteEnd + 1),
            start = ticks(cue.start),
            end = ticks(cue.end),
        )
    }
}
