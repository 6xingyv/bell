// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.lyrics.lyricLanguageMatches
import com.mocharealm.bell.domain.lyrics.translationTracks
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.LyricLine
import com.mocharealm.bell.domain.model.LyricTrack
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

class BellLyricWord internal constructor(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val phonetic: String?,
    /** UTF-16 range in the displayed row. -1/0 means no exact text correspondence.
     * UIKit/Core Text expands to composed-character boundaries before drawing.
     */
    val textStartUtf16: Int,
    val textLengthUtf16: Int,
)

class BellLyricDetailLine internal constructor(
    val id: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val translation: String?,
    val romanization: String?,
    val alignRight: Boolean,
    val isBackground: Boolean,
    val parentId: String?,
    val words: List<BellLyricWord>,
    val language: String?,
    val sourceKey: String?,
    val sourceParentKey: String?,
    val agentIds: List<String>,
)

class BellLyricDocument internal constructor(
    val kind: String,
    val language: String?,
    val translationLanguage: String?,
    val translationLanguages: List<String>,
    val lines: List<BellLyricDetailLine>,
)

private fun Long.milliseconds(): Long = (this / 10_000L).coerceAtLeast(0)
private fun LyricLine.startTick(): Long? = start ?: syllables.firstNotNullOfOrNull { it.start }
private fun LyricLine.displayText(): String = text.ifEmpty { syllables.joinToString("") { it.text } }

private data class LyricTiming(val start: Long, val end: Long)
private data class LyricParallelIndex(
    val track: LyricTrack,
    val byKey: Map<String, List<LyricLine>>,
    val byParent: Map<String, List<LyricLine>>,
    val byTime: Map<Long, List<LyricLine>>,
    val unkeyed: List<LyricLine>,
) {
    constructor(track: LyricTrack) : this(
        track,
        track.lines.filter { it.sourceKey != null }.groupBy { requireNotNull(it.sourceKey) },
        track.lines.filter { it.parentKey != null }.groupBy { requireNotNull(it.parentKey) },
        track.lines.filter { it.sourceKey == null && it.parentKey == null && it.startTick() != null }
            .groupBy { requireNotNull(it.startTick()) },
        track.lines.filter { it.sourceKey == null && it.parentKey == null },
    )

    fun caption(index: Int, line: LyricLine, background: Boolean): String? {
        line.sourceKey?.let { key ->
            val matching = byKey[key].orEmpty()
            (if (background) matching.singleOrNull() else matching.firstOrNull())
                ?.let { return it.displayText() }
            // Never borrow a lead vocal's caption for an identified backing row.
            if (background) return null
        }
        val tick = line.startTick()
        if (background) {
            val parent = line.parentKey ?: return null
            return byParent[parent].orEmpty().filter {
                it.startTick() == tick && (line.artistIds.isEmpty() || it.artistIds == line.artistIds)
            }.singleOrNull()?.displayText()
        }
        val atIndex = unkeyed.getOrNull(index)
        if (tick == null) return atIndex?.takeIf { it.startTick() == null }?.displayText()
        var candidates = byTime[tick].orEmpty()
        if (line.artistIds.isNotEmpty())
            candidates.filter { it.artistIds == line.artistIds }.takeIf { it.isNotEmpty() }?.let { candidates = it }
        line.end?.let { end ->
            candidates.filter { it.end == end }.takeIf { it.isNotEmpty() }?.let { candidates = it }
        }
        return candidates.singleOrNull()?.displayText()
            ?: atIndex?.takeIf { !background && (it in candidates || it.startTick() == null) }?.displayText()
    }
}

