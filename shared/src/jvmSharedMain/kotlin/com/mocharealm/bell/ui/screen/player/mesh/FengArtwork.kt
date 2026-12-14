// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import kotlin.math.sqrt

internal data class FengArtwork(val scrim: Float, val saturation: Float) {
    companion object {
        fun analyze(pixels: IntArray): FengArtwork {
            var sum = 0.0
            var squares = 0.0
            var value = 0.0
            var chroma = 0.0
            var bright = 0
            var vivid = 0
            var dark = 0
            var red = 0
            var blue = 0
            for (pixel in pixels) {
                val r = (pixel shr 16 and 255) / 255.0
                val g = (pixel shr 8 and 255) / 255.0
                val b = (pixel and 255) / 255.0
                val y = .2126 * r + .7152 * g + .0722 * b
                val peak = maxOf(r, g, b)
                value += peak
                chroma += peak - minOf(r, g, b)
                sum += y
                squares += y * y
                if (y > .6) bright++
                if (y < .15) dark++
                if (peak > .72) vivid++
                if (r > .72 && r - g > .2 && r - b > .15) red++
                if (b > .72 && b - r > .15 && b - g > .08) blue++
            }
            val n = pixels.size.toDouble().coerceAtLeast(1.0)
            val mean = sum / n
            fun ramp(v: Double, start: Double, range: Double) =
                ((v - start) / range).coerceIn(0.0, 1.0)
            val warm = ramp(red / n, .2, .4)
            val cool = ramp(blue / n, .2, .45)
            val color =
                if (chroma / n > .24) maxOf(ramp(value / n, .55, .3), ramp(vivid / n, .35, .45))
                else 0.0
            val contrast =
                if (dark / n > .3 && bright / n > .2)
                    .75 * ramp(sqrt((squares / n - mean * mean).coerceAtLeast(0.0)), .2, .35)
                else 0.0
            val exposure =
                maxOf(ramp(mean, .42, .38), ramp(bright / n, .35, .45), color, warm, cool, contrast)
            val dim = .35 + exposure * (.22 + .07 * ramp(chroma / n, .16, .58) + .02 * warm)
            return FengArtwork(
                dim.coerceAtMost(.60 - .12 * warm - .04 * cool).toFloat(),
                (1 - .03 * color - .20 * warm - .08 * cool).toFloat(),
            )
        }
    }
}
