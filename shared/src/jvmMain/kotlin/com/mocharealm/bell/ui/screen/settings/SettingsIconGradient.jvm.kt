// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

private val settingsIconTileEffect by lazy { RuntimeEffect.makeForShader(SettingsIconTileShaderSource) }

internal actual fun settingsIconTileShader(top: Color, bottom: Color, height: Float): Shader =
    RuntimeShaderBuilder(settingsIconTileEffect).use { builder ->
        fun setColor(name: String, color: Color) {
            // Skia's color uniforms take encoded sRGB. Use the extended encoding to retain P3 gamut.
            val srgb = color.convert(ColorSpaces.ExtendedSrgb)
            builder.uniform(name, srgb.red, srgb.green, srgb.blue, srgb.alpha)
        }
        setColor("topColor", top)
        setColor("bottomColor", bottom)
        builder.uniform("height", height.coerceAtLeast(1f))
        builder.makeShader().asComposeShader()
    }

internal actual fun DrawScope.settingsIconRuntimeShaderSupported(): Boolean = true