internal fun LyricDocument.toBellLyricDocument(
    durationMs: Long,
    translationLanguage: String?,
): BellLyricDocument {
    val main = tracks.firstOrNull { it.type.equals("main", true) } ?: LyricTrack(lines = legacy)
    val backing = tracks.filter { it.type.equals("background", true) }
    val phonetics = tracks.filter { it.type.equals("phonetic", true) }.map(::LyricParallelIndex)
    val translations = translationTracks()
    val resolvedLanguage = if (translationLanguage == "system")
        NSLocale.preferredLanguages.firstOrNull() as? String
    else translationLanguage
    val selected = when {
        resolvedLanguage == null -> translations.firstOrNull()
        resolvedLanguage.isBlank() -> translations.firstOrNull { it.language.isNullOrBlank() }
        else -> translations.firstOrNull { lyricLanguageMatches(it.language, resolvedLanguage) }
            ?: translations.firstOrNull()
    }
    val translation = selected?.let(::LyricParallelIndex)
    val performers = metadata.artists.associate { it.id to it.type }
    val mainTimings = timeline(main, durationMs)
    var right = (main.lines.firstOrNull()?.artistIds?.firstOrNull()
        ?.takeLastWhile(Char::isDigit)?.toIntOrNull() ?: 1) % 2 == 0
    var soloist: String? = null
    val rightAlign = BooleanArray(main.lines.size)
    for (index in main.lines.indices.sortedBy { mainTimings[it].start.takeIf { ms -> ms >= 0 } ?: Long.MAX_VALUE }) {
        val agents = main.lines[index].artistIds
        val id = agents.singleOrNull()
        val group = agents.size > 1 || id?.let { performers[it]?.equals("group", true) } == true
        if (!group && id != null) {
            if (soloist != null && soloist != id) right = !right
            soloist = id
        }
        rightAlign[index] = !group && right
    }
    val mainByKey = main.lines.indices.filter { main.lines[it].sourceKey != null }
        .groupBy { requireNotNull(main.lines[it].sourceKey) }

    fun row(track: LyricTrack, index: Int, timing: LyricTiming, id: String, parent: Int?, background: Boolean): BellLyricDetailLine {
        val line = track.lines[index]
        val phonetic = phonetics.firstOrNull { it.track.language == (track.language ?: main.language) }
            ?: phonetics.firstOrNull()
        fun String.withoutBackingBrackets() =
            if (background && startsWith('(') && endsWith(')')) substring(1, length - 1) else this
        val text = line.displayText().withoutBackingBrackets()
        var utf16Cursor = 0
        val words = line.syllables.mapIndexed { wordIndex, syllable ->
            val start = syllable.start?.milliseconds() ?: timing.start
            val end = syllable.end?.milliseconds()
                ?: line.syllables.getOrNull(wordIndex + 1)?.start?.milliseconds()
                ?: timing.end
            // A TTML source may omit spacing in its public line text. Do
            // not assign a range to a different word on an ambiguous row.
            val location = if (syllable.text.isEmpty()) -1 else text.indexOf(syllable.text, utf16Cursor)
            val length = if (location >= 0) syllable.text.length else 0
            if (location >= 0) utf16Cursor = location + length
            BellLyricWord(syllable.text, start, if (start >= 0) end.coerceAtLeast(start) else end,
                syllable.phonetic, location, length)
        }
        return BellLyricDetailLine(
            id, text, timing.start, timing.end,
            translation?.caption(index, line, background)?.withoutBackingBrackets(),
            phonetic?.caption(index, line, background)?.withoutBackingBrackets(),
            if (background) parent?.let { rightAlign[it] } ?: false else rightAlign[index],
            background, parent?.let { "main-$it" }, words,
            track.language ?: main.language, line.sourceKey, line.parentKey, line.artistIds.toList(),
        )
    }

    val lines = buildList {
        for (index in main.lines.indices) add(row(main, index, mainTimings[index], "main-$index", null, false))
        for ((trackIndex, track) in backing.withIndex()) {
            val timings = timeline(track, durationMs)
            for ((index, line) in track.lines.withIndex()) {
                val timing = timings[index]
                val explicitParent = line.parentKey
                val parent = if (explicitParent != null) mainByKey[explicitParent]?.singleOrNull()
                else if (timing.start >= 0) mainTimings.indices.asSequence()
                    .filter { mainTimings[it].start >= 0 }
                    .filter { i -> mainTimings[i].let { timing.start == it.start || (timing.start < it.end && timing.end > it.start) } }
                    .maxByOrNull { i -> mainTimings[i].let { minOf(it.end, timing.end) - maxOf(it.start, timing.start) } }
                else null
                add(row(track, index, timing, "background-$trackIndex-$index", parent, true))
            }
        }
    }.sortedBy { it.startMs.takeIf { ms -> ms >= 0 } ?: Long.MAX_VALUE }
    val allRows = main.lines + backing.flatMap { it.lines }
    val kind = when {
        allRows.any { line -> line.syllables.any { it.start != null } } -> "karaoke"
        lines.any { it.startMs >= 0 } -> "synced"
        else -> "unsynced"
    }
    return BellLyricDocument(kind, main.language, selected?.language,
        translations.mapNotNull { it.language?.takeIf(String::isNotBlank) }.distinct(), lines)
}

private fun timeline(track: LyricTrack, durationMs: Long): List<LyricTiming> {
    var next: Long? = durationMs.takeIf { it > 0 }
    val result = Array(track.lines.size) { LyricTiming(-1, -1) }
    for (index in track.lines.indices.reversed()) {
        val line = track.lines[index]
        val start = line.startTick()?.milliseconds() ?: continue
        val end = line.end?.milliseconds() ?: line.syllables.lastOrNull { it.end != null }?.end?.milliseconds()
            ?: next ?: start
        result[index] = LyricTiming(start, end.coerceAtLeast(start))
        next = start
    }
    return result.asList()
}
