// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.lyrics

import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.LyricTrack

private fun lyricLanguageKey(language: String?): String? {
    val tag = language?.replace('_', '-')?.lowercase() ?: return null
    return when (tag) {
        "zh-cn",
        "zh-sg",
        "zh-hans" -> "zh-hans"
        "zh-tw",
        "zh-hk",
        "zh-mo",
        "zh-hant" -> "zh-hant"
        else -> tag
    }
}

private data class LyricLanguageTag(
    val language: String,
    val script: String?,
    val region: String?,
)

/** Match a selected locale to lyrics whose language metadata may omit likely script subtags. */
fun lyricLanguageMatches(availableTag: String?, selectedTag: String): Boolean {
    val available = lyricLanguageTag(availableTag) ?: return false
    val selected = lyricLanguageTag(selectedTag) ?: return false
    if (available.language != selected.language) return false
    if (available.script != null && selected.script != null && available.script != selected.script)
        return false
    if (available.region != null && selected.region != null && available.region != selected.region)
        return false
    return true
}

private fun lyricLanguageTag(tag: String?): LyricLanguageTag? {
    val parts = tag?.replace('_', '-')?.split('-') ?: return null
    val language = parts.firstOrNull()?.lowercase()?.takeIf(String::isNotBlank) ?: return null
    val script = parts.drop(1).firstOrNull { it.length == 4 && it.all(Char::isLetter) }?.lowercase()
    val region =
        parts
            .drop(1)
            .firstOrNull {
                (it.length == 2 && it.all(Char::isLetter)) ||
                    (it.length == 3 && it.all(Char::isDigit))
            }
            ?.uppercase()
    val likelyScript =
        script
            ?: if (language == "zh") {
                when (region) {
                    "CN",
                    "SG" -> "hans"
                    "TW",
                    "HK",
                    "MO" -> "hant"
                    else -> null
                }
            } else {
                null
            }
    return LyricLanguageTag(language, likelyScript, region)
}

fun LyricDocument.translationTracks(): List<LyricTrack> =
    tracks
        .filter { it.type.equals("Translation", true) }
        .groupBy { lyricLanguageKey(it.language) }
        .values
        .map { group ->
            group
                .first()
                .copy(
                    lines =
                        group
                            .flatMap { it.lines }
                            .distinctBy {
                                listOf(
                                    it.start,
                                    it.end,
                                    it.artistIds,
                                    it.sourceKey,
                                    it.parentKey,
                                    it.text,
                                )
                            }
                )
        }
