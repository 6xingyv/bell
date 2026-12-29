// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.utils.musicPlus

@Composable
fun MusicIcon(
    name: String,
    color: Color = Color.Black,
    size: Dp = 24.dp,
    description: String? = null,
    modifier: Modifier = Modifier,
) {
    if (name == "automix") {
        androidx.compose.foundation.layout.Box(
            modifier.then(androidx.compose.ui.Modifier.size(size))
        ) {
            MusicIcon(
                "circle.lefthalf.filled",
                color,
                size * .66f,
                modifier =
                    androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.CenterStart),
            )
            MusicIcon(
                "circle.righthalf.filled",
                color,
                size * .66f,
                modifier =
                    androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.CenterEnd),
            )
        }
        return
    }

    MusicSymbol(
        musicSymbolName(name), description,
        modifier.then(if (LocalMusicPlayerPlus.current && color.alpha < 1f) Modifier.musicPlus() else Modifier),
        color, size, mirrored = name == "back" || name == "chevron",
    )
}

@Composable
internal expect fun MusicSymbol(
    name: String, description: String?, modifier: Modifier, color: Color, size: Dp, mirrored: Boolean,
)

internal fun musicSymbolName(name: String): String =
    when (name) {
        "play" -> "play.fill"
        "pause" -> "pause.fill"
        "forward" -> "forward.fill"
        "backward" -> "backward.fill"
        "back" -> "chevron.backward"
        "chevron" -> "chevron.forward"
        "ellipsis" -> "ellipsis"
        "close" -> "xmark"
        "search" -> "magnifyingglass"
        "plus" -> "plus"
        "check" -> "checkmark"
        "sort" -> "line.3.horizontal.decrease"
        "home" -> "house.fill"
        "grid" -> "square.grid.2x2.fill"
        "star" -> "star"
        "star.fill" -> "star.fill"
        "star.slash" -> "star.slash.fill"
        "note" -> "music.note"
        "songs" -> "music.note"
        "playlist" -> "music.note.list"
        "library" -> "music.note.list"
        "albums" -> "square.stack"
        "artist" -> "person.fill"
        "microphone" -> "music.microphone"
        "downloadOutline" -> "arrow.down.circle"
        "download" -> "arrow.down.circle.fill"
        "arrowDown" -> "arrow.down"
        "queue" -> "list.bullet"
        "lyrics" -> "quote.bubble"
        "lyrics.fill" -> "quote.bubble.fill"
        "airplay" -> "airplay.audio"
        "radio" -> "dot.radiowaves.left.and.right"
        "shuffle" -> "shuffle"
        "repeat" -> "repeat"
        "repeatOne" -> "repeat.1"
        "autoplay" -> "infinity"
        "grabber" -> "line.3.horizontal"
        "speaker" -> "speaker.fill"
        "volume" -> "speaker.wave.3.fill"
        "share" -> "square.and.arrow.up"
        "pin" -> "pin"
        "trash" -> "trash"
        "edit" -> "pencil"
        "dislike" -> "hand.thumbsdown"
        "arrow.up.and.arrow.down" -> "arrow.up.arrow.down"
        "translation" -> "translate"
        "pronunciation" -> "character.bubble"
        "pronunciation.off" -> "character.bubble"
        "shareLyrics" -> "quote.bubble"
        else -> name
    }
