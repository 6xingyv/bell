// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp

/** Geometry of the existing player controls inside one tablet pane, relative to the foreground. */
internal data class TabletPlayerColumn(
    val width: Dp,
    val artworkSide: Dp,
    val artworkTop: Dp,
    val metadataTop: Dp,
    val timelineTop: Dp,
    val transportTop: Dp,
    val transportHeight: Dp,
    val volumeTop: Dp,
    val bottom: Dp,
)

internal fun tabletPlayerColumn(
    paneWidth: Dp,
    height: Dp,
    topClearance: Dp,
    bottomClearance: Dp,
    metadataHeight: Dp,
    timelineHeight: Dp,
    hasVolume: Boolean,
): TabletPlayerColumn {
    val paneInset = if (paneWidth < 320.dp) 12.dp else 24.dp
    val maxWidth = minOf((paneWidth - paneInset * 2).coerceAtLeast(1.dp), 420.dp)
    val room = (height - topClearance - bottomClearance).coerceAtLeast(0.dp)
    val volumeHeight = if (hasVolume) 32.dp else 0.dp
    val withoutTransport = metadataHeight + timelineHeight + volumeHeight
    // Only give up the transport's extra height after the artwork and gaps are out of space.
    val transportHeight = minOf(64.dp, (room - withoutTransport).coerceAtLeast(48.dp))
    val controls = withoutTransport + transportHeight
    val naturalSpacing = 16.dp + 12.dp + 8.dp + if (hasVolume) 8.dp else 0.dp
    val spacing = ((room - controls - 64.dp).value / naturalSpacing.value).coerceIn(0f, 1f)
    val artworkSide = minOf(maxWidth, (room - controls - naturalSpacing * spacing).coerceAtLeast(0.dp))
    // Artwork and controls have the same edges while the artwork fits. On a short
    // window keep usable controls, and center the smaller square in their column.
    val columnWidth = maxOf(artworkSide, minOf(268.dp, maxWidth))
    val stackHeight = artworkSide + controls + naturalSpacing * spacing
    val artworkTop = topClearance + ((room - stackHeight) / 2).coerceAtLeast(0.dp)
    val metadataTop = artworkTop + artworkSide + 16.dp * spacing
    val timelineTop = metadataTop + metadataHeight + 12.dp * spacing
    val transportTop = timelineTop + timelineHeight + 8.dp * spacing
    val volumeTop = transportTop + transportHeight + if (hasVolume) 8.dp * spacing else 0.dp
    return TabletPlayerColumn(
        width = columnWidth,
        artworkSide = artworkSide,
        artworkTop = artworkTop,
        metadataTop = metadataTop,
        timelineTop = timelineTop,
        transportTop = transportTop,
        transportHeight = transportHeight,
        volumeTop = volumeTop,
        bottom = volumeTop + volumeHeight,
    )
}
